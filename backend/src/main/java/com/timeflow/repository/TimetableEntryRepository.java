package com.timeflow.repository;

import com.timeflow.entity.TimetableEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface TimetableEntryRepository extends JpaRepository<TimetableEntry, UUID> {
    Optional<TimetableEntry> findByIdAndTimetableMonthUserId(UUID id, UUID userId);
    java.util.List<TimetableEntry> findByTimetableMonthUserId(UUID userId);
    java.util.List<TimetableEntry> findByTimetableMonthUserIdAndDate(UUID userId, java.time.LocalDate date);
    java.util.List<TimetableEntry> findByTimetableMonthUserIdAndDateBetween(UUID userId, java.time.LocalDate start, java.time.LocalDate end);
}
