package com.timeflow.repository;

import com.timeflow.entity.HolidayScheduleEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface HolidayScheduleEntryRepository extends JpaRepository<HolidayScheduleEntry, UUID> {
    Optional<HolidayScheduleEntry> findByIdAndScheduleUserId(UUID id, UUID userId);
}
