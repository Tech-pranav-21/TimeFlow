package com.timeflow.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.timeflow.entity.*;
import com.timeflow.repository.DesignatedHolidayDateRepository;
import com.timeflow.repository.WorkingDayRepository;
import jakarta.persistence.EntityManager;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Issue 24: several frontend views computed "today" (and other date
 * boundaries) from the browser's own clock via `new Date()`, which can
 * disagree with the backend's authoritative app.timezone for users whose
 * browser timezone differs from it - the backend itself was already correct
 * everywhere (TimetableController, TimeTrackingController, InsightsController
 * all use `LocalDate.now(zone)`; see TimetableTodayLockTest for existing
 * coverage of that).
 *
 * GET /api/settings now also exposes that configured timezone as
 * `appTimezone`, read-only, so the frontend can compute "today" the same way
 * the backend does (see frontend/src/lib/appDate.ts and TimeFlowContext's
 * `appTimezone`) instead of relying on the browser's own timezone.
 *
 * These tests confirm the exposed value always reflects whatever
 * `app.timezone` is actually configured - using two different deterministic
 * zones (Asia/Kolkata and America/New_York) to prove it is not hardcoded to
 * either one - and that it can never be overwritten by a client-supplied
 * value on PUT. Called directly against ProfileController with mocked
 * dependencies, the same no-Spring-context style TimetableTodayLockTest
 * already uses for TimetableController.
 */
class ProfileControllerAppTimezoneTest {

    EntityManager em;
    DesignatedHolidayDateRepository holidayDates;
    WorkingDayRepository workingDays;

    AppUser userA;

    @BeforeEach
    void setup() {
        em = mock(EntityManager.class);
        holidayDates = mock(DesignatedHolidayDateRepository.class);
        workingDays = mock(WorkingDayRepository.class);
        userA = user("usera@example.com", "usera");
        when(em.find(AppUser.class, userA.id)).thenReturn(userA);
        when(holidayDates.findByUserId(userA.id)).thenReturn(List.of());
    }

    // ---------- helpers ----------

    static AppUser user(String email, String username) {
        AppUser u = new AppUser(email, username, "hash");
        u.id = UUID.randomUUID();
        return u;
    }

    static UserSettings settingsFor(AppUser u) {
        UserSettings s = new UserSettings(u);
        s.userId = u.id;
        return s;
    }

    // ---------- A. GET /api/settings exposes the configured zone, whatever it is ----------

    @Test
    void settingsExposeTheConfiguredApplicationTimezone() {
        ProfileController controller = new ProfileController(em, holidayDates, workingDays, "Asia/Kolkata");
        when(em.find(UserSettings.class, userA.id)).thenReturn(settingsFor(userA));

        Map<String, Object> result = controller.getSettings(userA);

        assertEquals("Asia/Kolkata", result.get("appTimezone"));
    }

    @Test
    void settingsReflectWhateverTimezoneIsActuallyConfigured_notHardcoded() {
        // A different configured zone must produce a different exposed value -
        // proves this isn't hardcoded to Asia/Kolkata (or any other zone) in
        // ProfileController itself, only driven by the injected app.timezone.
        ProfileController controller = new ProfileController(em, holidayDates, workingDays, "America/New_York");
        when(em.find(UserSettings.class, userA.id)).thenReturn(settingsFor(userA));

        Map<String, Object> result = controller.getSettings(userA);

        assertEquals("America/New_York", result.get("appTimezone"));
    }

    // ---------- B. It is genuinely read-only ----------

    @Test
    void updateSettingsCannotOverrideTheConfiguredTimezone() {
        ProfileController controller = new ProfileController(em, holidayDates, workingDays, "Asia/Kolkata");
        when(em.find(UserSettings.class, userA.id)).thenReturn(settingsFor(userA));

        Map<String, Object> r = new LinkedHashMap<>();
        r.put("appTimezone", "Pacific/Kiritimati"); // client attempts to override
        r.put("theme", "dark"); // a real, settable field - confirms the rest of the request still applies normally

        Map<String, Object> result = controller.updateSettings(userA, r);

        assertEquals("Asia/Kolkata", result.get("appTimezone"), "appTimezone must stay server-authoritative, never client-settable");
        assertEquals("dark", result.get("theme"));
    }

    @Test
    void profileSyncsPrimaryGoalsAndMainGoalWithoutLosingExistingData() {
        ProfileController controller = new ProfileController(em, holidayDates, workingDays, "Asia/Kolkata");
        Profile profile = new Profile(userA);
        profile.userId = userA.id;
        profile.mainGoal = "Existing single goal";
        when(em.find(Profile.class, userA.id)).thenReturn(profile);

        // Existing mainGoal is surfaced in primaryGoals too
        Map<String, Object> initial = controller.getProfile(userA);
        assertEquals("Existing single goal", initial.get("mainGoal"));
        assertEquals(List.of("Existing single goal"), initial.get("primaryGoals"));

        // Updating via primaryGoals persists to mainGoal and returns both
        Map<String, Object> updated = controller.updateProfile(userA, Map.of(
                "primaryGoals", List.of("  Goal one  ", "", "Goal two")
        ));
        assertEquals("Goal one\nGoal two", updated.get("mainGoal"));
        assertEquals(List.of("Goal one", "Goal two"), updated.get("primaryGoals"));
    }
}
