package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import com.timeflow.security.OwnedReferences;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

@RestController
@Transactional
public class TimeTrackingController extends ApiSupport {
    final TimeRecordRepository records;
    final ActiveTimerRepository timers;
    final CategoryRepository categories;
    final TaskRepository tasks;
    final TimetableEntryRepository entries;
    final ZoneId zone;

    public TimeTrackingController(TimeRecordRepository r, ActiveTimerRepository t, CategoryRepository c,
            TaskRepository tasks, TimetableEntryRepository entries, @Value("${app.timezone}") String timezone) {
        records = r;
        timers = t;
        categories = c;
        this.tasks = tasks;
        this.entries = entries;
        zone = ZoneId.of(timezone);
    }

    @GetMapping("/api/time-records")
    List<?> list(@AuthenticationPrincipal AppUser u) {
        return records.findByUserIdOrderByDateDescStartTimeDesc(me(u).id).stream().map(this::record).toList();
    }

    @PostMapping("/api/time-records")
    ResponseEntity<?> add(@AuthenticationPrincipal AppUser u, @RequestBody Map<String, Object> r) {
        TimeRecord x = from(r, me(u));
        return ResponseEntity.status(201).body(record(records.save(x)));
    }

    @DeleteMapping("/api/time-records/{id}")
    Map<String, Object> delete(@AuthenticationPrincipal AppUser u, @PathVariable UUID id) {
        records.delete(records.findByIdAndUserId(id, me(u).id).orElseThrow());
        return m("success", true);
    }

    @GetMapping("/api/timer/active")
    Map<String, Object> active(@AuthenticationPrincipal AppUser u) {
        return m("active", timers.findByUserId(me(u).id).map(this::timer).orElse(null));
    }

    @PostMapping("/api/timer/start")
    Map<String, Object> start(@AuthenticationPrincipal AppUser u, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        if (timers.findByUserId(user.id).isPresent()) throw new IllegalArgumentException("A timer is already active");
        ActiveTimer t = new ActiveTimer();
        t.user = user;
        t.title = req(r, "title");
        bindOwnedRefs(t, r, user);
        t.category = category(uuid(r.get("categoryId")), user, categories);
        t.plannedMinutes = number(r.get("plannedMinutes"), 0);
        return timer(timers.save(t));
    }

    @PostMapping("/api/timer/pause")
    Map<String, Object> pause(@AuthenticationPrincipal AppUser u) {
        ActiveTimer t = timers.findByUserId(me(u).id)
                .orElseThrow(() -> new NoSuchElementException("No active timer found to pause"));
        if (!t.isPaused) {
            t.isPaused = true;
            t.pausedAt = Instant.now();
            t = timers.save(t);
        }
        return timer(t);
    }

    @PostMapping("/api/timer/resume")
    Map<String, Object> resume(@AuthenticationPrincipal AppUser u) {
        ActiveTimer t = timers.findByUserId(me(u).id)
                .orElseThrow(() -> new NoSuchElementException("No active timer found to resume"));
        if (t.isPaused) {
            Instant now = Instant.now();
            if (t.pausedAt != null) {
                t.accumulatedPausedSeconds += Math.max(0L, Duration.between(t.pausedAt, now).getSeconds());
            }
            t.isPaused = false;
            t.pausedAt = null;
            t = timers.save(t);
        }
        return timer(t);
    }

    @PostMapping("/api/timer/stop")
    Map<String, Object> stop(@AuthenticationPrincipal AppUser u, @RequestBody(required = false) Map<String, Object> r) {
        ActiveTimer t = timers.findByUserId(me(u).id).orElseThrow(() -> new NoSuchElementException("No active timer found to stop"));
        Instant end = Instant.now();
        long currentPauseSeconds = (t.isPaused && t.pausedAt != null)
                ? Math.max(0L, Duration.between(t.pausedAt, end).getSeconds())
                : 0L;
        long totalPausedSeconds = Math.max(0L, t.accumulatedPausedSeconds + currentPauseSeconds);
        long activeSeconds = Math.max(0L, Duration.between(t.startTime, end).getSeconds() - totalPausedSeconds);

        TimeRecord x = new TimeRecord();
        x.user = t.user;
        x.title = t.title;
        x.taskId = t.taskId;
        x.timetableEntryId = t.timetableEntryId;
        x.category = t.category;
        x.plannedMinutes = t.plannedMinutes;
        x.actualMinutes = (int) (activeSeconds / 60L);
        x.startTime = t.startTime;
        x.endTime = end;
        // The record belongs to the day the timer STARTED on (in the app's configured
        // timezone), not the day it happens to be stopped. Using the stop day made a
        // timer that ran across midnight carry a date that contradicted its own
        // startTime - the same invariant manual records enforce in from().
        x.date = t.startTime.atZone(zone).toLocalDate();
        x.notes = r == null ? null : str(r, "notes");
        timers.delete(t);
        return record(records.save(x));
    }

