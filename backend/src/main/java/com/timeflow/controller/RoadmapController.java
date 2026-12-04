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
@RequestMapping("/api/roadmaps")
@Transactional
public class RoadmapController extends ApiSupport {
    final RoadmapRepository roadmaps;
    final RoadmapTopicRepository topics;
    final MonthlyRoadmapSelectionRepository selections;
    final CategoryRepository categories;
    final LearningAreaRepository areas;

    public RoadmapController(RoadmapRepository r, RoadmapTopicRepository t, MonthlyRoadmapSelectionRepository s,
            CategoryRepository c, LearningAreaRepository areas) {
        roadmaps = r;
        topics = t;
        selections = s;
        categories = c;
        this.areas = areas;
    }

    @GetMapping
    List<?> list(@AuthenticationPrincipal AppUser u) {
        return roadmaps.findByUserIdOrderByCreatedAtDesc(me(u).id).stream().map(this::roadmap).toList();
    }

    @PostMapping
    ResponseEntity<?> create(@AuthenticationPrincipal AppUser u, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        Roadmap x = new Roadmap();
        x.user = user;
        x.title = req(r, "title");
        x.description = str(r, "description");
        x.learningAreaId = ownedArea(r.get("learningAreaId"), user);
        x.month = str(r, "month");
        return ResponseEntity.status(201).body(roadmap(roadmaps.save(x)));
    }

    @PutMapping("/{id}")
    Map<String, Object> update(@AuthenticationPrincipal AppUser u, @PathVariable UUID id, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        Roadmap x = roadmaps.findByIdAndUserId(id, user.id).orElseThrow();
        if (r.containsKey("title")) x.title = req(r, "title");
        if (r.containsKey("description")) x.description = str(r, "description");
        if (r.containsKey("month")) x.month = str(r, "month");
        if (r.containsKey("learningAreaId")) x.learningAreaId = ownedArea(r.get("learningAreaId"), user);
        return roadmap(roadmaps.save(x));
    }

    @DeleteMapping("/{id}")
    Map<String, Object> delete(@AuthenticationPrincipal AppUser u, @PathVariable UUID id) {
        roadmaps.delete(roadmaps.findByIdAndUserId(id, me(u).id).orElseThrow());
        return m("success", true);
    }

    @PostMapping("/{id}/topics")
    ResponseEntity<?> addTopic(@AuthenticationPrincipal AppUser u, @PathVariable UUID id, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        Roadmap x = roadmaps.findByIdAndUserId(id, user.id).orElseThrow();
        RoadmapTopic t = new RoadmapTopic();
        t.roadmap = x;
        t.title = req(r, "title");
        t.month = req(r, "month");
        t.originalMonth = t.month;
        t.orderIndex = x.topics.stream().mapToInt(tp -> tp.orderIndex).max().orElse(-1) + 1;
        if (r.containsKey("notes")) t.notes = str(r, "notes");
        if (r.containsKey("estimatedHours") && r.get("estimatedHours") != null) t.estimatedHours = Double.valueOf(r.get("estimatedHours").toString());
        if (r.containsKey("progressPercentage")) t.progressPercentage = number(r.get("progressPercentage"), 0);
        if (r.containsKey("orderIndex") && r.get("orderIndex") != null) t.orderIndex = number(r.get("orderIndex"), t.orderIndex);
        if (r.containsKey("categoryId")) t.category = category(uuid(r.get("categoryId")), user, categories);
        if (r.containsKey("prerequisiteTopicId")) {
            t.prerequisiteTopicId = validatePrerequisite(x, null, uuid(r.get("prerequisiteTopicId")));
        }
        return ResponseEntity.status(201).body(topic(topics.save(t)));
    }

