package com.timeflow.controller;
import com.timeflow.entity.*; import com.timeflow.repository.*; import jakarta.transaction.Transactional; import org.springframework.beans.factory.annotation.Autowired; import org.springframework.security.core.annotation.AuthenticationPrincipal; import org.springframework.web.bind.annotation.*; import java.time.Instant; import java.util.*;

@RestController @RequestMapping("/api/data") @Transactional
public class DataController extends ApiSupport {
    final UserRepository users;
    final TaskRepository tasks;
    final TimeRecordRepository records;
    final RoadmapRepository roadmaps;
    final LearningAreaRepository learning;
    final CategoryRepository categories;
    final TimetableMonthRepository timetableMonths;
    final HolidayScheduleRepository holidaySchedules;
    final HolidayEntryStatusRepository holidayEntryStatuses;
    final HolidayOverrideRepository holidayOverrides;
    final MonthlyRoadmapSelectionRepository monthlyRoadmapSelections;
    final ActiveTimerRepository activeTimers;
    final ProfileController profileController;

    @Autowired
    public DataController(UserRepository u, TaskRepository t, TimeRecordRepository r, RoadmapRepository rm,
            LearningAreaRepository l, CategoryRepository c, TimetableMonthRepository tm,
            HolidayScheduleRepository hs, HolidayEntryStatusRepository hes, HolidayOverrideRepository ho,
            MonthlyRoadmapSelectionRepository mrs, ActiveTimerRepository at, ProfileController pc) {
        users = u; tasks = t; records = r; roadmaps = rm; learning = l; categories = c;
        timetableMonths = tm; holidaySchedules = hs; holidayEntryStatuses = hes; holidayOverrides = ho;
        monthlyRoadmapSelections = mrs; activeTimers = at; profileController = pc;
    }

    public DataController(UserRepository u, TaskRepository t, TimeRecordRepository r, RoadmapRepository rm,
            LearningAreaRepository l, CategoryRepository c, TimetableMonthRepository tm,
            HolidayScheduleRepository hs, HolidayOverrideRepository ho,
            MonthlyRoadmapSelectionRepository mrs, ActiveTimerRepository at, ProfileController pc) {
        this(u, t, r, rm, l, c, tm, hs, null, ho, mrs, at, pc);
    }

