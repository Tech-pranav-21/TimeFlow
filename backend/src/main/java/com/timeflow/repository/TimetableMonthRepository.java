package com.timeflow.repository;

import com.timeflow.entity.TimetableMonth;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TimetableMonthRepository extends JpaRepository<TimetableMonth, UUID> {
    Optional<TimetableMonth> findByUserIdAndMonthAndType(UUID userId, String month, String type);
    List<TimetableMonth> findByUserId(UUID userId);
}
