package com.timeflow.timetable;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class ScheduleExecutionService {
    private final TimetableEntryRepository entryRepo;
    private final HolidayScheduleRepository holidays;
    private final HolidayScheduleEntryRepository holidayEntries;
    private final HolidayEntryStatusRepository holidayEntryStatuses;
    private final HolidayOverrideRepository overrides;
    private final ZoneId zone;

    @Autowired
    public ScheduleExecutionService(
            TimetableEntryRepository entryRepo,
            HolidayScheduleRepository holidays,
            HolidayScheduleEntryRepository holidayEntries,
            HolidayEntryStatusRepository holidayEntryStatuses,
            HolidayOverrideRepository overrides,
            @Value("${app.timezone:Asia/Kolkata}") String timezone) {
        this.entryRepo = entryRepo;
        this.holidays = holidays;
        this.holidayEntries = holidayEntries;
        this.holidayEntryStatuses = holidayEntryStatuses;
        this.overrides = overrides;
        this.zone = ZoneId.of(timezone);
    }

    @Transactional
    public TimetableEntry startEntry(AppUser user, UUID entryId, Instant now) {
        TimetableEntry e = entryRepo.findByIdAndTimetableMonthUserId(entryId, user.id)
                .orElseThrow(() -> new NoSuchElementException("Not found"));
        if (!"personal".equalsIgnoreCase(e.scheduleType)) {
            throw new IllegalArgumentException("Only personal activities can be started");
        }
        if ("done".equals(e.status) || "not_done".equals(e.status)) {
            throw new IllegalArgumentException("Activity is already finalized");
        }
        if (e.startedAt != null) {
            return e;
        }

        LocalDate today = now.atZone(zone).toLocalDate();
        LocalTime nowTime = now.atZone(zone).toLocalTime();
        LocalTime start = LocalTime.parse(e.startTime);
        LocalTime end = LocalTime.parse(e.endTime);

        if (e.date.isAfter(today) || (e.date.equals(today) && nowTime.isBefore(start))) {
            throw new IllegalArgumentException("Cannot start an activity before its scheduled start time");
        }
        if (e.date.isBefore(today) || !nowTime.isBefore(end)) {
            e.status = "not_done";
            entryRepo.saveAndFlush(e);
            throw new IllegalArgumentException("Activity has already passed its scheduled end time");
        }

        e.startedAt = now;
        if (nowTime.truncatedTo(ChronoUnit.MINUTES).isAfter(start)) {
            e.executionTiming = "delayed";
            e.status = "delayed";
        } else {
            e.executionTiming = "on_time";
            e.status = "pending";
        }
        return entryRepo.saveAndFlush(e);
    }

    @Transactional
    public HolidayEntryStatus startHolidayEntry(AppUser user, UUID holidayEntryId, LocalDate date, Instant now) {
        HolidayScheduleEntry hse = holidayEntries.findByIdAndScheduleUserId(holidayEntryId, user.id)
                .orElseThrow(() -> new NoSuchElementException("Not found"));
        if (!"personal".equalsIgnoreCase(hse.scheduleType)) {
            throw new IllegalArgumentException("Only personal activities can be started");
        }

        HolidayEntryStatus hes = holidayEntryStatuses
                .findByUserIdAndHolidayEntryIdAndDate(user.id, holidayEntryId, date)
                .orElseGet(() -> new HolidayEntryStatus(user, hse, date, "pending"));

        if ("done".equals(hes.status) || "not_done".equals(hes.status)) {
            throw new IllegalArgumentException("Activity is already finalized");
        }
        if (hes.startedAt != null) {
            return hes;
        }

        LocalDate today = now.atZone(zone).toLocalDate();
        LocalTime nowTime = now.atZone(zone).toLocalTime();
        LocalTime start = LocalTime.parse(hse.startTime);
        LocalTime end = LocalTime.parse(hse.endTime);

        if (date.isAfter(today) || (date.equals(today) && nowTime.isBefore(start))) {
            throw new IllegalArgumentException("Cannot start an activity before its scheduled start time");
        }
        if (date.isBefore(today) || !nowTime.isBefore(end)) {
            hes.status = "not_done";
            hes.updatedAt = now;
            holidayEntryStatuses.saveAndFlush(hes);
            throw new IllegalArgumentException("Activity has already passed its scheduled end time");
        }

        hes.startedAt = now;
        if (nowTime.truncatedTo(ChronoUnit.MINUTES).isAfter(start)) {
            hes.executionTiming = "delayed";
            hes.status = "delayed";
        } else {
            hes.executionTiming = "on_time";
            hes.status = "pending";
        }
        hes.updatedAt = now;
        return holidayEntryStatuses.saveAndFlush(hes);
    }

    @Transactional
    public int reconcileUserSchedule(AppUser user, Instant now) {
        LocalDate today = now.atZone(zone).toLocalDate();
        LocalTime nowTime = now.atZone(zone).toLocalTime();
        int updated = 0;

        List<TimetableEntry> allEntries = entryRepo.findByTimetableMonthUserId(user.id);
        List<TimetableEntry> modifiedEntries = new ArrayList<>();
        for (TimetableEntry e : allEntries) {
            if (!"personal".equalsIgnoreCase(e.scheduleType)) continue;
            if ("done".equals(e.status) || "not_done".equals(e.status)) continue;

            LocalTime end = LocalTime.parse(e.endTime);
            boolean ended = e.date.isBefore(today) || (e.date.equals(today) && !nowTime.isBefore(end));
            if (!ended) continue;

            if (e.startedAt != null) {
                e.status = "done";
                e.completedAt = ZonedDateTime.of(e.date, end, zone).toInstant();
            } else {
                e.status = "not_done";
            }
            modifiedEntries.add(e);
            updated++;
        }
        if (!modifiedEntries.isEmpty()) {
            entryRepo.saveAll(modifiedEntries);
        }

        HolidaySchedule hs = holidays.findByUserId(user.id).orElse(null);
        if (hs != null && !hs.entries.isEmpty()) {
            List<HolidayOverride> activeOverrides = overrides.findByUserId(user.id).stream()
                    .filter(ho -> ho.useHolidaySchedule && ho.date != null && !ho.date.isAfter(today))
                    .toList();
            if (!activeOverrides.isEmpty()) {
                Map<LocalDate, Map<UUID, HolidayEntryStatus>> statusesByDate = new HashMap<>();
                for (HolidayEntryStatus s : holidayEntryStatuses.findByUserId(user.id)) {
                    if (s.date != null && s.holidayEntry != null && s.holidayEntry.id != null) {
                        statusesByDate
                                .computeIfAbsent(s.date, k -> new HashMap<>())
                                .put(s.holidayEntry.id, s);
                    }
                }

                List<HolidayEntryStatus> modifiedHoliday = new ArrayList<>();
                for (HolidayOverride ho : activeOverrides) {
                    Map<UUID, HolidayEntryStatus> statusMap = statusesByDate.getOrDefault(ho.date, Map.of());

                    for (HolidayScheduleEntry hse : hs.entries) {
                        if (!"personal".equalsIgnoreCase(hse.scheduleType)) continue;
                        LocalTime end = LocalTime.parse(hse.endTime);
                        boolean ended = ho.date.isBefore(today) || (ho.date.equals(today) && !nowTime.isBefore(end));
                        if (!ended) continue;

                        HolidayEntryStatus existing = statusMap.get(hse.id);
                        if (existing != null && ("done".equals(existing.status) || "not_done".equals(existing.status))) {
                            continue;
                        }
                        HolidayEntryStatus target = existing != null
                                ? existing
                                : new HolidayEntryStatus(user, hse, ho.date, "pending");
                        if (target.startedAt != null) {
                            target.status = "done";
                            target.completedAt = ZonedDateTime.of(ho.date, end, zone).toInstant();
                        } else {
                            target.status = "not_done";
                        }
                        target.updatedAt = now;
                        modifiedHoliday.add(target);
                        updated++;
                    }
                }
                if (!modifiedHoliday.isEmpty()) {
                    holidayEntryStatuses.saveAll(modifiedHoliday);
                }
            }
        }

        return updated;
    }
}
