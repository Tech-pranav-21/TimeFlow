package com.timeflow.repository;

import com.timeflow.entity.CustomReminder;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface CustomReminderRepository extends JpaRepository<CustomReminder, UUID> {
    List<CustomReminder> findByUserIdOrderByRemindAtAsc(UUID userId);
    long countByUserId(UUID userId);

    Optional<CustomReminder> findByIdAndUserId(UUID id, UUID userId);

    @EntityGraph(attributePaths = "user")
    List<CustomReminder> findTop50ByActiveTrueAndRemindAtLessThanEqualOrderByRemindAtAsc(Instant threshold);

    void deleteByUserId(UUID userId);
}