    @PutMapping("/topics/{id}")
    Map<String, Object> updateTopic(@AuthenticationPrincipal AppUser u, @PathVariable UUID id, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        RoadmapTopic t = topics.findByIdAndRoadmapUserId(id, user.id).orElseThrow();
        if (r.containsKey("title")) t.title = req(r, "title");
        if (r.containsKey("month")) t.month = req(r, "month");
        if (r.containsKey("prerequisiteTopicId")) {
            t.prerequisiteTopicId = validatePrerequisite(t.roadmap, t.id, uuid(r.get("prerequisiteTopicId")));
        }
        if (r.containsKey("status")) {
            String nextStatus = str(r, "status");
            if ("completed".equals(nextStatus) && t.prerequisiteTopicId != null) {
                RoadmapTopic prereq = topics.findByIdAndRoadmapUserId(t.prerequisiteTopicId, user.id).orElse(null);
                if (prereq != null && !"completed".equals(prereq.status)) {
                    throw new IllegalArgumentException("Complete prerequisite topic \"" + prereq.title + "\" first");
                }
            }
            t.status = nextStatus;
            t.completedAt = "completed".equals(t.status) ? Instant.now() : null;
        }
        if (r.containsKey("notes")) t.notes = str(r, "notes");
        if (r.containsKey("estimatedHours")) t.estimatedHours = r.get("estimatedHours") == null ? null : Double.valueOf(r.get("estimatedHours").toString());
        if (r.containsKey("actualHoursSpent")) t.actualHoursSpent = r.get("actualHoursSpent") == null ? null : Double.valueOf(r.get("actualHoursSpent").toString());
        if (r.containsKey("progressPercentage")) t.progressPercentage = number(r.get("progressPercentage"), 0);
        if (r.containsKey("orderIndex") && r.get("orderIndex") != null) t.orderIndex = number(r.get("orderIndex"), t.orderIndex);
        if (r.containsKey("categoryId")) t.category = category(uuid(r.get("categoryId")), user, categories);
        return topic(topics.save(t));
    }

    @DeleteMapping("/topics/{id}")
    Map<String, Object> deleteTopic(@AuthenticationPrincipal AppUser u, @PathVariable UUID id) {
        topics.delete(topics.findByIdAndRoadmapUserId(id, me(u).id).orElseThrow());
        return m("success", true);
    }

    @PutMapping("/{id}/topics/reorder")
    Map<String, Object> reorderTopics(@AuthenticationPrincipal AppUser u, @PathVariable UUID id, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        Roadmap x = roadmaps.findByIdAndUserId(id, user.id).orElseThrow();
        Object rawIds = r.get("topicIds");
        if (!(rawIds instanceof List<?> list)) {
            throw new IllegalArgumentException("topicIds list is required");
        }
        Map<UUID, RoadmapTopic> byId = new LinkedHashMap<>();
        for (RoadmapTopic t : x.topics) {
            byId.put(t.id, t);
        }
        List<RoadmapTopic> reordered = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (Object item : list) {
            UUID tid = uuid(item);
            if (tid == null || !byId.containsKey(tid)) {
                throw new NoSuchElementException("Not found");
            }
            if (seen.add(tid)) {
                reordered.add(byId.get(tid));
            }
        }
        for (RoadmapTopic t : x.topics) {
            if (!seen.contains(t.id)) {
                reordered.add(t);
            }
        }
        for (int i = 0; i < reordered.size(); i++) {
            reordered.get(i).orderIndex = i;
        }
        x.topics.sort(Comparator.comparingInt(t -> t.orderIndex));
        return roadmap(roadmaps.save(x));
    }

    @GetMapping("/monthly-selections")
    Map<String, String> getSelections(@AuthenticationPrincipal AppUser u) {
        Map<String, String> x = new LinkedHashMap<>();
        for (MonthlyRoadmapSelection s : selections.findByUserId(me(u).id)) x.put(s.month, id(s.roadmap.id));
        return x;
    }

    @PostMapping("/monthly-selections")
    Map<String, Object> setSelection(@AuthenticationPrincipal AppUser u, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        String month = req(r, "month");
        Roadmap roadmap = roadmaps.findByIdAndUserId(UUID.fromString(req(r, "roadmapId")), user.id).orElseThrow();
        MonthlyRoadmapSelection s = selections.findByUserIdAndMonth(user.id, month)
                .orElseGet(() -> new MonthlyRoadmapSelection(user, month, roadmap));
        s.roadmap = roadmap;
        selections.save(s);
        return m("success", true, "month", month, "roadmapId", id(roadmap.id));
    }

