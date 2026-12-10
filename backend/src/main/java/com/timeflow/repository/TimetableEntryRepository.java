package com.timeflow.repository;

import com.timeflow.entity.TimetableEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TimetableEntryRepository extends JpaRepository<TimetableEntry, UUID> {
    Optional<TimetableEntry> findByIdAndTimetableMonthUserId(UUID id, UUID userId);
    List<TimetableEntry> findByTimetableMonthUserId(UUID userId);
    List<TimetableEntry> findByTimetableMonthUserIdAndDate(UUID userId, LocalDate date);
    List<TimetableEntry> findByTimetableMonthUserIdAndDateBetween(UUID userId, LocalDate start, LocalDate end);

    @Query("select e from TimetableEntry e left join fetch e.category " +
           "where e.timetableMonth.user.id = :userId " +
           "and e.date = :date " +
           "and lower(e.timetableMonth.type) = 'normal' " +
           "order by e.startTime asc")
    List<TimetableEntry> findNormalEntriesWithCategoryByUserIdAndDate(
            @Param("userId") UUID userId,
            @Param("date") LocalDate date);

    @Query("select e from TimetableEntry e left join fetch e.category " +
           "where e.timetableMonth.user.id = :userId and e.id in :ids")
    List<TimetableEntry> findWithCategoryByUserIdAndIdIn(
            @Param("userId") UUID userId,
            @Param("ids") Collection<UUID> ids);

    @Query("select e.date, e.scheduleType, e.status, e.startedAt from TimetableEntry e " +
           "where e.timetableMonth.user.id = :userId " +
           "and lower(e.timetableMonth.type) = 'normal' " +
           "and e.date <= :today")
    List<Object[]> findStreakEntryDataByUserIdAndDateUpTo(
            @Param("userId") UUID userId,
            @Param("today") LocalDate today);

    @Query("select e from TimetableEntry e " +
           "where e.timetableMonth.user.id = :userId " +
           "and lower(e.scheduleType) = 'personal' " +
           "and (e.status is null or e.status not in ('done', 'not_done')) " +
           "and e.date <= :today")
    List<TimetableEntry> findReconcilablePersonalEntriesByUserIdUpTo(
            @Param("userId") UUID userId,
            @Param("today") LocalDate today);
}
