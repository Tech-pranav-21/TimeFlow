package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import com.timeflow.security.OwnedReferences;
import jakarta.transaction.Transactional;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/tasks")
@Transactional
public class TaskController extends ApiSupport {
    final TaskRepository tasks;
    final CategoryRepository categories;
    final RoadmapTopicRepository topics;
    final LearningAreaRepository areas;

    public TaskController(TaskRepository t, CategoryRepository c, RoadmapTopicRepository topics, LearningAreaRepository areas) {
        tasks = t;
        categories = c;
        this.topics = topics;
        this.areas = areas;
    }

    @GetMapping
    List<?> list(@AuthenticationPrincipal AppUser u) {
        return tasks.findByUserIdOrderByDateAscTimeAsc(me(u).id).stream().map(this::out).toList();
    }

    @PostMapping
    ResponseEntity<?> create(@AuthenticationPrincipal AppUser u, @RequestBody Map<String, Object> r) {
        Task t = new Task();
        apply(t, r, me(u), true);
        return ResponseEntity.status(201).body(out(tasks.save(t)));
    }

    @PutMapping("/{id}")
    Map<String, Object> update(@AuthenticationPrincipal AppUser u, @PathVariable UUID id, @RequestBody Map<String, Object> r) {
        Task t = tasks.findByIdAndUserId(id, me(u).id).orElseThrow();
        apply(t, r, me(u), false);
        return out(tasks.save(t));
    }

    @PatchMapping("/{id}/status")
    Map<String, Object> status(@AuthenticationPrincipal AppUser u, @PathVariable UUID id, @RequestBody Map<String, Object> r) {
        Task t = tasks.findByIdAndUserId(id, me(u).id).orElseThrow();
        String s = Objects.toString(r.get("status"), "");
        if (!List.of("pending", "in_progress", "completed").contains(s)) throw new IllegalArgumentException("Invalid status");
        t.status = s;
        t.completedAt = "completed".equals(s) ? Instant.now() : null;
        return out(tasks.save(t));
    }

    @DeleteMapping("/{id}")
    Map<String, Object> delete(@AuthenticationPrincipal AppUser u, @PathVariable UUID id) {
        tasks.delete(tasks.findByIdAndUserId(id, me(u).id).orElseThrow());
        return m("success", true);
    }

    void apply(Task t, Map<String, Object> r, AppUser u, boolean create) {
        if (create) {
            t.user = u;
            t.title = req(r, "title");
            t.date = LocalDate.parse(req(r, "date"));
        } else {
            if (r.containsKey("title")) t.title = req(r, "title");
            if (r.containsKey("date")) t.date = LocalDate.parse(req(r, "date"));
        }
        if (r.containsKey("description")) t.description = str(r, "description");
        if (r.containsKey("time")) t.time = str(r, "time");
        if (r.containsKey("priority")) t.priority = str(r, "priority");
        if (r.containsKey("categoryId")) t.category = category(uuid(r.get("categoryId")), u, categories);
        if (r.containsKey("estimatedTimeMinutes")) t.estimatedTimeMinutes = number(r.get("estimatedTimeMinutes"), 30);
        if (r.containsKey("deadline")) t.deadline = str(r, "deadline");
        if (r.containsKey("roadmapTopicId") || r.containsKey("learningAreaId")) {
            UUID rawTopicId = r.containsKey("roadmapTopicId") ? uuid(r.get("roadmapTopicId")) : t.roadmapTopicId;
            UUID rawAreaId = r.containsKey("learningAreaId") ? uuid(r.get("learningAreaId")) : t.learningAreaId;
            OwnedReferences.ResolvedRefs refs = OwnedReferences.resolveCrossModuleRefs(
                    u.id, null, null, rawAreaId, rawTopicId, tasks, null, areas, topics);
            t.roadmapTopicId = refs.roadmapTopicId();
            t.learningAreaId = refs.learningAreaId();
        }
        if (r.containsKey("status")) {
            t.status = str(r, "status");
            t.completedAt = "completed".equals(t.status) ? Instant.now() : null;
        }
    }

    Map<String, Object> out(Task t) {
        return m("id", id(t.id), "userId", id(t.user.id), "title", t.title, "description", t.description,
                "date", t.date.toString(), "time", t.time, "priority", t.priority,
                "categoryId", t.category == null ? null : id(t.category.id),
                "estimatedTimeMinutes", t.estimatedTimeMinutes, "deadline", t.deadline, "status", t.status,
                "completedAt", iso(t.completedAt), "roadmapTopicId", id(t.roadmapTopicId),
                "learningAreaId", id(t.learningAreaId), "createdAt", iso(t.createdAt));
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
