package com.timeflow.repository;

import com.timeflow.entity.HolidayEntryStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface HolidayEntryStatusRepository extends JpaRepository<HolidayEntryStatus, UUID> {
    Optional<HolidayEntryStatus> findByUserIdAndHolidayEntryIdAndDate(UUID userId, UUID holidayEntryId, LocalDate date);
    List<HolidayEntryStatus> findByUserIdAndDate(UUID userId, LocalDate date);
    List<HolidayEntryStatus> findByUserIdAndDateBetween(UUID userId, LocalDate start, LocalDate end);
    List<HolidayEntryStatus> findByUserId(UUID userId);
}
