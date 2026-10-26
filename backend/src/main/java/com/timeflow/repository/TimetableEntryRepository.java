package com.timeflow.repository;

import com.timeflow.entity.TimetableEntry;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface TimetableEntryRepository extends JpaRepository<TimetableEntry, UUID> {
    Optional<TimetableEntry> findByIdAndTimetableMonthUserId(UUID id, UUID userId);
}
