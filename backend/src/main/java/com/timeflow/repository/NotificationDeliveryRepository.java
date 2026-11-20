package com.timeflow.repository;

import com.timeflow.entity.NotificationDelivery;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface NotificationDeliveryRepository extends JpaRepository<NotificationDelivery, UUID> {
    boolean existsByUserIdAndChannelAndDedupKey(UUID userId, String channel, String dedupKey);

    Optional<NotificationDelivery> findByUserIdAndChannelAndDedupKey(UUID userId, String channel, String dedupKey);

    List<NotificationDelivery> findByStatusAndNextRetryAtLessThanEqual(String status, Instant now);

    @EntityGraph(attributePaths = "user")
    List<NotificationDelivery> findByChannelAndStatusAndNextRetryAtLessThanEqual(String channel, String status, Instant now);

    List<NotificationDelivery> findByChannelAndStatusAndClaimedAtLessThanEqual(String channel, String status, Instant threshold);

    List<NotificationDelivery> findByChannelAndStatus(String channel, String status);

    void deleteByUserId(UUID userId);
}
