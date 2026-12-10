package com.timeflow.repository;

import com.timeflow.entity.HolidayOverride;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.*;

public interface HolidayOverrideRepository extends JpaRepository<HolidayOverride, UUID> {
    Optional<HolidayOverride> findByUserIdAndDate(UUID u, LocalDate d);
    List<HolidayOverride> findByUserIdAndDateBetween(UUID u, LocalDate a, LocalDate b);
    List<HolidayOverride> findByUserId(UUID u);

    @Query("select h.date from HolidayOverride h where h.user.id = :userId and h.useHolidaySchedule = true and h.date <= :today")
    List<LocalDate> findHolidayDatesByUserIdUpTo(@Param("userId") UUID userId, @Param("today") LocalDate today);
}
