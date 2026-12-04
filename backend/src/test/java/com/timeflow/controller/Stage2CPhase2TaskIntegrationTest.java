package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class Stage2CPhase2TaskIntegrationTest {
    final UUID userAId = UUID.randomUUID();
    final UUID userBId = UUID.randomUUID();
    AppUser userA;
    AppUser userB;

    TaskRepository tasks;
    CategoryRepository categories;
    RoadmapTopicRepository topics;
    LearningAreaRepository areas;
    TaskController taskCtrl;

    LearningArea areaA;
    LearningArea areaB;
    Roadmap roadmapA;
    RoadmapTopic topicA;

    @BeforeEach
    void setup() {
        userA = new AppUser("a@example.com", "usera", "hash");
        userA.id = userAId;
        userB = new AppUser("b@example.com", "userb", "hash");
        userB.id = userBId;

        tasks = mock(TaskRepository.class);
        categories = mock(CategoryRepository.class);
        topics = mock(RoadmapTopicRepository.class);
        areas = mock(LearningAreaRepository.class);

        taskCtrl = new TaskController(tasks, categories, topics, areas);

        areaA = new LearningArea();
        areaA.id = UUID.randomUUID();
        areaA.user = userA;
        areaA.title = "DSA";

        areaB = new LearningArea();
        areaB.id = UUID.randomUUID();
        areaB.user = userA;
        areaB.title = "System Design";

        roadmapA = new Roadmap();
        roadmapA.id = UUID.randomUUID();
        roadmapA.user = userA;
        roadmapA.title = "Dec DSA";
        roadmapA.learningAreaId = areaA.id;

        topicA = new RoadmapTopic();
        topicA.id = UUID.randomUUID();
        topicA.roadmap = roadmapA;
        topicA.title = "Binary Trees";
        topicA.month = "2026-12";
        topicA.originalMonth = "2026-12";

        when(tasks.save(any())).thenAnswer(inv -> {
            Task t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
        when(areas.findByIdAndUserId(areaA.id, userAId)).thenReturn(Optional.of(areaA));
        when(areas.findByIdAndUserId(areaB.id, userAId)).thenReturn(Optional.of(areaB));
        when(topics.findByIdAndRoadmapUserId(topicA.id, userAId)).thenReturn(Optional.of(topicA));
    }

    @Test
    void createsTaskWithValidLearningAreaTopicAndBoth() {
        @SuppressWarnings("unchecked")
        Map<String, Object> withAreaOnly = (Map<String, Object>) taskCtrl.create(userA, Map.of(
                "title", "Read notes",
                "date", "2026-12-05",
                "learningAreaId", areaB.id.toString()
        )).getBody();
        assertNotNull(withAreaOnly);
        assertEquals(areaB.id.toString(), withAreaOnly.get("learningAreaId"));
        assertNull(withAreaOnly.get("roadmapTopicId"));

        @SuppressWarnings("unchecked")
        Map<String, Object> withTopicInherited = (Map<String, Object>) taskCtrl.create(userA, Map.of(
                "title", "Solve 5 tree problems",
                "date", "2026-12-05",
                "roadmapTopicId", topicA.id.toString()
        )).getBody();
        assertNotNull(withTopicInherited);
        assertEquals(topicA.id.toString(), withTopicInherited.get("roadmapTopicId"));
        assertEquals(areaA.id.toString(), withTopicInherited.get("learningAreaId"));

        @SuppressWarnings("unchecked")
        Map<String, Object> withBoth = (Map<String, Object>) taskCtrl.create(userA, Map.of(
                "title", "Tree traversal",
                "date", "2026-12-05",
                "roadmapTopicId", topicA.id.toString(),
                "learningAreaId", areaA.id.toString()
        )).getBody();
        assertNotNull(withBoth);
        assertEquals(topicA.id.toString(), withBoth.get("roadmapTopicId"));
        assertEquals(areaA.id.toString(), withBoth.get("learningAreaId"));
    }

    @Test
    void rejectsContradictoryAndForeignRelationships() {
        assertThrows(IllegalArgumentException.class, () -> taskCtrl.create(userA, Map.of(
                "title", "Conflict",
                "date", "2026-12-05",
                "roadmapTopicId", topicA.id.toString(),
                "learningAreaId", areaB.id.toString()
        )));

        assertThrows(NoSuchElementException.class, () -> taskCtrl.create(userB, Map.of(
                "title", "Foreign area",
                "date", "2026-12-05",
                "learningAreaId", areaA.id.toString()
        )));

        assertThrows(NoSuchElementException.class, () -> taskCtrl.create(userB, Map.of(
                "title", "Foreign topic",
                "date", "2026-12-05",
                "roadmapTopicId", topicA.id.toString()
        )));
    }

    @Test
    void editsTaskFieldsAndRelationshipsAndDeletesCleanly() {
        Task existing = new Task();
        existing.id = UUID.randomUUID();
        existing.user = userA;
        existing.title = "Old title";
        existing.date = java.time.LocalDate.of(2026, 12, 5);
        existing.learningAreaId = areaB.id;

        when(tasks.findByIdAndUserId(existing.id, userAId)).thenReturn(Optional.of(existing));

        // Partial update preserves existing links
        Map<String, Object> partial = taskCtrl.update(userA, existing.id, Map.of("title", "Updated title"));
        assertEquals("Updated title", partial.get("title"));
        assertEquals(areaB.id.toString(), partial.get("learningAreaId"));

        // Re-link to topicA + areaA and update schedule/status
        Map<String, Object> relinked = taskCtrl.update(userA, existing.id, Map.of(
                "time", "14:30",
                "estimatedTimeMinutes", 60,
                "status", "in_progress",
                "roadmapTopicId", topicA.id.toString(),
                "learningAreaId", areaA.id.toString()
        ));
        assertEquals("14:30", relinked.get("time"));
        assertEquals(60, relinked.get("estimatedTimeMinutes"));
        assertEquals("in_progress", relinked.get("status"));
        assertEquals(topicA.id.toString(), relinked.get("roadmapTopicId"));
        assertEquals(areaA.id.toString(), relinked.get("learningAreaId"));

        // Clear links explicitly with null
        Map<String, Object> clearPayload = new HashMap<>();
        clearPayload.put("roadmapTopicId", null);
        clearPayload.put("learningAreaId", null);
        Map<String, Object> cleared = taskCtrl.update(userA, existing.id, clearPayload);
        assertNull(cleared.get("roadmapTopicId"));
        assertNull(cleared.get("learningAreaId"));

        // Delete task leaves learning area and roadmap topic untouched
        Map<String, Object> deleted = taskCtrl.delete(userA, existing.id);
        assertEquals(true, deleted.get("success"));
        verify(tasks).delete(existing);
        verify(areas, never()).delete(any());
        verify(topics, never()).delete(any());
    }
}
