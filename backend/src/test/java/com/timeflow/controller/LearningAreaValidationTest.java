package com.timeflow.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

/**
 * Learning Area validation audit: before this fix, LearningController.apply()
 * copied progressPercentage, totalHoursSpent, status, and type straight from
 * the request body with no server-side check - a client could POST/PUT
 * progressPercentage=500, totalHoursSpent=-10, or an arbitrary status/type
 * string and it would be persisted as-is. Only "title" had any validation.
 *
 * The status/type allow-lists enforced here come from the frontend's own
 * definitions (frontend/src/types.ts): LearningArea.status is
 * 'active' | 'completed' | 'paused', and LearningType is
 * 'course' | 'certification' | 'project' | 'skill' | 'book'. No new values
 * are introduced.
 *
 * Uses the same pattern as OwnershipValidationTest / ManualTimeRecordIntegrityTest:
 * LearningController is instantiated directly with a mocked
 * LearningAreaRepository, so these run without a database.
 *
 * apply() validates every provided field before mutating the entity, so a
 * rejected UPDATE (e.g. a valid field followed by an invalid one) never
 * leaves any field - not even an earlier, individually-valid one - partially
 * applied. The "update rejects ..." tests below check the entity's own
 * fields via assertOriginalValuesUnchanged(), not merely that
 * repository.save() was never called.
 */
class LearningAreaValidationTest {

    LearningAreaRepository areas;
    CategoryRepository categories;
    LearningController controller;
    AppUser user;

    @BeforeEach
    void setup() {
        areas = mock(LearningAreaRepository.class);
        categories = mock(CategoryRepository.class);
        controller = new LearningController(areas, categories);

        user = new AppUser("learner@example.com", "learner", "hash");
        user.id = UUID.randomUUID();

        when(areas.save(any())).thenAnswer(inv -> {
            LearningArea a = inv.getArgument(0);
            if (a.id == null) a.id = UUID.randomUUID();
            return a;
        });
    }

    // ---------- helpers ----------

    static Map<String, Object> body(Object... kv) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("title", "Learn Spring Boot");
        for (int i = 0; i < kv.length; i += 2) r.put((String) kv[i], kv[i + 1]);
        return r;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> body(ResponseEntity<?> resp) {
        return (Map<String, Object>) resp.getBody();
    }

    Map<String, Object> create(Map<String, Object> req) {
        return body(controller.create(user, req));
    }

    /** A pre-existing, already-valid Learning Area a PUT can be aimed at. */
    LearningArea existingArea() {
        LearningArea a = new LearningArea();
        a.id = UUID.randomUUID();
        a.user = user;
        a.title = "Existing course";
        a.status = "active";
        a.type = "course";
        a.progressPercentage = 40;
        a.totalHoursSpent = 5.0;
        when(areas.findByIdAndUserId(a.id, user.id)).thenReturn(Optional.of(a));
        return a;
    }

    /**
     * Asserts every field on {@code a} still holds the exact baseline values
     * {@link #existingArea()} set. Used after a rejected update to prove the
     * in-memory entity - not just the repository - was left untouched: apply()
     * must validate every provided field before mutating any of them, so a
     * later invalid field can never leave an earlier valid field half-applied.
     */
    static void assertOriginalValuesUnchanged(LearningArea a) {
        assertEquals("Existing course", a.title, "title must be untouched");
        assertEquals("active", a.status, "status must be untouched");
        assertEquals("course", a.type, "type must be untouched");
        assertEquals(Integer.valueOf(40), a.progressPercentage, "progressPercentage must be untouched");
        assertEquals(Double.valueOf(5.0), a.totalHoursSpent, "totalHoursSpent must be untouched");
    }

    // ---------- A. Valid progressPercentage (create) ----------

    @Test
    void createAcceptsProgressPercentageBoundaryValues() {
        for (int valid : new int[]{0, 50, 100}) {
            Map<String, Object> out = create(body("progressPercentage", valid));
            assertEquals(valid, out.get("progressPercentage"), "progressPercentage=" + valid);
        }
    }

    // ---------- B. Invalid progressPercentage (create) ----------

