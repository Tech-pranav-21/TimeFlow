package com.timeflow.repository; import com.timeflow.entity.RoadmapTopic; import org.springframework.data.jpa.repository.JpaRepository; import java.util.*; public interface RoadmapTopicRepository extends JpaRepository<RoadmapTopic,UUID>{Optional<RoadmapTopic> findByIdAndRoadmapUserId(UUID i,UUID u);List<RoadmapTopic> findByRoadmapUserIdAndMonthAndStatusNot(UUID u,String m,String status);
  List<RoadmapTopic> findByRoadmapUserIdAndStatusNot(UUID u, String status);
  // TIMEFLOW-FIX-30 Stage 6: COUNT query for the admin usage view (a topic is owned via its roadmap).
  long countByRoadmapUserId(UUID u);
}
