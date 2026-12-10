package com.timeflow.timetable;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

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
    private final TransactionTemplate readOnlyTx;
    private final TransactionTemplate writeTx;

    public ScheduleExecutionService(
            TimetableEntryRepository entryRepo,
            HolidayScheduleRepository holidays,
            HolidayScheduleEntryRepository holidayEntries,
            HolidayEntryStatusRepository holidayEntryStatuses,
            HolidayOverrideRepository overrides,
            String timezone) {
        this(entryRepo, holidays, holidayEntries, holidayEntryStatuses, overrides, timezone, null);
    }

    @Autowired
    public ScheduleExecutionService(
            TimetableEntryRepository entryRepo,
            HolidayScheduleRepository holidays,
            HolidayScheduleEntryRepository holidayEntries,
            HolidayEntryStatusRepository holidayEntryStatuses,
            HolidayOverrideRepository overrides,
            @Value("${app.timezone:Asia/Kolkata}") String timezone,
            PlatformTransactionManager transactionManager) {
        this.entryRepo = entryRepo;
        this.holidays = holidays;
        this.holidayEntries = holidayEntries;
        this.holidayEntryStatuses = holidayEntryStatuses;
        this.overrides = overrides;
        this.zone = ZoneId.of(timezone);
        if (transactionManager != null) {
            TransactionTemplate ro = new TransactionTemplate(transactionManager);
            ro.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
            ro.setReadOnly(true);
            this.readOnlyTx = ro;

            TransactionTemplate rw = new TransactionTemplate(transactionManager);
            rw.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRED);
            rw.setReadOnly(false);
            this.writeTx = rw;
        } else {
            this.readOnlyTx = null;
            this.writeTx = null;
        }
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

    public int reconcileUserSchedule(AppUser user, Instant now) {
        LocalDate today = now.atZone(zone).toLocalDate();
        LocalTime nowTime = now.atZone(zone).toLocalTime();

        if (readOnlyTx != null && writeTx != null && !TransactionSynchronizationManager.isActualTransactionActive()) {
            Boolean hasDueWork = readOnlyTx.execute(status -> hasDueReconciliationWork(user.id, today, nowTime));
            if (!Boolean.TRUE.equals(hasDueWork)) {
                return 0;
            }
            Integer result = writeTx.execute(status -> reconcileUserScheduleInternal(user, today, nowTime, now));
            return result != null ? result : 0;
        }

        return reconcileUserScheduleInternal(user, today, nowTime, now);
    }

    private boolean hasDueReconciliationWork(UUID userId, LocalDate today, LocalTime nowTime) {
        List<TimetableEntry> candidates = entryRepo.findReconcilablePersonalEntriesByUserIdUpTo(userId, today);
        for (TimetableEntry e : candidates) {
            if (!"personal".equalsIgnoreCase(e.scheduleType)) continue;
            if ("done".equals(e.status) || "not_done".equals(e.status)) continue;
            if (hasEnded(e.date, LocalTime.parse(e.endTime), today, nowTime)) {
                return true;
            }
        }

        Set<LocalDate> activeDates = collectActiveHolidayDates(userId, today);
        if (activeDates.isEmpty()) {
            return false;
        }

        List<HolidayScheduleEntry> personalHolidayEntries = holidayEntries.findPersonalEntriesByUserId(userId);
        if (personalHolidayEntries.isEmpty()) {
            return false;
        }

        Set<LocalDate> endedDates = new LinkedHashSet<>();
        for (LocalDate hoDate : activeDates) {
            for (HolidayScheduleEntry hse : personalHolidayEntries) {
                if (!"personal".equalsIgnoreCase(hse.scheduleType)) continue;
                if (hasEnded(hoDate, LocalTime.parse(hse.endTime), today, nowTime)) {
                    endedDates.add(hoDate);
                    break;
                }
            }
        }
        if (endedDates.isEmpty()) {
            return false;
        }

        Map<LocalDate, Map<UUID, HolidayEntryStatus>> statusesByDate = indexHolidayStatuses(
                holidayEntryStatuses.findByUserIdAndDateIn(userId, endedDates)
        );
        for (LocalDate hoDate : endedDates) {
            Map<UUID, HolidayEntryStatus> statusMap = statusesByDate.getOrDefault(hoDate, Map.of());
            for (HolidayScheduleEntry hse : personalHolidayEntries) {
                if (!"personal".equalsIgnoreCase(hse.scheduleType)) continue;
                if (!hasEnded(hoDate, LocalTime.parse(hse.endTime), today, nowTime)) continue;
                HolidayEntryStatus existing = statusMap.get(hse.id);
                if (existing == null || (!"done".equals(existing.status) && !"not_done".equals(existing.status))) {
                    return true;
                }
            }
        }
        return false;
    }

    private int reconcileUserScheduleInternal(AppUser user, LocalDate today, LocalTime nowTime, Instant now) {
        int updated = 0;

        List<TimetableEntry> candidates = entryRepo.findReconcilablePersonalEntriesByUserIdUpTo(user.id, today);
        List<TimetableEntry> modifiedEntries = new ArrayList<>();
        for (TimetableEntry e : candidates) {
            if (!"personal".equalsIgnoreCase(e.scheduleType)) continue;
            if ("done".equals(e.status) || "not_done".equals(e.status)) continue;

            LocalTime end = LocalTime.parse(e.endTime);
            if (!hasEnded(e.date, end, today, nowTime)) continue;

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

        Set<LocalDate> activeDates = collectActiveHolidayDates(user.id, today);
        if (!activeDates.isEmpty()) {
            List<HolidayScheduleEntry> personalHolidayEntries = holidayEntries.findPersonalEntriesByUserId(user.id);
            if (!personalHolidayEntries.isEmpty()) {
                Map<LocalDate, Map<UUID, HolidayEntryStatus>> statusesByDate = indexHolidayStatuses(
                        holidayEntryStatuses.findByUserIdAndDateIn(user.id, activeDates)
                );

                List<HolidayEntryStatus> modifiedHoliday = new ArrayList<>();
                for (LocalDate hoDate : activeDates) {
                    Map<UUID, HolidayEntryStatus> statusMap = statusesByDate.getOrDefault(hoDate, Map.of());

                    for (HolidayScheduleEntry hse : personalHolidayEntries) {
                        if (!"personal".equalsIgnoreCase(hse.scheduleType)) continue;
                        LocalTime end = LocalTime.parse(hse.endTime);
                        if (!hasEnded(hoDate, end, today, nowTime)) continue;

                        HolidayEntryStatus existing = statusMap.get(hse.id);
                        if (existing != null && ("done".equals(existing.status) || "not_done".equals(existing.status))) {
                            continue;
                        }
                        HolidayEntryStatus target = existing != null
                                ? existing
                                : new HolidayEntryStatus(user, hse, hoDate, "pending");
                        if (target.startedAt != null) {
                            target.status = "done";
                            target.completedAt = ZonedDateTime.of(hoDate, end, zone).toInstant();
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

    private static boolean hasEnded(LocalDate date, LocalTime end, LocalDate today, LocalTime nowTime) {
        return date.isBefore(today) || (date.equals(today) && !nowTime.isBefore(end));
    }

    private Set<LocalDate> collectActiveHolidayDates(UUID userId, LocalDate today) {
        List<LocalDate> rawDates = overrides.findHolidayDatesByUserIdUpTo(userId, today);
        if (rawDates == null || rawDates.isEmpty()) {
            return Set.of();
        }
        Set<LocalDate> activeDates = new LinkedHashSet<>();
        for (LocalDate d : rawDates) {
            if (d != null && !d.isAfter(today)) {
                activeDates.add(d);
            }
        }
        return activeDates;
    }

    private static Map<LocalDate, Map<UUID, HolidayEntryStatus>> indexHolidayStatuses(List<HolidayEntryStatus> statuses) {
        Map<LocalDate, Map<UUID, HolidayEntryStatus>> statusesByDate = new HashMap<>();
        for (HolidayEntryStatus s : statuses) {
            if (s.date != null && s.holidayEntry != null && s.holidayEntry.id != null) {
                statusesByDate
                        .computeIfAbsent(s.date, k -> new HashMap<>())
                        .put(s.holidayEntry.id, s);
            }
        }
        return statusesByDate;
    }
}
