package com.timeflow.repository;

import com.timeflow.entity.TimeRecord;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.*;

public interface TimeRecordRepository extends JpaRepository<TimeRecord, UUID> {
    List<TimeRecord> findByUserIdOrderByDateDescStartTimeDesc(UUID u);

    @EntityGraph(attributePaths = "category")
    List<TimeRecord> findByUserIdAndDateBetween(UUID u, LocalDate a, LocalDate b);

    Optional<TimeRecord> findByIdAndUserId(UUID i, UUID u);

    // TIMEFLOW-FIX-30 Stage 6 (Admin User Activity & Usage): aggregate queries, so the admin view never loads a user's records.
    long countByUserId(UUID u);

    // Total tracked time = the sum of actualMinutes, exactly as Insights/Analytics already define actual time
    // (see AnalyticsCalculator). SUM of an int column is a Long in JPQL, so a large history cannot overflow.
    // SUM over no rows is null: the caller (AdminUserActivity#of) turns that into 0, so there is no
    // COALESCE here and the query stays the plainest possible aggregate.
    @Query("select sum(r.actualMinutes) from TimeRecord r where r.user.id = :userId")
    Long sumActualMinutesByUserId(@Param("userId") UUID userId);

    @Query("select sum(r.actualMinutes) from TimeRecord r")
    Long sumTotalActualMinutes();

    @Query("select sum(r.actualMinutes) from TimeRecord r where r.user.id = :userId and r.date between :start and :end")
    Long sumActualMinutesByUserIdAndDateBetween(
            @Param("userId") UUID userId,
            @Param("start") LocalDate start,
            @Param("end") LocalDate end);

    @Query("select r.date, sum(r.actualMinutes) from TimeRecord r where r.user.id = :userId group by r.date")
    List<Object[]> sumActualMinutesByDateForUser(@Param("userId") UUID userId);
}
