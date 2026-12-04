package com.timeflow.security;

import com.timeflow.entity.RoadmapTopic;
import com.timeflow.entity.Task;
import com.timeflow.entity.TimetableEntry;
import com.timeflow.repository.LearningAreaRepository;
import com.timeflow.repository.RoadmapTopicRepository;
import com.timeflow.repository.TaskRepository;
import com.timeflow.repository.TimetableEntryRepository;

import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Resolves a client-supplied UUID against a user-scoped lookup.
 * Missing and cross-user IDs both fail the same way so existence of another
 * user's record is not leaked.
 */
public final class OwnedReferences {
    private OwnedReferences() {}

    public record ResolvedRefs(UUID taskId, UUID timetableEntryId, UUID learningAreaId, UUID roadmapTopicId) {}

    public static UUID requireOwned(UUID id, Function<UUID, Optional<?>> findOwned) {
        if (id == null) {
            return null;
        }
        findOwned.apply(id).orElseThrow(() -> new NoSuchElementException("Not found"));
        return id;
    }

    @SafeVarargs
    public static UUID requireOwnedAny(UUID id, Function<UUID, Optional<?>>... findOwned) {
        if (id == null) {
            return null;
        }
        for (Function<UUID, Optional<?>> finder : findOwned) {
            if (finder.apply(id).isPresent()) {
                return id;
            }
        }
        throw new NoSuchElementException("Not found");
    }

    /**
     * Validates ownership of all provided cross-module references, inherits omitted
     * parent links (timetable entry -> task -> roadmap topic -> learning area), and
     * rejects contradictory explicit references with IllegalArgumentException (HTTP 400).
     */
    public static ResolvedRefs resolveCrossModuleRefs(
            UUID userId,
            UUID rawTaskId,
            UUID rawTimetableEntryId,
            UUID rawLearningAreaId,
            UUID rawRoadmapTopicId,
            TaskRepository tasks,
            TimetableEntryRepository entries,
            LearningAreaRepository areas,
            RoadmapTopicRepository topics) {
        Task task = rawTaskId == null ? null : tasks.findByIdAndUserId(rawTaskId, userId)
                .orElseThrow(() -> new NoSuchElementException("Not found"));
        TimetableEntry entry = (rawTimetableEntryId == null || entries == null) ? null
                : entries.findByIdAndTimetableMonthUserId(rawTimetableEntryId, userId)
                        .orElseThrow(() -> new NoSuchElementException("Not found"));
        if (rawLearningAreaId != null) {
            areas.findByIdAndUserId(rawLearningAreaId, userId)
                    .orElseThrow(() -> new NoSuchElementException("Not found"));
        }
        RoadmapTopic topic = rawRoadmapTopicId == null ? null : topics.findByIdAndRoadmapUserId(rawRoadmapTopicId, userId)
                .orElseThrow(() -> new NoSuchElementException("Not found"));

        UUID taskId = rawTaskId;
        UUID roadmapTopicId = rawRoadmapTopicId;
        UUID learningAreaId = rawLearningAreaId;

        if (entry != null) {
            if (entry.taskId != null) {
                if (taskId == null) {
                    taskId = entry.taskId;
                    task = tasks.findByIdAndUserId(taskId, userId).orElse(null);
                } else if (!taskId.equals(entry.taskId)) {
                    throw new IllegalArgumentException("taskId conflicts with the linked timetable entry");
                }
            }
            if (entry.roadmapTopicId != null) {
                if (roadmapTopicId == null) {
                    roadmapTopicId = entry.roadmapTopicId;
                    topic = topics.findByIdAndRoadmapUserId(roadmapTopicId, userId).orElse(null);
                } else if (!roadmapTopicId.equals(entry.roadmapTopicId)) {
                    throw new IllegalArgumentException("roadmapTopicId conflicts with the linked timetable entry");
                }
            }
            if (entry.learningAreaId != null) {
                if (learningAreaId == null) {
                    learningAreaId = entry.learningAreaId;
                } else if (!learningAreaId.equals(entry.learningAreaId)) {
                    throw new IllegalArgumentException("learningAreaId conflicts with the linked timetable entry");
                }
            }
        }

        if (task != null) {
            if (task.roadmapTopicId != null) {
                if (roadmapTopicId == null) {
                    roadmapTopicId = task.roadmapTopicId;
                    topic = topics.findByIdAndRoadmapUserId(roadmapTopicId, userId).orElse(null);
                } else if (!roadmapTopicId.equals(task.roadmapTopicId)) {
                    throw new IllegalArgumentException("roadmapTopicId conflicts with the linked task");
                }
            }
            if (task.learningAreaId != null) {
                if (learningAreaId == null) {
                    learningAreaId = task.learningAreaId;
                } else if (!learningAreaId.equals(task.learningAreaId)) {
                    throw new IllegalArgumentException("learningAreaId conflicts with the linked task");
                }
            }
        }

        if (topic != null && topic.roadmap != null && topic.roadmap.learningAreaId != null) {
            UUID roadmapAreaId = topic.roadmap.learningAreaId;
            if (learningAreaId == null) {
                learningAreaId = roadmapAreaId;
            } else if (!learningAreaId.equals(roadmapAreaId)) {
                throw new IllegalArgumentException("learningAreaId conflicts with the linked roadmap topic");
            }
        }

        return new ResolvedRefs(taskId, rawTimetableEntryId, learningAreaId, roadmapTopicId);
    }
}
