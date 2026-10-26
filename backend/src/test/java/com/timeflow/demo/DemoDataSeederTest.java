package com.timeflow.demo;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * TIMEFLOW-FIX-30 Stage 3: DemoDataSeeder against mocked repositories - same mock + "thenAnswer"
 * style already used elsewhere in this suite (e.g. DataControllerResetTest, OwnershipHttpTest),
 * no database involved. Verifies the session itself (isDemo, expiry) and that every module gets
 * at least some seed data, without pinning down every seeded field (that would just duplicate
 * the seeder's own source as assertions).
 */
class DemoDataSeederTest {

    UserRepository users;
    CategoryRepository categories;
    TaskRepository tasks;
    TimetableMonthRepository timetableMonths;
    LearningAreaRepository learningAreas;
    RoadmapRepository roadmaps;
    MonthlyRoadmapSelectionRepository monthlySelections;
    TimeRecordRepository timeRecords;
    PasswordEncoder passwordEncoder;
    EntityManager em;

    DemoDataSeeder seeder;

    @BeforeEach
    void setup() {
        users = mock(UserRepository.class);
        categories = mock(CategoryRepository.class);
        tasks = mock(TaskRepository.class);
        timetableMonths = mock(TimetableMonthRepository.class);
        learningAreas = mock(LearningAreaRepository.class);
        roadmaps = mock(RoadmapRepository.class);
        monthlySelections = mock(MonthlyRoadmapSelectionRepository.class);
        timeRecords = mock(TimeRecordRepository.class);
        passwordEncoder = mock(PasswordEncoder.class);
        em = mock(EntityManager.class);

        when(users.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(categories.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(tasks.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(timetableMonths.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(learningAreas.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(roadmaps.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(monthlySelections.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(timeRecords.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(passwordEncoder.encode(any())).thenReturn("$2a$10$fakehashfakehashfakehashfakehashfakehashfakehashfa");

        seeder = new DemoDataSeeder(users, categories, tasks, timetableMonths, learningAreas,
                roadmaps, monthlySelections, timeRecords, passwordEncoder, em, "Asia/Kolkata");
    }

    @Test
    void createsAnIsolatedDemoUserWithATwoHourExpiryWindow() {
        Instant before = Instant.now();
        AppUser demoUser = seeder.createDemoSession();
        Instant after = Instant.now();

        assertTrue(demoUser.isDemo);
        assertNotNull(demoUser.demoExpiresAt);
        assertNotNull(demoUser.demoLastActivityAt);
        assertTrue(demoUser.email.startsWith("demo-") && demoUser.email.endsWith("@timeflow.demo"));
        assertTrue(demoUser.username.startsWith("demo-"));

        Duration lifetime = Duration.between(before, demoUser.demoExpiresAt);
        assertTrue(lifetime.compareTo(Duration.ofHours(2).minusMinutes(1)) >= 0
                        && lifetime.compareTo(Duration.ofHours(2).plusMinutes(1)) <= 0,
                "expiry should be ~2 hours out, was " + lifetime);
        // demoLastActivityAt is set once, at session creation, to "now" at that moment - so it
        // must fall within [before, after], not merely avoid the impossible case of being both
        // before `before` and after `after` at once.
        assertFalse(demoUser.demoLastActivityAt.isBefore(before));
        assertFalse(demoUser.demoLastActivityAt.isAfter(after));
    }

    @Test
    void twoSeparateSessionsNeverShareEmailOrUsername() {
        AppUser first = seeder.createDemoSession();
        AppUser second = seeder.createDemoSession();

        assertNotEquals(first.email, second.email);
        assertNotEquals(first.username, second.username);
    }

    @Test
    void seedsCategoriesTasksLearningAreasAndTimeRecords() {
        seeder.createDemoSession();

        ArgumentCaptor<Category> categoryCaptor = ArgumentCaptor.forClass(Category.class);
        verify(categories, atLeast(3)).save(categoryCaptor.capture());
        assertTrue(categoryCaptor.getAllValues().stream().allMatch(c -> c.user.isDemo));

        ArgumentCaptor<Task> taskCaptor = ArgumentCaptor.forClass(Task.class);
        verify(tasks, atLeastOnce()).save(taskCaptor.capture());
        List<Task> savedTasks = taskCaptor.getAllValues();
        assertFalse(savedTasks.isEmpty());
        assertTrue(savedTasks.stream().anyMatch(t -> "completed".equals(t.status) && t.completedAt != null));
        assertTrue(savedTasks.stream().allMatch(t -> t.user.isDemo && t.title != null && !t.title.isBlank()));

        verify(learningAreas, atLeast(2)).save(any(LearningArea.class));
        verify(timeRecords, atLeastOnce()).save(any(TimeRecord.class));
        verify(roadmaps, times(1)).save(any(Roadmap.class));
        verify(monthlySelections, times(1)).save(any(MonthlyRoadmapSelection.class));
        verify(timetableMonths, times(1)).save(any(TimetableMonth.class));
    }

    @Test
    void seededTimetableMonthHasNoOverlappingEntriesOnAnySingleDate() {
        ArgumentCaptor<TimetableMonth> captor = ArgumentCaptor.forClass(TimetableMonth.class);
        seeder.createDemoSession();
        verify(timetableMonths).save(captor.capture());

        TimetableMonth month = captor.getValue();
        assertFalse(month.entries.isEmpty(), "expected generated timetable entries for the current month");

        // Group by date and check no two entries on the same date overlap - the same invariant
        // TimetableController enforces for real writes (validateNoOverlaps), even though seeding
        // bypasses the controller entirely.
        var byDate = month.entries.stream().collect(java.util.stream.Collectors.groupingBy(e -> e.date));
        for (var entries : byDate.values()) {
            for (int i = 0; i < entries.size(); i++) {
                for (int j = i + 1; j < entries.size(); j++) {
                    TimetableEntry a = entries.get(i);
                    TimetableEntry b = entries.get(j);
                    boolean overlap = a.startTime.compareTo(b.endTime) < 0 && b.startTime.compareTo(a.endTime) < 0;
                    assertFalse(overlap, "unexpected overlap between \"" + a.title + "\" and \"" + b.title + "\" on " + a.date);
                }
            }
        }
    }

    @Test
    void seededRoadmapTopicsHaveDistinctMonthTitleCombinationsPerRoadmap() {
        ArgumentCaptor<Roadmap> captor = ArgumentCaptor.forClass(Roadmap.class);
        seeder.createDemoSession();
        verify(roadmaps).save(captor.capture());

        Roadmap roadmap = captor.getValue();
        assertFalse(roadmap.topics.isEmpty());
        long distinctKeys = roadmap.topics.stream().map(t -> t.month + "|" + t.title).distinct().count();
        assertEquals(roadmap.topics.size(), distinctKeys, "roadmap_topics has a UNIQUE(roadmap_id, month, title) constraint");
    }

    @Test
    void persistsProfileAndSettingsForTheDemoUser() {
        seeder.createDemoSession();

        ArgumentCaptor<Object> persisted = ArgumentCaptor.forClass(Object.class);
        verify(em, times(2)).persist(persisted.capture());
        assertTrue(persisted.getAllValues().stream().anyMatch(o -> o instanceof Profile));
        assertTrue(persisted.getAllValues().stream().anyMatch(o -> o instanceof UserSettings));
    }
}
