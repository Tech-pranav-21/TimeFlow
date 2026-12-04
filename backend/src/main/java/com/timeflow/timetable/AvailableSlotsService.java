package com.timeflow.timetable;

import com.timeflow.controller.ApiSupport;
import com.timeflow.entity.*;
import com.timeflow.repository.*;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

/**
 * Builds the AvailableTimeSlots payload the frontend already expects.
 * Schedule-for-date rules match InsightsController: holiday override uses the
 * holiday template; otherwise the user's month entries for that calendar date.
 */
@Service
@Transactional(readOnly = true)
public class AvailableSlotsService extends ApiSupport {
    private final TimetableMonthRepository months;
    private final HolidayScheduleRepository holidays;
    private final HolidayOverrideRepository overrides;
    private final TaskRepository tasks;
    private final WorkingDayRepository workingDays;
    private final EntityManager em;

    public AvailableSlotsService(
            TimetableMonthRepository months,
            HolidayScheduleRepository holidays,
            HolidayOverrideRepository overrides,
            TaskRepository tasks,
            WorkingDayRepository workingDays,
            EntityManager em) {
        this.months = months;
        this.holidays = holidays;
        this.overrides = overrides;
        this.tasks = tasks;
        this.workingDays = workingDays;
        this.em = em;
    }

    public Map<String, Object> availableSlots(AppUser user, LocalDate date) {
        List<AvailableSlotsCalculator.OccupiedBlock> occupied = new ArrayList<>();
        Set<UUID> pinnedTaskIds = new HashSet<>();
        occupied.addAll(timetableBlocks(user, date, pinnedTaskIds));
        occupied.addAll(taskBlocks(user, date, pinnedTaskIds));

        LocalTime[] window = dayWindow(user, date);
        AvailableSlotsCalculator.Result result = AvailableSlotsCalculator.compute(window[0], window[1], occupied);

        List<Map<String, Object>> occupiedOut = result.occupied().stream().map(b -> m(
                "title", b.title(),
                "startTime", AvailableSlotsCalculator.format(AvailableSlotsCalculator.parse(b.startTime())),
                "endTime", AvailableSlotsCalculator.format(AvailableSlotsCalculator.parse(b.endTime())),
                "type", b.type(),
                "categoryId", b.categoryId()
        )).toList();

        List<Map<String, Object>> freeOut = result.free().stream().map(s -> m(
                "startTime", s.startTime(),
                "endTime", s.endTime(),
                "durationMinutes", s.durationMinutes(),
                "label", s.label()
        )).toList();

        return m(
                "date", date.toString(),
                "occupiedSlots", occupiedOut,
                "freeSlots", freeOut,
                "totalOccupiedMinutes", result.totalOccupiedMinutes(),
                "totalFreeMinutes", result.totalFreeMinutes()
        );
    }

    /**
     * Same holiday-vs-normal choice as InsightsController.getScheduleForDate.
     * Working-day settings do not invent extra occupied time; they only
     * keep the typical-day window as the search range on working days.
     * Non-working days still use actual timetable/holiday entries if present.
     */
    private List<AvailableSlotsCalculator.OccupiedBlock> timetableBlocks(AppUser user, LocalDate date, Set<UUID> pinnedTaskIds) {
        Optional<HolidayOverride> ho = overrides.findByUserIdAndDate(user.id, date);
        if (ho.isPresent() && ho.get().useHolidaySchedule) {
            HolidaySchedule hs = holidays.findByUserId(user.id).orElse(null);
            if (hs != null && !hs.entries.isEmpty()) {
                return hs.entries.stream().map(e -> new AvailableSlotsCalculator.OccupiedBlock(
                        e.title,
                        e.startTime,
                        e.endTime,
                        "timetable",
                        e.category == null ? null : id(e.category.id)
                )).toList();
            }
        }
        return months.findByUserIdAndMonthAndType(user.id, date.toString().substring(0, 7), "normal")
                .map(m -> m.entries.stream()
                        .filter(e -> e.date.equals(date))
                        .peek(e -> {
                            if (e.taskId != null) {
                                pinnedTaskIds.add(e.taskId);
                            }
                        })
                        .map(e -> new AvailableSlotsCalculator.OccupiedBlock(
                                e.title,
                                e.startTime,
                                e.endTime,
                                "timetable",
                                e.category == null ? null : id(e.category.id)
                        ))
                        .toList())
                .orElse(List.of());
    }

    private List<AvailableSlotsCalculator.OccupiedBlock> taskBlocks(AppUser user, LocalDate date, Set<UUID> pinnedTaskIds) {
        List<AvailableSlotsCalculator.OccupiedBlock> blocks = new ArrayList<>();
        for (Task t : tasks.findByUserIdAndDateBetween(user.id, date, date)) {
            if (t.id != null && pinnedTaskIds.contains(t.id)) {
                continue;
            }
            LocalTime start = AvailableSlotsCalculator.parse(t.time);
            if (start == null) {
                continue;
            }
            int duration = t.estimatedTimeMinutes > 0 ? t.estimatedTimeMinutes : 30;
            LocalTime end = AvailableSlotsCalculator.plusMinutesClamped(start, duration);
            if (!start.isBefore(end)) {
                continue;
            }
            blocks.add(new AvailableSlotsCalculator.OccupiedBlock(
                    t.title,
                    AvailableSlotsCalculator.format(start),
                    AvailableSlotsCalculator.format(end),
                    "task",
                    t.category == null ? null : id(t.category.id)
            ));
        }
        return blocks;
    }

    private LocalTime[] dayWindow(AppUser user, LocalDate date) {
        Profile profile = em.find(Profile.class, user.id);
        LocalTime start = AvailableSlotsCalculator.parse(profile == null ? null : profile.dayStart);
        LocalTime end = AvailableSlotsCalculator.parse(profile == null ? null : profile.dayEnd);
        if (start == null) start = LocalTime.of(8, 0);
        if (end == null) end = LocalTime.of(22, 0);

        UserSettings settings = em.find(UserSettings.class, user.id);
        if (settings != null && settings.workingDaysConfigured) {
            int dow = date.getDayOfWeek().getValue() % 7;
            boolean working = workingDays.findByUserId(user.id).stream().anyMatch(w -> w.dayOfWeek == dow);
            if (!working) {
                // Still report gaps in the typical day window; weekend/holiday
                // timetable entries remain occupied. No synthetic work block.
                return new LocalTime[]{start, end};
            }
        }
        return new LocalTime[]{start, end};
    }
}
