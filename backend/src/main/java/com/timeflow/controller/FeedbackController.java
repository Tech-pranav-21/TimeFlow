package com.timeflow.controller;

import com.timeflow.entity.AppUser;
import com.timeflow.feedback.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/feedback")
public class FeedbackController extends ApiSupport {

    private final FeedbackService feedbackService;
    private final com.timeflow.ratelimit.ClientIpResolver ipResolver;

    public FeedbackController(
            FeedbackService feedbackService,
            @org.springframework.beans.factory.annotation.Autowired(required = false) com.timeflow.ratelimit.ClientIpResolver ipResolver) {
        this.feedbackService = feedbackService;
        this.ipResolver = ipResolver;
    }

    @PostMapping
    public ResponseEntity<?> submitFeedback(
            @AuthenticationPrincipal AppUser user,
            @Valid @RequestBody CreateFeedbackRequest request,
            HttpServletRequest httpServletRequest) {
        AppUser authenticatedUser = me(user);
        String clientIp = resolveClientIp(httpServletRequest);
        FeedbackResponse response = feedbackService.submitUserFeedback(authenticatedUser, request, clientIp);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("feedback", response));
    }

    @PostMapping("/public")
    public ResponseEntity<?> submitPublicFeedback(
            @Valid @RequestBody PublicContactRequest request,
            HttpServletRequest httpServletRequest) {
        String clientIp = resolveClientIp(httpServletRequest);
        FeedbackResponse response = feedbackService.submitPublicFeedback(request, clientIp);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("feedback", response));
    }

    @GetMapping("/my")
    public ResponseEntity<?> getMyFeedbacks(@AuthenticationPrincipal AppUser user) {
        AppUser authenticatedUser = me(user);
        List<FeedbackResponse> feedbacks = feedbackService.getUserFeedbacks(authenticatedUser);
        return ResponseEntity.ok(Map.of("feedbacks", feedbacks));
    }

    private String resolveClientIp(HttpServletRequest request) {
        if (ipResolver != null) {
            java.util.List<String> forwarded = java.util.Collections.list(request.getHeaders("X-Forwarded-For"));
            return ipResolver.resolve(request.getRemoteAddr(), forwarded);
        }
        return request.getRemoteAddr();
    }
}
