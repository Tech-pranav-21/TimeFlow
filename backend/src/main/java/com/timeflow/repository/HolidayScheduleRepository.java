package com.timeflow.repository;

import com.timeflow.entity.HolidaySchedule;
import org.springframework.data.jpa.repository.*;

import java.util.*;

public interface HolidayScheduleRepository extends JpaRepository<HolidaySchedule, UUID> {
    @EntityGraph(attributePaths = {"entries", "entries.category"})
    Optional<HolidaySchedule> findByUserId(UUID u);
}
