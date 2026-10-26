package com.timeflow.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Issue 12: Reset Data must safely handle the authenticated user's active timer,
 * so a timer never survives a reset while pointing at data the reset just deleted.
 *
 * DataController.reset() and TimeTrackingController.start()/stop() are wired
 * together against shared, stateful fake repositories (backed by plain maps/lists,
 * the same "mock + thenAnswer" style already used by OwnershipValidationTest and
 * OwnershipHttpTest elsewhere in this suite) so that reset()'s
 * findByUserId(...)/deleteAll(...) calls actually observe what start()/stop() did,
 * and vice versa - without needing a real database.
 */
class DataControllerResetTest {

    UserRepository users;
    TaskRepository taskRepo;
    TimeRecordRepository recordRepo;
    RoadmapRepository roadmapRepo;
    LearningAreaRepository learningRepo;
    CategoryRepository categoryRepo;
    TimetableMonthRepository timetableMonthRepo;
    HolidayScheduleRepository holidayScheduleRepo;
    HolidayOverrideRepository holidayOverrideRepo;
    MonthlyRoadmapSelectionRepository selectionRepo;
    ActiveTimerRepository timerRepo;
    TimetableEntryRepository entryRepo;
    ProfileController profileController;

    DataController data;
    TimeTrackingController time;

    // Backing state for the fakes above, keyed the same way the real Postgres
    // schema is (active_timers.user_id is UNIQUE, so one timer per user).
    Map<UUID, ActiveTimer> timersByUser;
    Map<UUID, Task> tasksById;
    List<TimeRecord> savedRecords;

    @BeforeEach
    void setup() {
        users = mock(UserRepository.class);
        taskRepo = mock(TaskRepository.class);
        recordRepo = mock(TimeRecordRepository.class);
        roadmapRepo = mock(RoadmapRepository.class);
        learningRepo = mock(LearningAreaRepository.class);
        categoryRepo = mock(CategoryRepository.class);
        timetableMonthRepo = mock(TimetableMonthRepository.class);
        holidayScheduleRepo = mock(HolidayScheduleRepository.class);
        holidayOverrideRepo = mock(HolidayOverrideRepository.class);
        selectionRepo = mock(MonthlyRoadmapSelectionRepository.class);
        timerRepo = mock(ActiveTimerRepository.class);
        entryRepo = mock(TimetableEntryRepository.class);
        profileController = mock(ProfileController.class);

        timersByUser = new HashMap<>();
        tasksById = new HashMap<>();
        savedRecords = new ArrayList<>();

        when(timerRepo.findByUserId(any())).thenAnswer(inv -> Optional.ofNullable(timersByUser.get((UUID) inv.getArgument(0))));
        when(timerRepo.save(any())).thenAnswer(inv -> {
            ActiveTimer t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            timersByUser.put(t.user.id, t);
            return t;
        });
        doAnswer(inv -> {
            ActiveTimer t = inv.getArgument(0);
            timersByUser.remove(t.user.id);
            return null;
        }).when(timerRepo).delete(any());

        when(taskRepo.save(any())).thenAnswer(inv -> {
            Task t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            tasksById.put(t.id, t);
            return t;
        });
        when(taskRepo.findByIdAndUserId(any(), any())).thenAnswer(inv -> {
            UUID id = inv.getArgument(0);
            UUID uid = inv.getArgument(1);
            Task t = tasksById.get(id);
            return (t != null && t.user.id.equals(uid)) ? Optional.of(t) : Optional.empty();
        });
        when(taskRepo.findByUserIdOrderByDateAscTimeAsc(any())).thenAnswer(inv -> {
            UUID uid = inv.getArgument(0);
            return tasksById.values().stream().filter(t -> t.user.id.equals(uid)).toList();
        });
        doAnswer(inv -> {
            List<Task> toRemove = inv.getArgument(0);
            toRemove.forEach(t -> tasksById.remove(t.id));
            return null;
        }).when(taskRepo).deleteAll(any());

        when(recordRepo.save(any())).thenAnswer(inv -> {
            TimeRecord r = inv.getArgument(0);
            if (r.id == null) r.id = UUID.randomUUID();
            savedRecords.add(r);
            return r;
        });
        when(recordRepo.findByUserIdOrderByDateDescStartTimeDesc(any())).thenAnswer(inv -> {
            UUID uid = inv.getArgument(0);
            return savedRecords.stream().filter(r -> r.user.id.equals(uid)).toList();
        });
        doAnswer(inv -> {
            List<TimeRecord> toRemove = inv.getArgument(0);
            savedRecords.removeAll(toRemove);
            return null;
        }).when(recordRepo).deleteAll(any());

        when(roadmapRepo.findByUserIdOrderByCreatedAtDesc(any())).thenReturn(List.of());
        when(learningRepo.findByUserIdOrderByCreatedAtDesc(any())).thenReturn(List.of());

        time = new TimeTrackingController(recordRepo, timerRepo, categoryRepo, taskRepo, entryRepo, "Asia/Kolkata");
        data = new DataController(users, taskRepo, recordRepo, roadmapRepo, learningRepo, categoryRepo,
                timetableMonthRepo, holidayScheduleRepo, holidayOverrideRepo, selectionRepo, timerRepo, profileController);
    }

