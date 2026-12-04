package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.*;

@RestController
@RequestMapping("/api/learning")
@Transactional
public class LearningController extends ApiSupport {
    final LearningAreaRepository areas;
    final CategoryRepository categories;
    final TimeRecordRepository records;
    final TaskRepository tasks;
    final RoadmapRepository roadmaps;

    static final List<String> VALID_STATUSES = List.of("active", "completed", "paused");
    static final List<String> VALID_TYPES = List.of("course", "certification", "project", "skill", "book");

    @Autowired
    public LearningController(
            LearningAreaRepository a,
            CategoryRepository c,
            TimeRecordRepository records,
            TaskRepository tasks,
            RoadmapRepository roadmaps) {
        this.areas = a;
        this.categories = c;
        this.records = records;
        this.tasks = tasks;
        this.roadmaps = roadmaps;
    }

    public LearningController(LearningAreaRepository a, CategoryRepository c) {
        this(a, c, null, null, null);
    }

    @GetMapping
    List<?> list(@AuthenticationPrincipal AppUser u) {
        AppUser user = me(u);
        List<LearningArea> list = areas.findByUserIdOrderByCreatedAtDesc(user.id);
        Map<UUID, Integer> trackedByArea = computeTrackedMinutesByArea(user.id);
        return list.stream().map(a -> out(a, trackedByArea.getOrDefault(a.id, 0))).toList();
    }

    @PostMapping
    ResponseEntity<?> create(@AuthenticationPrincipal AppUser u, @RequestBody Map<String, Object> r) {
        LearningArea a = new LearningArea();
        a.user = me(u);
        apply(a, r, u, true);
        LearningArea saved = areas.save(a);
        return ResponseEntity.status(201).body(out(saved, 0));
    }

    @PutMapping("/{id}")
    Map<String, Object> update(@AuthenticationPrincipal AppUser u, @PathVariable UUID id, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        LearningArea a = areas.findByIdAndUserId(id, user.id).orElseThrow();
        apply(a, r, user, false);
        LearningArea saved = areas.save(a);
        int tracked = computeTrackedMinutesByArea(user.id).getOrDefault(saved.id, 0);
        return out(saved, tracked);
    }

    @DeleteMapping("/{id}")
    Map<String, Object> delete(@AuthenticationPrincipal AppUser u, @PathVariable UUID id) {
        areas.delete(areas.findByIdAndUserId(id, me(u).id).orElseThrow());
        return m("success", true);
    }

    private Map<UUID, Integer> computeTrackedMinutesByArea(UUID userId) {
        Map<UUID, Integer> totals = new HashMap<>();
        if (records == null) {
            return totals;
        }
        List<TimeRecord> allRecs = records.findByUserIdOrderByDateDescStartTimeDesc(userId);
        if (allRecs.isEmpty()) {
            return totals;
        }

        Map<UUID, UUID> topicToLearningArea = new HashMap<>();
        if (roadmaps != null) {
            for (Roadmap rm : roadmaps.findByUserIdOrderByCreatedAtDesc(userId)) {
                if (rm.learningAreaId != null && rm.topics != null) {
                    for (RoadmapTopic t : rm.topics) {
                        topicToLearningArea.put(t.id, rm.learningAreaId);
                    }
                }
            }
        }

        Map<UUID, Task> taskMap = new HashMap<>();
        if (tasks != null && allRecs.stream().anyMatch(r -> r.taskId != null)) {
            for (Task t : tasks.findByUserIdOrderByDateAscTimeAsc(userId)) {
                taskMap.put(t.id, t);
            }
        }

        for (TimeRecord r : allRecs) {
            Set<UUID> matchedAreas = new HashSet<>();
            if (r.learningAreaId != null) {
                matchedAreas.add(r.learningAreaId);
            }
            if (r.roadmapTopicId != null) {
                UUID rmArea = topicToLearningArea.get(r.roadmapTopicId);
                if (rmArea != null) {
                    matchedAreas.add(rmArea);
                }
            }
            if (r.taskId != null) {
                Task linkedTask = taskMap.get(r.taskId);
                if (linkedTask != null) {
                    if (linkedTask.learningAreaId != null) {
                        matchedAreas.add(linkedTask.learningAreaId);
                    }
                    if (linkedTask.roadmapTopicId != null) {
                        UUID taskRmArea = topicToLearningArea.get(linkedTask.roadmapTopicId);
                        if (taskRmArea != null) {
                            matchedAreas.add(taskRmArea);
                        }
                    }
                }
            }
            for (UUID areaId : matchedAreas) {
                totals.merge(areaId, r.actualMinutes, Integer::sum);
            }
        }
        return totals;
    }