    @Test
    void createRejectsProgressPercentageBelowZero() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> controller.create(user, body("progressPercentage", -1)));
        assertEquals("progressPercentage must be between 0 and 100", ex.getMessage());
        verify(areas, never()).save(any());
    }

    @Test
    void createRejectsProgressPercentageAboveHundred() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> controller.create(user, body("progressPercentage", 101)));
        assertEquals("progressPercentage must be between 0 and 100", ex.getMessage());
        verify(areas, never()).save(any());
    }

    // ---------- C. Valid totalHoursSpent (create) ----------

    @Test
    void createAcceptsZeroAndPositiveTotalHoursSpent() {
        assertEquals(0.0, create(body("totalHoursSpent", 0)).get("totalHoursSpent"));
        assertEquals(12.5, create(body("totalHoursSpent", 12.5)).get("totalHoursSpent"));
    }

    // ---------- D. Invalid totalHoursSpent (create) ----------

    @Test
    void createRejectsNegativeTotalHoursSpent() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> controller.create(user, body("totalHoursSpent", -0.5)));
        assertEquals("totalHoursSpent must not be negative", ex.getMessage());
        verify(areas, never()).save(any());
    }

    // ---------- E. Valid status values (create) ----------

    @Test
    void createAcceptsEveryValidStatusValue() {
        for (String status : List.of("active", "completed", "paused")) {
            assertEquals(status, create(body("status", status)).get("status"));
        }
    }

    // ---------- F. Invalid status value (create) ----------

    @Test
    void createRejectsInvalidStatusValue() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> controller.create(user, body("status", "archived")));
        assertEquals("Invalid status", ex.getMessage());
        verify(areas, never()).save(any());
    }

    @Test
    void createRejectsNullStatus() {
        Map<String, Object> req = body();
        req.put("status", null);
        assertThrows(IllegalArgumentException.class, () -> controller.create(user, req));
        verify(areas, never()).save(any());
    }

    // ---------- G. Valid type values (create) ----------

    @Test
    void createAcceptsEveryValidTypeValue() {
        for (String type : List.of("course", "certification", "project", "skill", "book")) {
            assertEquals(type, create(body("type", type)).get("type"));
        }
    }

    // ---------- H. Invalid type value (create) ----------

    @Test
    void createRejectsInvalidTypeValue() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> controller.create(user, body("type", "webinar")));
        assertEquals("Invalid type", ex.getMessage());
        verify(areas, never()).save(any());
    }

    // ---------- I. Create endpoint protection ----------

    @Test
    void createStillWorksWhenNoOptionalFieldsAreSentAndKeepsExistingDefaults() {
        ResponseEntity<?> resp = controller.create(user, body());
        assertEquals(201, resp.getStatusCode().value());
        Map<String, Object> out = body(resp);
        assertEquals("active", out.get("status"));
        assertEquals("course", out.get("type"));
        assertEquals(0, out.get("progressPercentage"));
    }

    @Test
    void createRejectsInvalidFieldsRegardlessOfOrderInTheRequest() {
        // status is invalid; progressPercentage would also be invalid - the first field
        // apply() reaches must still block persistence, so any invalid field blocks the write.
        Map<String, Object> req = body("status", "archived", "progressPercentage", 999);
        assertThrows(IllegalArgumentException.class, () -> controller.create(user, req));
        verify(areas, never()).save(any());
    }

    // ---------- J. Update endpoint protection ----------

    @Test
    void updateRejectsOutOfRangeProgressPercentage() {
        LearningArea existing = existingArea();
        assertThrows(IllegalArgumentException.class,
                () -> controller.update(user, existing.id, Map.of("progressPercentage", 150)));
        assertOriginalValuesUnchanged(existing);
        verify(areas, never()).save(any());
    }

    @Test
    void updateRejectsNegativeTotalHoursSpent() {
        LearningArea existing = existingArea();
        assertThrows(IllegalArgumentException.class,
                () -> controller.update(user, existing.id, Map.of("totalHoursSpent", -1)));
        assertOriginalValuesUnchanged(existing);
        verify(areas, never()).save(any());
    }

    @Test
    void updateRejectsInvalidStatusValue() {
        LearningArea existing = existingArea();
        assertThrows(IllegalArgumentException.class,
                () -> controller.update(user, existing.id, Map.of("status", "on_hold")));
        assertOriginalValuesUnchanged(existing);
        verify(areas, never()).save(any());
    }

    @Test
    void updateRejectsInvalidTypeValue() {
        LearningArea existing = existingArea();
        assertThrows(IllegalArgumentException.class,
                () -> controller.update(user, existing.id, Map.of("type", "video")));
        assertOriginalValuesUnchanged(existing);
        verify(areas, never()).save(any());
    }

    // ---------- A valid field followed by an invalid field must not partially apply ----------

    @Test
    void updateRejectsWhenAValidFieldIsFollowedByAnInvalidFieldAndAppliesNeitherOne() {
        // title is valid and is the first field apply() ever processes; status here is
        // invalid. Before this fix, title would already have been written onto the
        // managed entity by the time the status check threw - only the repository.save()
        // call was ever prevented, not the in-memory mutation.
        LearningArea existing = existingArea();
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("title", "Renamed while an invalid field is also present");
        req.put("status", "archived");

        assertThrows(IllegalArgumentException.class, () -> controller.update(user, existing.id, req));

        assertOriginalValuesUnchanged(existing);
        verify(areas, never()).save(any());
    }

    @Test
    void updateRejectsWhenSeveralValidFieldsPrecedeOneInvalidFieldAndAppliesNoneOfThem() {
        // title, type, and progressPercentage are all individually valid and are each
        // processed before totalHoursSpent in apply(). The negative totalHoursSpent at
        // the end must block every one of the earlier, valid fields from being applied.
        LearningArea existing = existingArea();
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("title", "New title");
        req.put("type", "book");
        req.put("progressPercentage", 75);
        req.put("totalHoursSpent", -10);

        assertThrows(IllegalArgumentException.class, () -> controller.update(user, existing.id, req));

        assertOriginalValuesUnchanged(existing);
        verify(areas, never()).save(any());
    }

    @Test
    void updateAcceptsValidChangesAndPersistsThem() {
        LearningArea existing = existingArea();
        Map<String, Object> out = controller.update(user, existing.id, Map.of(
                "status", "completed", "type", "book", "progressPercentage", 100, "totalHoursSpent", 20.0));
        assertEquals("completed", out.get("status"));
        assertEquals("book", out.get("type"));
        assertEquals(100, out.get("progressPercentage"));
        assertEquals(20.0, out.get("totalHoursSpent"));
        verify(areas).save(existing);
    }

    // ---------- Existing data is not disturbed by a rejected update ----------

    @Test
    void rejectedUpdateNeverPersistsAndLeavesStoredValuesUntouched() {
        LearningArea existing = existingArea();

        assertThrows(IllegalArgumentException.class,
                () -> controller.update(user, existing.id, Map.of("status", "archived")));
        assertThrows(IllegalArgumentException.class,
                () -> controller.update(user, existing.id, Map.of("type", "webinar")));
        assertThrows(IllegalArgumentException.class,
                () -> controller.update(user, existing.id, Map.of("progressPercentage", -5)));
        assertThrows(IllegalArgumentException.class,
                () -> controller.update(user, existing.id, Map.of("totalHoursSpent", -5)));

        // Not one of the four rejected updates above ever reached the repository, and
        // the in-memory entity itself - not just the repository interaction - still
        // holds its original values.
        assertOriginalValuesUnchanged(existing);
        verify(areas, never()).save(any());
    }

    // ---------- Unrelated, already-working update fields still pass through ----------

    @Test
    void updateStillAppliesUnrelatedFieldsNormally() {
        LearningArea existing = existingArea();
        Map<String, Object> out = controller.update(user, existing.id, Map.of("title", "Renamed course", "goal", "Ship a project"));
        assertEquals("Renamed course", out.get("title"));
        assertEquals("Ship a project", out.get("goal"));
        // untouched fields keep their prior values
        assertEquals("active", out.get("status"));
        assertEquals("course", out.get("type"));
    }
}
