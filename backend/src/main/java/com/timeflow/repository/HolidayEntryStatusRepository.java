package com.timeflow.repository;

import com.timeflow.entity.HolidayEntryStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface HolidayEntryStatusRepository extends JpaRepository<HolidayEntryStatus, UUID> {
    Optional<HolidayEntryStatus> findByUserIdAndHolidayEntryIdAndDate(UUID userId, UUID holidayEntryId, LocalDate date);
    List<HolidayEntryStatus> findByUserIdAndDate(UUID userId, LocalDate date);
    List<HolidayEntryStatus> findByUserIdAndDateBetween(UUID userId, LocalDate start, LocalDate end);
    List<HolidayEntryStatus> findByUserIdAndDateIn(UUID userId, Collection<LocalDate> dates);
    List<HolidayEntryStatus> findByUserId(UUID userId);

    @Query("select s.date, s.holidayEntry.id, s.status, s.startedAt from HolidayEntryStatus s " +
           "where s.user.id = :userId and s.date <= :today")
    List<Object[]> findStreakStatusDataByUserIdAndDateUpTo(@Param("userId") UUID userId, @Param("today") LocalDate today);
}