    @PostMapping("/rollover-month")
    Map<String, Object> rollover(@AuthenticationPrincipal AppUser u, @RequestBody Map<String, Object> r) {
        AppUser user = me(u);
        String from = req(r, "fromMonth"), to = Objects.toString(r.get("toMonth"), YearMonth.parse(from).plusMonths(1).toString());
        int moved = 0;
        for (RoadmapTopic t : topics.findByRoadmapUserIdAndMonthAndStatusNot(user.id, from, "completed")) {
            if (topics.findByRoadmapUserIdAndMonthAndStatusNot(user.id, to, "__none__").stream()
                    .noneMatch(x -> x.roadmap.id.equals(t.roadmap.id) && x.title.equalsIgnoreCase(t.title))) {
                t.transferredFromMonth = from;
                t.month = to;
                moved++;
            }
        }
        return m("success", true, "movedCount", moved, "fromMonth", from, "toMonth", to);
    }

    private UUID ownedArea(Object raw, AppUser u) {
        return OwnedReferences.requireOwned(uuid(raw), id -> areas.findByIdAndUserId(id, u.id));
    }

    private UUID validatePrerequisite(Roadmap roadmap, UUID topicId, UUID prereqId) {
        if (prereqId == null) {
            return null;
        }
        if (topicId != null && prereqId.equals(topicId)) {
            throw new IllegalArgumentException("A topic cannot depend on itself");
        }
        RoadmapTopic prereq = topics.findByIdAndRoadmapUserId(prereqId, roadmap.user.id)
                .orElseThrow(() -> new NoSuchElementException("Not found"));
        if (prereq.roadmap == null || !prereq.roadmap.id.equals(roadmap.id)) {
            throw new IllegalArgumentException("Prerequisite topic must belong to the same roadmap");
        }
        Set<UUID> visited = new HashSet<>();
        UUID cursor = prereq.prerequisiteTopicId;
        while (cursor != null) {
            if (cursor.equals(topicId) || !visited.add(cursor)) {
                throw new IllegalArgumentException("Circular prerequisite dependency detected");
            }
            RoadmapTopic next = topics.findByIdAndRoadmapUserId(cursor, roadmap.user.id).orElse(null);
            cursor = next == null ? null : next.prerequisiteTopicId;
        }
        return prereqId;
    }

    Map<String, Object> roadmap(Roadmap r) {
        return m("id", id(r.id), "userId", id(r.user.id), "title", r.title, "description", r.description,
                "learningAreaId", id(r.learningAreaId), "month", r.month,
                "topics", r.topics.stream().map(this::topic).toList(), "createdAt", iso(r.createdAt));
    }

    Map<String, Object> topic(RoadmapTopic t) {
        RoadmapTopic prereq = null;
        if (t.prerequisiteTopicId != null) {
            if (t.roadmap != null && t.roadmap.topics != null) {
                prereq = t.roadmap.topics.stream()
                        .filter(x -> t.prerequisiteTopicId.equals(x.id))
                        .findFirst()
                        .orElse(null);
            }
            if (prereq == null && t.roadmap != null && t.roadmap.user != null) {
                prereq = topics.findByIdAndRoadmapUserId(t.prerequisiteTopicId, t.roadmap.user.id).orElse(null);
            }
        }
        return m("id", id(t.id), "roadmapId", id(t.roadmap.id), "userId", id(t.roadmap.user.id), "title", t.title,
                "month", t.month, "status", t.status, "completedAt", iso(t.completedAt), "originalMonth", t.originalMonth,
                "orderIndex", t.orderIndex, "notes", t.notes, "estimatedHours", t.estimatedHours,
                "actualHoursSpent", t.actualHoursSpent, "progressPercentage", t.progressPercentage,
                "transferredFromMonth", t.transferredFromMonth, "categoryId", t.category == null ? null : id(t.category.id),
                "prerequisiteTopicId", id(t.prerequisiteTopicId),
                "prerequisiteTitle", prereq == null ? null : prereq.title,
                "prerequisiteStatus", prereq == null ? null : prereq.status);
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
