package com.timeflow.controller;

import com.timeflow.entity.*;
import com.timeflow.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class Stage2CPhase3LearningRoadmapIntegrationTest {
    final UUID userAId = UUID.randomUUID();
    final UUID userBId = UUID.randomUUID();
    AppUser userA;
    AppUser userB;

    RoadmapRepository roadmaps;
    RoadmapTopicRepository topics;
    MonthlyRoadmapSelectionRepository selections;
    CategoryRepository categories;
    LearningAreaRepository areas;
    RoadmapController roadmapCtrl;

    LearningArea areaA;
    LearningArea areaB;

    @BeforeEach
    void setup() {
        userA = new AppUser("a@example.com", "usera", "hash");
        userA.id = userAId;
        userB = new AppUser("b@example.com", "userb", "hash");
        userB.id = userBId;

        roadmaps = mock(RoadmapRepository.class);
        topics = mock(RoadmapTopicRepository.class);
        selections = mock(MonthlyRoadmapSelectionRepository.class);
        categories = mock(CategoryRepository.class);
        areas = mock(LearningAreaRepository.class);

        roadmapCtrl = new RoadmapController(roadmaps, topics, selections, categories, areas);

        areaA = new LearningArea();
        areaA.id = UUID.randomUUID();
        areaA.user = userA;
        areaA.title = "DSA";

        areaB = new LearningArea();
        areaB.id = UUID.randomUUID();
        areaB.user = userA;
        areaB.title = "System Design";

        when(roadmaps.save(any())).thenAnswer(inv -> {
            Roadmap r = inv.getArgument(0);
            if (r.id == null) r.id = UUID.randomUUID();
            return r;
        });
        when(topics.save(any())).thenAnswer(inv -> {
            RoadmapTopic t = inv.getArgument(0);
            if (t.id == null) t.id = UUID.randomUUID();
            return t;
        });
        when(areas.findByIdAndUserId(areaA.id, userAId)).thenReturn(Optional.of(areaA));
        when(areas.findByIdAndUserId(areaB.id, userAId)).thenReturn(Optional.of(areaB));
    }

    @Test
    void supportsMultipleRoadmapsPerLearningAreaEditingAndUnlinking() {
        @SuppressWarnings("unchecked")
        Map<String, Object> rm1Out = (Map<String, Object>) roadmapCtrl.create(userA, Map.of(
                "title", "DSA Part 1",
                "month", "2026-12",
                "learningAreaId", areaA.id.toString()
        )).getBody();
        @SuppressWarnings("unchecked")
        Map<String, Object> rm2Out = (Map<String, Object>) roadmapCtrl.create(userA, Map.of(
                "title", "DSA Part 2",
                "month", "2027-01",
                "learningAreaId", areaA.id.toString()
        )).getBody();

        assertNotNull(rm1Out);
        assertNotNull(rm2Out);
        assertEquals(areaA.id.toString(), rm1Out.get("learningAreaId"));
        assertEquals(areaA.id.toString(), rm2Out.get("learningAreaId"));

        // Foreign learningAreaId rejected
        assertThrows(NoSuchElementException.class, () -> roadmapCtrl.create(userB, Map.of(
                "title", "Foreign",
                "learningAreaId", areaA.id.toString()
        )));

        Roadmap rm1 = new Roadmap();
        rm1.id = UUID.fromString((String) rm1Out.get("id"));
        rm1.user = userA;
        rm1.title = "DSA Part 1";
        rm1.learningAreaId = areaA.id;
        when(roadmaps.findByIdAndUserId(rm1.id, userAId)).thenReturn(Optional.of(rm1));

        // Edit to areaB
        Map<String, Object> relinked = roadmapCtrl.update(userA, rm1.id, Map.of(
                "title", "System Design Prep",
                "learningAreaId", areaB.id.toString()
        ));
        assertEquals("System Design Prep", relinked.get("title"));
        assertEquals(areaB.id.toString(), relinked.get("learningAreaId"));

        // Unlink learningAreaId with null
        Map<String, Object> unlinkPayload = new HashMap<>();
        unlinkPayload.put("learningAreaId", null);
        Map<String, Object> unlinked = roadmapCtrl.update(userA, rm1.id, unlinkPayload);
        assertNull(unlinked.get("learningAreaId"));
    }

    @Test
    void enforcesPrerequisiteCreationEditingCycleDetectionAndCompletion() {
        Roadmap rm = new Roadmap();
        rm.id = UUID.randomUUID();
        rm.user = userA;
        rm.title = "DSA";

        Roadmap otherRm = new Roadmap();
        otherRm.id = UUID.randomUUID();
        otherRm.user = userA;
        otherRm.title = "Other";

        RoadmapTopic t1 = new RoadmapTopic();
        t1.id = UUID.randomUUID();
        t1.roadmap = rm;
        t1.title = "Arrays";
        t1.month = "2026-12";
        t1.originalMonth = "2026-12";

        RoadmapTopic foreignTopic = new RoadmapTopic();
        foreignTopic.id = UUID.randomUUID();
        foreignTopic.roadmap = otherRm;
        foreignTopic.title = "Networking";
        foreignTopic.month = "2026-12";
        foreignTopic.originalMonth = "2026-12";

        rm.topics.add(t1);
        when(roadmaps.findByIdAndUserId(rm.id, userAId)).thenReturn(Optional.of(rm));
        when(topics.findByIdAndRoadmapUserId(t1.id, userAId)).thenReturn(Optional.of(t1));
        when(topics.findByIdAndRoadmapUserId(foreignTopic.id, userAId)).thenReturn(Optional.of(foreignTopic));

        // Create t2 with t1 as prerequisite
        @SuppressWarnings("unchecked")
        Map<String, Object> t2Out = (Map<String, Object>) roadmapCtrl.addTopic(userA, rm.id, Map.of(
                "title", "Trees",
                "month", "2026-12",
                "prerequisiteTopicId", t1.id.toString()
        )).getBody();
        assertNotNull(t2Out);
        assertEquals(t1.id.toString(), t2Out.get("prerequisiteTopicId"));

        RoadmapTopic t2 = new RoadmapTopic();
        t2.id = UUID.fromString((String) t2Out.get("id"));
        t2.roadmap = rm;
        t2.title = "Trees";
        t2.month = "2026-12";
        t2.originalMonth = "2026-12";
        t2.prerequisiteTopicId = t1.id;
        rm.topics.add(t2);
        when(topics.findByIdAndRoadmapUserId(t2.id, userAId)).thenReturn(Optional.of(t2));

        // Self-dependency rejected
        assertThrows(IllegalArgumentException.class, () ->
                roadmapCtrl.updateTopic(userA, t1.id, Map.of("prerequisiteTopicId", t1.id.toString())));

        // Circular dependency rejected (t1 -> t2 when t2 -> t1)
        assertThrows(IllegalArgumentException.class, () ->
                roadmapCtrl.updateTopic(userA, t1.id, Map.of("prerequisiteTopicId", t2.id.toString())));

        // Cross-roadmap prerequisite rejected
        assertThrows(IllegalArgumentException.class, () ->
                roadmapCtrl.updateTopic(userA, t2.id, Map.of("prerequisiteTopicId", foreignTopic.id.toString())));

        // Cross-user rejected
        assertThrows(NoSuchElementException.class, () ->
                roadmapCtrl.updateTopic(userB, t2.id, Map.of("status", "completed")));

        // Blocked completion rejected while t1 is pending
        assertThrows(IllegalArgumentException.class, () ->
                roadmapCtrl.updateTopic(userA, t2.id, Map.of("status", "completed")));

        // Complete t1 then t2 succeeds
        roadmapCtrl.updateTopic(userA, t1.id, Map.of("status", "completed"));
        Map<String, Object> completedT2 = roadmapCtrl.updateTopic(userA, t2.id, Map.of("status", "completed"));
        assertEquals("completed", completedT2.get("status"));

        // Clear prerequisite with null
        Map<String, Object> clearPrereq = new HashMap<>();
        clearPrereq.put("prerequisiteTopicId", null);
        Map<String, Object> cleared = roadmapCtrl.updateTopic(userA, t2.id, clearPrereq);
        assertNull(cleared.get("prerequisiteTopicId"));
    }
}
