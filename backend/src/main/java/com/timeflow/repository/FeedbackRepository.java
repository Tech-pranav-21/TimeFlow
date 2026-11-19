package com.timeflow.repository;

import com.timeflow.entity.Feedback;
import com.timeflow.feedback.FeedbackCategory;
import com.timeflow.feedback.FeedbackStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.UUID;

public interface FeedbackRepository extends JpaRepository<Feedback, UUID> {
    List<Feedback> findByUserIdOrderByCreatedAtDesc(UUID userId);
    List<Feedback> findAllByOrderByCreatedAtDesc();
    List<Feedback> findByCategoryOrderByCreatedAtDesc(FeedbackCategory category);
    List<Feedback> findByStatusOrderByCreatedAtDesc(FeedbackStatus status);
    List<Feedback> findByCategoryAndStatusOrderByCreatedAtDesc(FeedbackCategory category, FeedbackStatus status);
    long countByStatus(FeedbackStatus status);
    long countByCategory(FeedbackCategory category);
}
