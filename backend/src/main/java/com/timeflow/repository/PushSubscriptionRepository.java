package com.timeflow.repository;

import com.timeflow.entity.PushSubscription;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface PushSubscriptionRepository extends JpaRepository<PushSubscription, UUID> {
    @EntityGraph(attributePaths = "user")
    List<PushSubscription> findByUserId(UUID userId);

    Optional<PushSubscription> findByEndpoint(String endpoint);

    @EntityGraph(attributePaths = "user")
    Optional<PushSubscription> findByEndpointAndUserId(String endpoint, UUID userId);

    void deleteByEndpoint(String endpoint);

    long deleteByEndpointAndUserId(String endpoint, UUID userId);

    void deleteByUserId(UUID userId);
}