    // Full, user-scoped export of every persisted TimeFlow entity. Never includes
    // password hashes, JWT secrets, or any other user's data - only what this
    // authenticated user owns. Profile/Settings are delegated to ProfileController
    // so the export always matches exactly what those live endpoints return.
    @GetMapping("/export")
    Map<String, Object> export(@AuthenticationPrincipal AppUser u) {
        AppUser user = me(u);

        List<Map<String, Object>> categoriesOut = categories.findByUserIdOrderByName(user.id).stream()
                .map(c -> m("id", id(c.id), "name", c.name, "color", c.color, "icon", c.icon,
                        "createdAt", iso(c.createdAt)))
                .toList();

        List<Map<String, Object>> tasksOut = tasks.findByUserIdOrderByDateAscTimeAsc(user.id).stream()
                .map(t -> m("id", id(t.id), "title", t.title, "description", t.description,
                        "date", t.date.toString(), "time", t.time, "priority", t.priority,
                        "categoryId", t.category == null ? null : id(t.category.id),
                        "estimatedTimeMinutes", t.estimatedTimeMinutes, "deadline", t.deadline,
                        "status", t.status, "completedAt", iso(t.completedAt),
                        "roadmapTopicId", id(t.roadmapTopicId), "learningAreaId", id(t.learningAreaId),
                        "createdAt", iso(t.createdAt)))
                .toList();

        List<Map<String, Object>> timeRecordsOut = records.findByUserIdOrderByDateDescStartTimeDesc(user.id).stream()
                .map(r -> m("id", id(r.id), "title", r.title, "taskId", id(r.taskId),
                        "timetableEntryId", id(r.timetableEntryId),
                        "learningAreaId", id(r.learningAreaId),
                        "roadmapTopicId", id(r.roadmapTopicId),
                        "categoryId", r.category == null ? null : id(r.category.id),
                        "plannedMinutes", r.plannedMinutes, "actualMinutes", r.actualMinutes,
                        "startTime", iso(r.startTime), "endTime", iso(r.endTime),
                        "date", r.date.toString(), "notes", r.notes, "createdAt", iso(r.createdAt)))
                .toList();

        List<Map<String, Object>> timetableMonthsOut = timetableMonths.findByUserId(user.id).stream()
                .map(tmn -> m("id", id(tmn.id), "month", tmn.month, "type", tmn.type,
                        "initialSetupCompleted", tmn.initialSetupCompleted, "updatedAt", iso(tmn.updatedAt),
                        "weekdayPatterns", tmn.patterns.stream()
                                .map(p -> m("dayOfWeek", p.dayOfWeek,
                                        "items", p.items.stream()
                                                .map(it -> m("id", id(it.id), "title", it.title,
                                                        "startTime", it.startTime, "endTime", it.endTime,
                                                        "categoryId", it.category == null ? null : id(it.category.id),
                                                        "description", it.description,
                                                        "scheduleType", it.scheduleType,
                                                        "commitmentGroupId", id(it.commitmentGroupId)))
                                                .toList()))
                                .toList(),
                        "entries", tmn.entries.stream()
                                .map(e -> m("id", id(e.id), "date", e.date.toString(), "dayOfWeek", e.dayOfWeek,
                                        "title", e.title, "startTime", e.startTime, "endTime", e.endTime,
                                        "categoryId", e.category == null ? null : id(e.category.id),
                                        "description", e.description, "isOverride", e.isOverride,
                                        "scheduleType", e.scheduleType, "status", e.status,
                                        "patternItemId", id(e.patternItemId),
                                        "commitmentGroupId", id(e.commitmentGroupId),
                                        "taskId", id(e.taskId), "learningAreaId", id(e.learningAreaId),
                                        "roadmapTopicId", id(e.roadmapTopicId)))
                                .toList()))
                .toList();

        Map<String, Object> holidayScheduleOut = holidaySchedules.findByUserId(user.id)
                .map(h -> m("id", id(h.id), "title", h.title, "updatedAt", iso(h.updatedAt),
                        "entries", h.entries.stream()
                                .map(e -> m("id", id(e.id), "title", e.title,
                                        "startTime", e.startTime, "endTime", e.endTime,
                                        "categoryId", e.category == null ? null : id(e.category.id),
                                        "description", e.description,
                                        "scheduleType", e.scheduleType,
                                        "commitmentGroupId", id(e.commitmentGroupId)))
                                .toList()))
                .orElse(null);

        List<Map<String, Object>> holidayEntryStatusesOut = holidayEntryStatuses == null ? List.of()
                : holidayEntryStatuses.findByUserId(user.id).stream()
                        .map(s -> m("id", id(s.id),
                                "holidayEntryId", id(s.holidayEntry.id),
                                "holidayDate", s.date.toString(),
                                "status", s.status,
                                "updatedAt", iso(s.updatedAt)))
                        .toList();

        List<Map<String, Object>> holidayOverridesOut = holidayOverrides.findByUserId(user.id).stream()
                .map(o -> m("id", id(o.id), "date", o.date.toString(),
                        "useHolidaySchedule", o.useHolidaySchedule, "promptAnswered", o.promptAnswered))
                .toList();

        List<Map<String, Object>> roadmapsOut = roadmaps.findByUserIdOrderByCreatedAtDesc(user.id).stream()
                .map(r -> m("id", id(r.id), "title", r.title, "description", r.description,
                        "learningAreaId", id(r.learningAreaId), "month", r.month, "createdAt", iso(r.createdAt),
                        "topics", r.topics.stream()
                                .map(t -> m("id", id(t.id), "title", t.title, "month", t.month,
                                        "status", t.status, "completedAt", iso(t.completedAt),
                                        "originalMonth", t.originalMonth, "orderIndex", t.orderIndex,
                                        "notes", t.notes, "estimatedHours", t.estimatedHours,
                                        "actualHoursSpent", t.actualHoursSpent,
                                        "progressPercentage", t.progressPercentage,
                                        "transferredFromMonth", t.transferredFromMonth,
                                        "categoryId", t.category == null ? null : id(t.category.id),
                                        "prerequisiteTopicId", id(t.prerequisiteTopicId)))
                                .toList()))
                .toList();

        List<Map<String, Object>> monthlyRoadmapSelectionsOut = monthlyRoadmapSelections.findByUserId(user.id).stream()
                .map(s -> m("month", s.month, "roadmapId", id(s.roadmap.id)))
                .toList();

        List<Map<String, Object>> learningAreasOut = learning.findByUserIdOrderByCreatedAtDesc(user.id).stream()
                .map(a -> m("id", id(a.id), "title", a.title, "description", a.description,
                        "categoryId", a.category == null ? null : id(a.category.id),
                        "goal", a.goal, "status", a.status, "type", a.type,
                        "targetCompletionDate", a.targetCompletionDate == null ? null : a.targetCompletionDate.toString(),
                        "progressPercentage", a.progressPercentage, "totalHoursSpent", a.totalHoursSpent,
                        "createdAt", iso(a.createdAt)))
                .toList();

        return m(
                "exportVersion", 2,
                "exportedAt", iso(Instant.now()),
                "user", AuthController.user(user),
                "profile", profileController.getProfile(user),
                "settings", profileController.getSettings(user),
                "categories", categoriesOut,
                "tasks", tasksOut,
                "timeRecords", timeRecordsOut,
                "timetableMonths", timetableMonthsOut,
                "holidaySchedule", holidayScheduleOut,
                "holidayEntryStatuses", holidayEntryStatusesOut,
                "holidayOverrides", holidayOverridesOut,
                "roadmaps", roadmapsOut,
                "monthlyRoadmapSelections", monthlyRoadmapSelectionsOut,
                "learningAreas", learningAreasOut
        );
    }

    @PostMapping("/reset")
    Map<String, Object> reset(@AuthenticationPrincipal AppUser u) {
        AppUser user = me(u);
        // An active timer is in-progress time-tracking state: it will turn into a
        // TimeRecord (which this reset deletes) once stopped, and it may hold a
        // taskId that reset is about to delete. Clearing it here - scoped to this
        // authenticated user only, same as every other deletion below - prevents a
        // timer from surviving the reset and later producing a TimeRecord that
        // points at data which no longer exists. This never touches the
        // TimetableEntry/Task rows themselves (those are deleted, if at all, by the
        // statements below), only the ActiveTimer row that references them, so
        // preserved data such as the timetable is left completely intact.
        activeTimers.findByUserId(user.id).ifPresent(activeTimers::delete);
        records.deleteAll(records.findByUserIdOrderByDateDescStartTimeDesc(user.id));
        tasks.deleteAll(tasks.findByUserIdOrderByDateAscTimeAsc(user.id));
        roadmaps.deleteAll(roadmaps.findByUserIdOrderByCreatedAtDesc(user.id));
        learning.deleteAll(learning.findByUserIdOrderByCreatedAtDesc(user.id));
        return m("success", true, "message", "All user productivity data has been cleared.");
    }

    @DeleteMapping("/account")
    Map<String, Object> account(@AuthenticationPrincipal AppUser u) {
        users.delete(me(u));
        return m("success", true, "message", "Account permanently deleted.");
    }
}
