package com.timeflow.repository;

import com.timeflow.entity.LearningArea;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.*;

public interface LearningAreaRepository extends JpaRepository<LearningArea, UUID> {
    List<LearningArea> findByUserIdOrderByCreatedAtDesc(UUID u);
    Optional<LearningArea> findByIdAndUserId(UUID i, UUID u);

    // TIMEFLOW-FIX-30 Stage 6: COUNT query for the admin usage view.
    long countByUserId(UUID u);

    @EntityGraph(attributePaths = "category")
    @Query("select l from LearningArea l where l.user.id = :userId and l.id in :ids")
    List<LearningArea> findWithCategoryByUserIdAndIdIn(@Param("userId") UUID userId, @Param("ids") Collection<UUID> ids);
}