    // ---- Test 1: reset with no active timer ----

    @Test
    void resetWithNoActiveTimerSucceedsNormally() {
        AppUser userA = user();

        Map<String, Object> result = data.reset(userA);

        assertEquals(true, result.get("success"));
        assertTrue(timersByUser.isEmpty());
        verify(timerRepo, never()).delete(any());
    }

    // ---- Test 2: active timer linked to a task that gets deleted ----

    @Test
    void resetRemovesActiveTimerLinkedToADeletedTask() {
        AppUser userA = user();
        Task task = taskFor(userA);

        startTimer(userA, Map.of("title", "Working on report", "taskId", task.id.toString()));
        assertTrue(timersByUser.containsKey(userA.id), "timer should be active before reset");

        Map<String, Object> result = data.reset(userA);

        assertEquals(true, result.get("success"));
        assertFalse(tasksById.containsKey(task.id), "the task reset deletes must actually be gone");
        assertFalse(timersByUser.containsKey(userA.id), "no active timer may remain referencing the deleted task");
    }

    // ---- Test 3: stopping the old timer after reset cannot create a dangling time record ----

    @Test
    void stoppingTheOldTimerAfterResetCannotCreateADanglingTimeRecord() {
        AppUser userA = user();
        Task task = taskFor(userA);
        startTimer(userA, Map.of("title", "Working on report", "taskId", task.id.toString()));

        data.reset(userA);

        int recordCountBefore = savedRecords.size();
        assertThrows(NoSuchElementException.class, () -> time.stop(userA, null),
                "stopping a timer reset already cleared must fail, not fabricate a TimeRecord");
        assertEquals(recordCountBefore, savedRecords.size(), "no TimeRecord may be created from the cleared timer");
    }

    // ---- Test 4: resetting User A does not affect User B's active timer ----

    @Test
    void resetDoesNotAffectAnotherUsersActiveTimer() {
        AppUser userA = user();
        AppUser userB = user();
        startTimer(userA, Map.of("title", "A's session"));
        startTimer(userB, Map.of("title", "B's session"));
        assertTrue(timersByUser.containsKey(userA.id), "User A must have an active timer before reset");
        assertTrue(timersByUser.containsKey(userB.id), "User B must have an active timer before reset");

        // start() looks up the caller's timer to reject a second concurrent session.
        // Clear that setup history so the verifies below only measure reset().
        clearInvocations(timerRepo);

        data.reset(userA);

        assertFalse(timersByUser.containsKey(userA.id), "User A's timer should be cleared by their own reset");
        assertTrue(timersByUser.containsKey(userB.id), "User B's timer must be untouched by User A's reset");
        assertEquals("B's session", timersByUser.get(userB.id).title);

        // reset must be strictly user-scoped: it may only ever look up or delete
        // the authenticated caller's own timer, never another user's by id.
        verify(timerRepo, never()).findByUserId(userB.id);
        verify(timerRepo, never()).delete(argThat(t -> t.user.id.equals(userB.id)));
    }

    // ---- Test 5: active timer referencing timetable data that reset preserves ----

    @Test
    void resetClearsTheTimerButPreservesTheTimetableDataItReferenced() {
        AppUser userA = user();
        TimetableMonth month = new TimetableMonth(userA, "2026-09");
        TimetableEntry entry = new TimetableEntry(month, LocalDate.parse("2026-09-16"),
                "Standup", "09:00", "09:15", null, null, false);
        entry.id = UUID.randomUUID();
        when(entryRepo.findByIdAndTimetableMonthUserId(entry.id, userA.id)).thenReturn(Optional.of(entry));

        startTimer(userA, Map.of("title", "Standup", "timetableEntryId", entry.id.toString()));
        assertTrue(timersByUser.containsKey(userA.id));

        Map<String, Object> result = data.reset(userA);

        assertEquals(true, result.get("success"));
        // the timer (in-progress tracking state) is cleared like any other timer...
        assertFalse(timersByUser.containsKey(userA.id));
        // ...but reset never calls into timetable repositories at all, so the
        // TimetableMonth/TimetableEntry the timer referenced is left completely
        // untouched, matching the existing "timetable is preserved" reset semantics.
        // (DataController isn't even given a TimetableEntryRepository - it has no
        // way to delete timetable entries even if it wanted to.)
        verifyNoInteractions(timetableMonthRepo);
    }

    // ---- helpers ----

    private void startTimer(AppUser owner, Map<String, Object> body) {
        Map<String, Object> b = new LinkedHashMap<>(body);
        time.start(owner, b);
    }

    private Task taskFor(AppUser owner) {
        Task task = new Task();
        task.user = owner;
        task.title = "Write report";
        task.date = LocalDate.parse("2026-09-16");
        return taskRepo.save(task);
    }

    static AppUser user() {
        UUID id = UUID.randomUUID();
        AppUser u = new AppUser(id + "@example.com", "u" + id.toString().substring(0, 8), "hash");
        u.id = id;
        return u;
    }
}
