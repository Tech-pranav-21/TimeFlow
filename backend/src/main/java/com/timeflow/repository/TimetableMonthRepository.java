package com.timeflow.repository;

import com.timeflow.entity.TimetableMonth;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TimetableMonthRepository extends JpaRepository<TimetableMonth, UUID> {
    Optional<TimetableMonth> findByUserIdAndMonthAndType(UUID userId, String month, String type);
    List<TimetableMonth> findByUserId(UUID userId);
    boolean existsByUserIdAndMonthAndType(UUID userId, String month, String type);

    @Query("select count(i) > 0 from PatternItem i " +
           "where i.pattern.timetableMonth.user.id = :userId " +
           "and i.pattern.timetableMonth.month = :month " +
           "and i.pattern.timetableMonth.type = :type")
    boolean existsPatternItemByUserIdAndMonthAndType(
            @Param("userId") UUID userId,
            @Param("month") String month,
            @Param("type") String type);
}