    void apply(LearningArea a, Map<String, Object> r, AppUser u, boolean required) {
        boolean setTitle = required || r.containsKey("title");
        String title = null;
        if (setTitle) {
            title = String.valueOf(r.get("title")).trim();
            if (title.isBlank()) throw new IllegalArgumentException("Title is required");
        }
        String status = null;
        if (r.containsKey("status")) {
            status = String.valueOf(r.get("status"));
            if (!VALID_STATUSES.contains(status)) throw new IllegalArgumentException("Invalid status");
        }
        String type = null;
        if (r.containsKey("type")) {
            type = String.valueOf(r.get("type"));
            if (!VALID_TYPES.contains(type)) throw new IllegalArgumentException("Invalid type");
        }
        LocalDate targetCompletionDate = null;
        if (r.containsKey("targetCompletionDate")) {
            targetCompletionDate = r.get("targetCompletionDate") == null ? null : LocalDate.parse(r.get("targetCompletionDate").toString());
        }
        Integer progressPercentage = null;
        if (r.containsKey("progressPercentage")) {
            int p = number(r.get("progressPercentage"), 0);
            if (p < 0 || p > 100) throw new IllegalArgumentException("progressPercentage must be between 0 and 100");
            progressPercentage = p;
        }
        Double totalHoursSpent = null;
        boolean hasHours = r.containsKey("totalHoursSpent");
        if (hasHours) {
            totalHoursSpent = r.get("totalHoursSpent") == null ? null : Double.valueOf(r.get("totalHoursSpent").toString());
            if (totalHoursSpent != null && totalHoursSpent < 0) throw new IllegalArgumentException("totalHoursSpent must not be negative");
        }
        Category newCategory = null;
        boolean hasCategory = r.containsKey("categoryId");
        if (hasCategory) newCategory = category(uuid(r.get("categoryId")), u, categories);

        if (setTitle) a.title = title;
        if (r.containsKey("description")) a.description = r.get("description") == null ? null : String.valueOf(r.get("description"));
        if (r.containsKey("goal")) a.goal = r.get("goal") == null ? null : String.valueOf(r.get("goal"));
        if (r.containsKey("status")) a.status = status;
        if (r.containsKey("type")) a.type = type;
        if (r.containsKey("targetCompletionDate")) a.targetCompletionDate = targetCompletionDate;
        if (progressPercentage != null) a.progressPercentage = progressPercentage;
        if (hasHours) a.totalHoursSpent = totalHoursSpent;
        if (hasCategory) a.category = newCategory;
    }

    Map<String, Object> out(LearningArea a, int trackedMinutes) {
        return m(
                "id", id(a.id),
                "userId", id(a.user.id),
                "title", a.title,
                "description", a.description,
                "categoryId", a.category == null ? null : id(a.category.id),
                "goal", a.goal,
                "status", a.status,
                "type", a.type,
                "targetCompletionDate", a.targetCompletionDate == null ? null : a.targetCompletionDate.toString(),
                "progressPercentage", a.progressPercentage,
                "totalHoursSpent", a.totalHoursSpent,
                "trackedMinutes", trackedMinutes,
                "createdAt", iso(a.createdAt)
        );
    }
}
