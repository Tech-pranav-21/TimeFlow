package com.timeflow.feedback;

import com.timeflow.email.EmailService;
import com.timeflow.entity.AppUser;
import com.timeflow.entity.Feedback;
import com.timeflow.repository.FeedbackRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class FeedbackService {

    private static final Logger log = LoggerFactory.getLogger(FeedbackService.class);
    private static final long MAX_ATTACHMENT_BYTES = 2 * 1024 * 1024; // 2MB
    private static final Set<String> ALLOWED_ATTACHMENT_TYPES = Set.of(
            "image/png",
            "image/jpeg",
            "image/webp",
            "image/gif",
            "application/pdf",
            "text/plain"
    );

    private static final int RATE_LIMIT_MAX_SUBMISSIONS = 5;
    private static final Duration RATE_LIMIT_WINDOW = Duration.ofMinutes(15);

    private final FeedbackRepository feedbackRepository;
    private final EmailService emailService;
    private final ConcurrentHashMap<String, Deque<Instant>> submissionLog = new ConcurrentHashMap<>();

    public FeedbackService(FeedbackRepository feedbackRepository, EmailService emailService) {
        this.feedbackRepository = feedbackRepository;
        this.emailService = emailService;
    }

    private void checkRateLimit(String key) {
        Instant now = Instant.now();
        Instant cutoff = now.minus(RATE_LIMIT_WINDOW);

        submissionLog.compute(key, (k, timestamps) -> {
            if (timestamps == null) {
                timestamps = new ArrayDeque<>();
            }
            while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= RATE_LIMIT_MAX_SUBMISSIONS) {
                throw new FeedbackRateLimitException("Too many feedback submissions. Please wait a few minutes before submitting again.");
            }
            timestamps.addLast(now);
            return timestamps;
        });
    }

    private void validateAttachment(String name, String type, Long size, String data) {
        if (name == null && type == null && size == null && data == null) {
            return;
        }

        if (size != null && size > MAX_ATTACHMENT_BYTES) {
            throw new IllegalArgumentException("Attachment size exceeds the 2MB limit");
        }

        if (type != null && !type.isBlank()) {
            String normalizedType = type.trim().toLowerCase();
            if (!ALLOWED_ATTACHMENT_TYPES.contains(normalizedType)) {
                throw new IllegalArgumentException("Unsupported attachment type: " + type + ". Allowed types: PNG, JPEG, WebP, GIF, PDF, Plain Text");
            }
        }

        if (data != null && data.length() > (MAX_ATTACHMENT_BYTES * 4 / 3 + 1024)) {
            throw new IllegalArgumentException("Attachment data payload is too large");
        }
    }

    @Transactional
    public FeedbackResponse submitUserFeedback(AppUser user, CreateFeedbackRequest request, String clientIp) {
        String rateKey = "user:" + user.id;
        checkRateLimit(rateKey);

        validateAttachment(request.attachmentName(), request.attachmentType(), request.attachmentSize(), request.attachmentData());

        Feedback feedback = new Feedback(
                user.id,
                user.email,
                user.username,
                request.category(),
                request.subject().trim(),
                request.description().trim()
        );

        if (request.attachmentName() != null) {
            feedback.attachmentName = request.attachmentName().trim();
            feedback.attachmentType = request.attachmentType() != null ? request.attachmentType().trim() : null;
            feedback.attachmentSize = request.attachmentSize();
            feedback.attachmentData = request.attachmentData();
        }

        Feedback saved = feedbackRepository.save(feedback);
        log.info("Feedback submitted by authenticated user {}: ID={}, category={}", user.id, saved.id, saved.category);

        emailService.sendFeedbackConfirmationEmail(
                saved.userEmail,
                saved.userName,
                saved.id.toString(),
                saved.category.name(),
                saved.subject
        );

        return FeedbackResponse.forUser(saved);
    }

    @Transactional
    public FeedbackResponse submitPublicFeedback(PublicContactRequest request, String clientIp) {
        String rateKey = "ip:" + (clientIp != null ? clientIp : "unknown");
        checkRateLimit(rateKey);

        validateAttachment(request.attachmentName(), request.attachmentType(), request.attachmentSize(), request.attachmentData());

        String email = request.email().trim().toLowerCase();
        String name = request.name() != null ? request.name().trim() : null;

        Feedback feedback = new Feedback(
                null,
                email,
                name,
                request.category(),
                request.subject().trim(),
                request.description().trim()
        );

        if (request.attachmentName() != null) {
            feedback.attachmentName = request.attachmentName().trim();
            feedback.attachmentType = request.attachmentType() != null ? request.attachmentType().trim() : null;
            feedback.attachmentSize = request.attachmentSize();
            feedback.attachmentData = request.attachmentData();
        }

        Feedback saved = feedbackRepository.save(feedback);
        log.info("Public contact feedback submitted from {}: ID={}, category={}", clientIp, saved.id, saved.category);

        emailService.sendFeedbackConfirmationEmail(
                saved.userEmail,
                saved.userName,
                saved.id.toString(),
                saved.category.name(),
                saved.subject
        );

        return FeedbackResponse.forUser(saved);
    }

    @Transactional(readOnly = true)
    public List<FeedbackResponse> getUserFeedbacks(AppUser user) {
        return feedbackRepository.findByUserIdOrderByCreatedAtDesc(user.id).stream()
                .map(FeedbackResponse::forUser)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<FeedbackResponse> getAllFeedbacks(FeedbackCategory category, FeedbackStatus status) {
        List<Feedback> list;
        if (category != null && status != null) {
            list = feedbackRepository.findByCategoryAndStatusOrderByCreatedAtDesc(category, status);
        } else if (category != null) {
            list = feedbackRepository.findByCategoryOrderByCreatedAtDesc(category);
        } else if (status != null) {
            list = feedbackRepository.findByStatusOrderByCreatedAtDesc(status);
        } else {
            list = feedbackRepository.findAllByOrderByCreatedAtDesc();
        }

        return list.stream()
                .map(FeedbackResponse::forAdmin)
                .toList();
    }

    @Transactional(readOnly = true)
    public FeedbackResponse getFeedbackById(UUID id) {
        Feedback f = feedbackRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Feedback not found"));
        return FeedbackResponse.forAdmin(f);
    }

    @Transactional
    public FeedbackResponse updateFeedbackStatusAndNotes(UUID id, UpdateFeedbackRequest request) {
        Feedback f = feedbackRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("Feedback not found"));

        f.status = request.status();
        f.adminNotes = request.adminNotes() != null ? request.adminNotes().trim() : null;
        f.updatedAt = Instant.now();

        Feedback saved = feedbackRepository.save(f);
        log.info("Admin updated feedback ID={}: status={}, notesUpdated={}", saved.id, saved.status, f.adminNotes != null);

        return FeedbackResponse.forAdmin(saved);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getFeedbackStats() {
        long total = feedbackRepository.count();
        long newCount = feedbackRepository.countByStatus(FeedbackStatus.NEW);
        long underReview = feedbackRepository.countByStatus(FeedbackStatus.UNDER_REVIEW);
        long inProgress = feedbackRepository.countByStatus(FeedbackStatus.IN_PROGRESS);
        long resolved = feedbackRepository.countByStatus(FeedbackStatus.RESOLVED);
        long rejected = feedbackRepository.countByStatus(FeedbackStatus.REJECTED);

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("total", total);
        stats.put("new", newCount);
        stats.put("underReview", underReview);
        stats.put("inProgress", inProgress);
        stats.put("resolved", resolved);
        stats.put("rejected", rejected);
        return stats;
    }
}
