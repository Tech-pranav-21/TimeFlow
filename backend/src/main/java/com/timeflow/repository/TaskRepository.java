package com.timeflow.repository;

import com.timeflow.entity.Task;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

public interface TaskRepository extends JpaRepository<Task, UUID> {
    List<Task> findByUserIdOrderByDateAscTimeAsc(UUID u);

    @EntityGraph(attributePaths = "category")
    List<Task> findByUserIdAndDateBetween(UUID u, LocalDate a, LocalDate b);

    Optional<Task> findByIdAndUserId(UUID i, UUID u);

    // TIMEFLOW-FIX-30 Stage 6 (Admin User Activity & Usage): COUNT queries so the admin view never loads a user's rows.
    long countByUserId(UUID u);
    long countByUserIdAndStatus(UUID u, String status);
    long countByStatus(String status);

    @Query("select t from Task t left join fetch t.category where t.user.id = :userId and t.id in :ids")
    List<Task> findWithCategoryByUserIdAndIdIn(@Param("userId") UUID userId, @Param("ids") Collection<UUID> ids);

    @Query("select t from Task t where t.user.id = :userId and t.completedAt >= :start and t.completedAt < :end and (t.date < :dateStart or t.date > :dateEnd)")
    List<Task> findCompletedOutsideDateRangeByUserIdAndCompletedAtBetween(
            @Param("userId") UUID userId,
            @Param("start") Instant start,
            @Param("end") Instant end,
            @Param("dateStart") LocalDate dateStart,
            @Param("dateEnd") LocalDate dateEnd);

    @Query("select count(t) from Task t where t.user.id = :userId and t.date < :today and (t.status is null or lower(trim(t.status)) <> 'completed')")
    long countOverdueByUserIdAndDateBefore(@Param("userId") UUID userId, @Param("today") LocalDate today);

    // Uses lower(trim(t.status)) to match InsightsController.normalizeTaskStatus; TaskController stores exact lowercase statuses.
    @Query("select t.date, count(t), sum(case when lower(trim(t.status)) = 'completed' then 1 else 0 end) " +
           "from Task t where t.user.id = :userId and t.date between :start and :end group by t.date")
    List<Object[]> countDailyTaskStatsByUserIdAndDateBetween(
            @Param("userId") UUID userId,
            @Param("start") LocalDate start,
            @Param("end") LocalDate end);
}
