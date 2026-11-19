package com.timeflow.controller;

import com.timeflow.feedback.*;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/admin/feedback")
public class AdminFeedbackController extends ApiSupport {

    private final FeedbackService feedbackService;

    public AdminFeedbackController(FeedbackService feedbackService) {
        this.feedbackService = feedbackService;
    }

    @GetMapping
    public ResponseEntity<?> getAllFeedback(
            @RequestParam(required = false) FeedbackCategory category,
            @RequestParam(required = false) FeedbackStatus status) {
        List<FeedbackResponse> feedbacks = feedbackService.getAllFeedbacks(category, status);
        Map<String, Object> stats = feedbackService.getFeedbackStats();
        return ResponseEntity.ok(Map.of(
                "feedbacks", feedbacks,
                "stats", stats
        ));
    }

    @GetMapping("/{id}")
    public ResponseEntity<?> getFeedback(@PathVariable UUID id) {
        FeedbackResponse feedback = feedbackService.getFeedbackById(id);
        return ResponseEntity.ok(Map.of("feedback", feedback));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<?> updateFeedback(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateFeedbackRequest request) {
        FeedbackResponse updated = feedbackService.updateFeedbackStatusAndNotes(id, request);
        return ResponseEntity.ok(Map.of("feedback", updated));
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> updateFeedbackPut(
            @PathVariable UUID id,
            @Valid @RequestBody UpdateFeedbackRequest request) {
        return updateFeedback(id, request);
    }

    @GetMapping("/stats")
    public ResponseEntity<?> getStats() {
        return ResponseEntity.ok(Map.of("stats", feedbackService.getFeedbackStats()));
    }
}
