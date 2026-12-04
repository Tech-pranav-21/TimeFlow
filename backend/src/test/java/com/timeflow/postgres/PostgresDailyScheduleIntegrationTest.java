package com.timeflow.postgres;

import com.timeflow.controller.TimetableController;
import com.timeflow.entity.AppUser;
import com.timeflow.entity.HolidaySchedule;
import com.timeflow.entity.HolidayScheduleEntry;
import com.timeflow.entity.TimetableEntry;
import com.timeflow.repository.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
@SpringBootTest(properties = {
        "app.jwt.secret=postgres-integration-test-secret-0123456789-abcdefghijklmnop",
        "app.jwt.expiry-minutes=60"
})
class PostgresDailyScheduleIntegrationTest {

    @Autowired private UserRepository userRepository;
    @Autowired private TimetableController timetableController;
    @Autowired private TimetableMonthRepository monthRepository;
    @Autowired private TimetableEntryRepository entryRepository;
    @Autowired private HolidayScheduleRepository holidayScheduleRepository;
    @Autowired private HolidayEntryStatusRepository holidayEntryStatusRepository;

    private AppUser user;

    @DynamicPropertySource
    static void registerDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestDatabase::url);
        registry.add("spring.datasource.username", PostgresTestDatabase::username);
        registry.add("spring.datasource.password", PostgresTestDatabase::password);
        registry.add("spring.flyway.enabled", () -> "true");
    }

    @BeforeAll
    static void migrate() throws SQLException {
        PostgresTestDatabase.wipe();
        Flyway.configure()
                .dataSource(PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password())
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    @BeforeEach
    void setupUser() throws SQLException {
        PostgresTestDatabase.exec("TRUNCATE TABLE users CASCADE");
        user = userRepository.saveAndFlush(new AppUser("daily@example.com", "dailyuser", "hash"));
    }

    @Test
    void commitmentGroupCreateRollsBackAtomicallyOnOverlapAndUpdateDeleteWork() {
        LocalDate future = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(3);
        String ym = future.toString().substring(0, 7);

        // Existing entry 14:00-15:00
        timetableController.add(user, Map.of(
                "month", ym,
                "targetDateOnly", future.toString(),
                "entry", Map.of(
                        "title", "Existing Block",
                        "startTime", "14:00",
                        "endTime", "15:00",
                        "scheduleType", "personal"
                )
        ));

        // Attempt 3-segment commitment group where segment 2 overlaps 14:00-15:00 -> MUST roll back segment 1!
        assertThrows(IllegalArgumentException.class, () -> timetableController.createCommitmentGroup(user, Map.of(
                "month", ym,
                "date", future.toString(),
                "segments", List.of(
                        Map.of("title", "College", "startTime", "09:00", "endTime", "11:00"),
                        Map.of("title", "College", "startTime", "12:00", "endTime", "14:30")
                )
        )));

        assertEquals(1, entryRepository.findByTimetableMonthUserIdAndDate(user.id, future).size());

        // Valid 3-segment commitment group (09-11, 12-14, 15-17)
        Map<String, Object> created = timetableController.createCommitmentGroup(user, Map.of(
                "month", ym,
                "date", future.toString(),
                "segments", List.of(
                        Map.of("title", "College", "startTime", "09:00", "endTime", "11:00"),
                        Map.of("title", "College", "startTime", "12:00", "endTime", "14:00"),
                        Map.of("title", "College", "startTime", "15:00", "endTime", "17:00")
                )
        ));
        UUID groupId = UUID.fromString((String) created.get("commitmentGroupId"));
        assertEquals(4, entryRepository.findByTimetableMonthUserIdAndDate(user.id, future).size());

        // Update group to 2 segments -> replaces all 3 with 2
        timetableController.updateCommitmentGroup(user, groupId, Map.of(
                "month", ym,
                "date", future.toString(),
                "segments", List.of(
                        Map.of("title", "College Lab", "startTime", "09:00", "endTime", "12:00"),
                        Map.of("title", "College Lab", "startTime", "15:00", "endTime", "17:00")
                )
        ));
        assertEquals(3, entryRepository.findByTimetableMonthUserIdAndDate(user.id, future).size());

        // Delete group -> removes only the 2 group segments, leaves Existing Block intact
        Map<String, Object> deleted = timetableController.deleteCommitmentGroup(user, groupId, ym, future.toString());
        assertEquals(2, deleted.get("deletedCount"));
        assertEquals(1, entryRepository.findByTimetableMonthUserIdAndDate(user.id, future).size());
    }

    @Test
    void batchWeekdayPatternRollsBackAllDaysIfOneDayFails() {
        LocalDate future = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(5);
        String ym = future.toString().substring(0, 7);

        // Attempting batch with invalid dayOfWeek=9 on second item must roll back day 1
        assertThrows(IllegalArgumentException.class, () -> timetableController.patternBatch(user, Map.of(
                "month", ym,
                "patterns", List.of(
                        Map.of("dayOfWeek", 1, "patternItems", List.of(
                                Map.of("title", "Run", "startTime", "07:00", "endTime", "08:00", "scheduleType", "personal")
                        )),
                        Map.of("dayOfWeek", 9, "patternItems", List.of(
                                Map.of("title", "Bad", "startTime", "07:00", "endTime", "08:00")
                        ))
                )
        )));

        assertTrue(monthRepository.findByUserIdAndMonthAndType(user.id, ym, "normal")
                .map(m -> m.entries.isEmpty() && m.patterns.isEmpty())
                .orElse(true));
    }

    @Test
    void holidayEntryStatusesPersistIndependentlyAcrossDatesInPostgres() {
        HolidaySchedule hs = new HolidaySchedule(user);
        HolidayScheduleEntry entry = new HolidayScheduleEntry(hs, "Study", "10:00", "11:00", null, null);
        entry.scheduleType = "personal";
        hs.entries.add(entry);
        hs = holidayScheduleRepository.saveAndFlush(hs);
        UUID entryId = hs.entries.get(0).id;

        timetableController.updateHolidayEntryStatus(user, entryId, Map.of("date", "2026-12-10", "status", "done"));
        timetableController.updateHolidayEntryStatus(user, entryId, Map.of("date", "2026-12-15", "status", "delayed"));
        timetableController.updateHolidayEntryStatus(user, entryId, Map.of("date", "2026-12-20", "status", "not_done"));

        List<Map<String, Object>> decStatuses = timetableController.holidayStatuses(user, "2026-12");
        assertEquals(3, decStatuses.size());
        assertEquals(3, holidayEntryStatusRepository.findByUserId(user.id).size());
    }

    @Test
    void commitmentGroupUpdateRollsBackAtomicallyOnOverlap() {
        LocalDate future = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(4);
        String ym = future.toString().substring(0, 7);

        timetableController.add(user, Map.of(
                "month", ym,
                "targetDateOnly", future.toString(),
                "entry", Map.of(
                        "title", "Other Block",
                        "startTime", "16:00",
                        "endTime", "17:00",
                        "scheduleType", "personal"
                )
        ));

        Map<String, Object> created = timetableController.createCommitmentGroup(user, Map.of(
                "month", ym,
                "date", future.toString(),
                "segments", List.of(
                        Map.of("title", "College Morning", "startTime", "09:00", "endTime", "11:00"),
                        Map.of("title", "College Afternoon", "startTime", "12:00", "endTime", "14:00")
                )
        ));
        UUID groupId = UUID.fromString((String) created.get("commitmentGroupId"));

        List<TimetableEntry> beforeRows = entryRepository.findByTimetableMonthUserIdAndDate(user.id, future).stream()
                .sorted((a, b) -> a.startTime.compareTo(b.startTime))
                .toList();
        assertEquals(3, beforeRows.size());
        List<UUID> beforeIds = beforeRows.stream().map(e -> e.id).toList();
        List<String> beforeSignatures = beforeRows.stream()
                .map(e -> e.id + "|" + e.title + "|" + e.startTime + "|" + e.endTime)
                .toList();

        // Segment 1 (09:30-11:30) is valid, segment 2 (15:00-16:30) overlaps Other Block (16:00-17:00)
        assertThrows(IllegalArgumentException.class, () -> timetableController.updateCommitmentGroup(user, groupId, Map.of(
                "month", ym,
                "date", future.toString(),
                "segments", List.of(
                        Map.of("title", "Updated Morning", "startTime", "09:30", "endTime", "11:30"),
                        Map.of("title", "Overlapping Afternoon", "startTime", "15:00", "endTime", "16:30")
                )
        )));

        List<TimetableEntry> afterRows = entryRepository.findByTimetableMonthUserIdAndDate(user.id, future).stream()
                .sorted((a, b) -> a.startTime.compareTo(b.startTime))
                .toList();
        assertEquals(3, afterRows.size());
        assertEquals(beforeIds, afterRows.stream().map(e -> e.id).toList());
        assertEquals(beforeSignatures, afterRows.stream()
                .map(e -> e.id + "|" + e.title + "|" + e.startTime + "|" + e.endTime)
                .toList());
    }

    @Test
    void holidayStatusesAreScopedToAuthenticatedUser() {
        AppUser userB = userRepository.saveAndFlush(new AppUser("daily-b@example.com", "dailyuserb", "hash"));

        HolidaySchedule hs = new HolidaySchedule(user);
        HolidayScheduleEntry entry = new HolidayScheduleEntry(hs, "Study", "10:00", "11:00", null, null);
        entry.scheduleType = "personal";
        hs.entries.add(entry);
        hs = holidayScheduleRepository.saveAndFlush(hs);
        UUID entryId = hs.entries.get(0).id;

        timetableController.updateHolidayEntryStatus(user, entryId, Map.of("date", "2026-12-10", "status", "done"));
        timetableController.updateHolidayEntryStatus(user, entryId, Map.of("date", "2026-12-15", "status", "delayed"));

        List<Map<String, Object>> userBStatuses = timetableController.holidayStatuses(userB, "2026-12");
        assertTrue(userBStatuses.isEmpty());

        List<Map<String, Object>> userAStatuses = timetableController.holidayStatuses(user, "2026-12");
        assertEquals(2, userAStatuses.size());
    }
}
