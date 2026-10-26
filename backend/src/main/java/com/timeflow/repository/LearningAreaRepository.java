package com.timeflow.repository; import com.timeflow.entity.LearningArea; import org.springframework.data.jpa.repository.JpaRepository; import java.util.*; public interface LearningAreaRepository extends JpaRepository<LearningArea,UUID>{List<LearningArea> findByUserIdOrderByCreatedAtDesc(UUID u);Optional<LearningArea> findByIdAndUserId(UUID i,UUID u);
  // TIMEFLOW-FIX-30 Stage 6: COUNT query for the admin usage view.
  long countByUserId(UUID u);
}
