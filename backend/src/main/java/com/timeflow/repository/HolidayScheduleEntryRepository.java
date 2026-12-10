package com.timeflow.repository;

import com.timeflow.entity.HolidayScheduleEntry;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface HolidayScheduleEntryRepository extends JpaRepository<HolidayScheduleEntry, UUID> {
    Optional<HolidayScheduleEntry> findByIdAndScheduleUserId(UUID id, UUID userId);

    @Query("select hse from HolidayScheduleEntry hse " +
           "where hse.schedule.user.id = :userId " +
           "and lower(hse.scheduleType) = 'personal'")
    List<HolidayScheduleEntry> findPersonalEntriesByUserId(@Param("userId") UUID userId);
}
