package com.timeflow.postgres;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import com.timeflow.timetable.ScheduleExecutionService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.SQLException;
import java.time.*;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P3.3 regression and Hibernate SQL query-count verification for
 * {@link ScheduleExecutionService#reconcileUserSchedule} against a real PostgreSQL database.
 */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(properties = {
        "app.jwt.secret=postgres-integration-test-secret-0123456789-abcdefghijklmnop",
        "app.jwt.expiry-minutes=60",
        "app.timezone=Asia/Kolkata",
        "spring.jpa.properties.hibernate.generate_statistics=true"
})
class PostgresScheduleReconciliationOptimizationTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ScheduleExecutionService scheduleExecutionService;

    @Autowired private UserRepository userRepository;
    @Autowired private TimetableMonthRepository monthRepository;
    @Autowired private TimetableEntryRepository entryRepository;
    @Autowired private HolidayScheduleRepository holidayScheduleRepository;
    @Autowired private HolidayOverrideRepository holidayOverrideRepository;
    @Autowired private HolidayEntryStatusRepository holidayEntryStatusRepository;
    @Autowired private ActiveTimerRepository activeTimerRepository;
    @Autowired private TimeRecordRepository timeRecordRepository;

    private AppUser user;

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestDatabase::url);
        registry.add("spring.datasource.username", PostgresTestDatabase::username);
        registry.add("spring.datasource.password", PostgresTestDatabase::password);
    }

    @BeforeAll
    static void startFromEmptyDb() throws SQLException {
        PostgresTestDatabase.wipe();
    }

    @BeforeEach
    void setup() throws SQLException {
        PostgresTestDatabase.exec("TRUNCATE TABLE users CASCADE");
        user = userRepository.saveAndFlush(new AppUser("reconcile-p33@example.com", "reconcilep33", "hash"));
    }

    private Instant ist(LocalDate date, int hour, int minute, int second) {
        return ZonedDateTime.of(date, LocalTime.of(hour, minute, second), IST).toInstant();
    }

    @Test
    void reconcilesNullStatusAndSkipsHolidayQueriesWhenNoActiveOverrides() {
        LocalDate today = LocalDate.of(2026, 9, 15);
        LocalDate yesterday = today.minusDays(1);
        LocalDate tomorrow = today.plusDays(1);

        TimetableMonth month = new TimetableMonth(user, "2026-09");
        TimetableEntry pastDone = new TimetableEntry(month, yesterday, "Past Done", "08:00", "09:00", null, null, false);
        pastDone.scheduleType = "personal";
        pastDone.status = "done";

        TimetableEntry todayEndedStarted = new TimetableEntry(month, today, "Today Started", "08:00", "09:00", null, null, false);
        todayEndedStarted.scheduleType = "personal";
        todayEndedStarted.startedAt = ist(today, 8, 0, 0);
        todayEndedStarted.executionTiming = "on_time";
        todayEndedStarted.status = "pending";

        TimetableEntry todayEndedNullStatus = new TimetableEntry(month, today, "Today Null Status", "09:00", "10:00", null, null, false);
        todayEndedNullStatus.scheduleType = "personal";
        todayEndedNullStatus.status = "pending";

        TimetableEntry todayFixed = new TimetableEntry(month, today, "Fixed Class", "09:00", "10:00", null, null, false);
        todayFixed.scheduleType = "fixed";
        todayFixed.status = "pending";

        TimetableEntry futureEntry = new TimetableEntry(month, tomorrow, "Tomorrow", "09:00", "10:00", null, null, false);
        futureEntry.scheduleType = "personal";
        futureEntry.status = "pending";

        month.entries.addAll(List.of(pastDone, todayEndedStarted, todayEndedNullStatus, todayFixed, futureEntry));
        monthRepository.saveAndFlush(month);

        // Set status = NULL directly in PostgreSQL to verify SQL NULL inclusion (if nullable in schema) or test non-finalized status
        Integer isNullable = jdbc.queryForObject(
                "SELECT CASE WHEN is_nullable = 'YES' THEN 1 ELSE 0 END FROM information_schema.columns " +
                "WHERE table_name = 'timetable_entries' AND column_name = 'status'",
                Integer.class
        );
        if (isNullable != null && isNullable == 1) {
            jdbc.update("UPDATE timetable_entries SET status = NULL WHERE title = ?", "Today Null Status");
        }

        // Disabled and future holiday overrides should NOT trigger holiday schedule/status queries
        holidayOverrideRepository.saveAndFlush(new HolidayOverride(user, yesterday, false));
        holidayOverrideRepository.saveAndFlush(new HolidayOverride(user, tomorrow, true));

        HolidaySchedule hs = new HolidaySchedule(user);
        HolidayScheduleEntry hse = new HolidayScheduleEntry(hs, "Holiday Study", "09:00", "10:00", null, null);
        hse.scheduleType = "personal";
        hs.entries.add(hse);
        holidayScheduleRepository.saveAndFlush(hs);

        // Active timer must remain untouched
        ActiveTimer timer = new ActiveTimer();
        timer.user = user;
        timer.title = "Active Timer";
        timer.plannedMinutes = 25;
        timer.startTime = ist(today, 9, 50, 0);
        activeTimerRepository.saveAndFlush(timer);

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.clear();

        int updated = scheduleExecutionService.reconcileUserSchedule(user, ist(today, 10, 0, 0));
        assertEquals(2, updated);

        long firstRunStatements = stats.getPrepareStatementCount();
        assertTrue(firstRunStatements <= 8, "Expected bounded SQL statements on update run, got " + firstRunStatements);

        // Second run is a no-op: read-only pre-check returns 0 without opening a write transaction
        stats.clear();
        int secondUpdated = scheduleExecutionService.reconcileUserSchedule(user, ist(today, 10, 1, 0));
        assertEquals(0, secondUpdated);
        assertEquals(0, stats.getEntityInsertCount());
        assertEquals(0, stats.getEntityUpdateCount());
        assertTrue(stats.getPrepareStatementCount() <= 2,
                "Expected at most 2 read-only SQL statements on no-op run, got " + stats.getPrepareStatementCount());

        // Verify persisted states
        List<TimetableEntry> persisted = entryRepository.findByTimetableMonthUserId(user.id);
        assertEquals("done", persisted.stream().filter(e -> e.title.equals("Today Started")).findFirst().orElseThrow().status);
        assertEquals("not_done", persisted.stream().filter(e -> e.title.equals("Today Null Status")).findFirst().orElseThrow().status);
        assertEquals("pending", persisted.stream().filter(e -> e.title.equals("Fixed Class")).findFirst().orElseThrow().status);
        assertEquals("pending", persisted.stream().filter(e -> e.title.equals("Tomorrow")).findFirst().orElseThrow().status);

        // Active timer untouched, no time records created
        assertTrue(activeTimerRepository.findByUserId(user.id).isPresent());
        assertEquals(0, timeRecordRepository.count());
    }

    @Test
    void reconcilesActiveHolidayOverridesWithoutDuplicatingFinalizedStatuses() {
        LocalDate today = LocalDate.of(2026, 9, 15);
        LocalDate yesterday = today.minusDays(1);

        HolidaySchedule hs = new HolidaySchedule(user);
        HolidayScheduleEntry hseDone = new HolidayScheduleEntry(hs, "Morning Walk", "07:00", "08:00", null, null);
        hseDone.scheduleType = "personal";
        HolidayScheduleEntry hseOpen = new HolidayScheduleEntry(hs, "Deep Work", "09:00", "10:00", null, null);
        hseOpen.scheduleType = "personal";
        HolidayScheduleEntry hseFixed = new HolidayScheduleEntry(hs, "Fixed Break", "09:00", "10:00", null, null);
        hseFixed.scheduleType = "fixed";
        hs.entries.addAll(List.of(hseDone, hseOpen, hseFixed));
        hs = holidayScheduleRepository.saveAndFlush(hs);

        UUID doneEntryId = hs.entries.stream().filter(e -> e.title.equals("Morning Walk")).findFirst().orElseThrow().id;
        HolidayScheduleEntry doneEntryRef = hs.entries.stream().filter(e -> e.id.equals(doneEntryId)).findFirst().orElseThrow();

        holidayOverrideRepository.saveAndFlush(new HolidayOverride(user, today, true));

        HolidayEntryStatus existingDone = new HolidayEntryStatus(user, doneEntryRef, today, "done");
        existingDone.completedAt = ist(today, 7, 55, 0);
        holidayEntryStatusRepository.saveAndFlush(existingDone);

        // Historical status on yesterday (no active override) should not block or be touched
        HolidayEntryStatus historical = new HolidayEntryStatus(user, doneEntryRef, yesterday, "not_done");
        holidayEntryStatusRepository.saveAndFlush(historical);

        int updated = scheduleExecutionService.reconcileUserSchedule(user, ist(today, 10, 5, 0));
        assertEquals(1, updated);

        // Idempotent second run
        assertEquals(0, scheduleExecutionService.reconcileUserSchedule(user, ist(today, 10, 6, 0)));

        List<HolidayEntryStatus> todayStatuses = holidayEntryStatusRepository.findByUserIdAndDate(user.id, today);
        assertEquals(2, todayStatuses.size());
    }
}