    TimeRecord from(Map<String, Object> r, AppUser u) {
        TimeRecord x = new TimeRecord();
        x.user = u;
        x.title = req(r, "title");
        bindOwnedRefs(x, r, u);
        x.category = category(uuid(r.get("categoryId")), u, categories);
        x.plannedMinutes = number(r.get("plannedMinutes"), 0);
        x.actualMinutes = number(r.get("actualMinutes"), -1);
        if (x.actualMinutes < 0) throw new IllegalArgumentException("actualMinutes is required");

        x.date = LocalDate.parse(Objects.toString(r.getOrDefault("date", LocalDate.now(zone).toString())));

        // The manual-entry UI only collects a date and a duration - there is no
        // time-of-day input - so when the caller doesn't supply an explicit
        // startTime, it must be anchored to the selected date (start of that
        // day in the app's configured timezone), never to the moment the
        // request happens to be received. Previously this defaulted to
        // Instant.now(), so logging time for a past date silently stored
        // today's timestamp instead of the selected date's. If a caller does
        // supply an explicit startTime, it must actually fall on that date -
        // otherwise the stored date and timestamp could contradict each other.
        if (r.containsKey("startTime")) {
            x.startTime = Instant.parse(Objects.toString(r.get("startTime")));
            if (!x.startTime.atZone(zone).toLocalDate().equals(x.date)) {
                throw new IllegalArgumentException("startTime must fall on the selected date");
            }
        } else {
            x.startTime = x.date.atStartOfDay(zone).toInstant();
        }

        // endTime likewise defaults to startTime + actualMinutes, so the
        // stored duration always matches endTime minus startTime instead of
        // being a second, independently-generated "now" timestamp.
        if (r.containsKey("endTime")) {
            x.endTime = Instant.parse(Objects.toString(r.get("endTime")));
            if (x.endTime.isBefore(x.startTime)) {
                throw new IllegalArgumentException("endTime must not be before startTime");
            }
        } else {
            x.endTime = x.startTime.plus(Duration.ofMinutes(x.actualMinutes));
        }

        x.notes = str(r, "notes");
        return x;
    }

    private void bindOwnedRefs(TimeRecord x, Map<String, Object> r, AppUser u) {
        x.taskId = ownedTask(r, u);
        x.timetableEntryId = ownedEntry(r, u);
    }

    private void bindOwnedRefs(ActiveTimer t, Map<String, Object> r, AppUser u) {
        t.taskId = ownedTask(r, u);
        t.timetableEntryId = ownedEntry(r, u);
    }

    private UUID ownedTask(Map<String, Object> r, AppUser u) {
        return OwnedReferences.requireOwned(uuid(r.get("taskId")), id -> tasks.findByIdAndUserId(id, u.id));
    }

    private UUID ownedEntry(Map<String, Object> r, AppUser u) {
        return OwnedReferences.requireOwned(uuid(r.get("timetableEntryId")), id -> entries.findByIdAndTimetableMonthUserId(id, u.id));
    }

    Map<String, Object> record(TimeRecord x) {
        return m("id", id(x.id), "userId", id(x.user.id), "title", x.title, "taskId", id(x.taskId),
                "timetableEntryId", id(x.timetableEntryId), "categoryId", x.category == null ? null : id(x.category.id),
                "plannedMinutes", x.plannedMinutes, "actualMinutes", x.actualMinutes,
                "startTime", iso(x.startTime), "endTime", iso(x.endTime), "date", x.date.toString(),
                "notes", x.notes, "createdAt", iso(x.createdAt));
    }

    Map<String, Object> timer(ActiveTimer x) {
        return m("id", id(x.id), "title", x.title, "taskId", id(x.taskId), "timetableEntryId", id(x.timetableEntryId),
                "categoryId", x.category == null ? null : id(x.category.id), "plannedMinutes", x.plannedMinutes,
                "startTime", iso(x.startTime), "isPaused", x.isPaused, "pausedAt", iso(x.pausedAt),
                "accumulatedPausedSeconds", x.accumulatedPausedSeconds);
    }

    static String req(Map<String, Object> r, String k) {
        String s = str(r, k);
        if (s == null || s.isBlank()) throw new IllegalArgumentException(k + " is required");
        return s;
    }

    static String str(Map<String, Object> r, String k) {
        return r.get(k) == null ? null : r.get(k).toString();
    }
}
