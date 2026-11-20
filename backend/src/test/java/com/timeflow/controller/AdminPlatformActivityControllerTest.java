package com.timeflow.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.timeflow.audit.AuditLogEntry;
import com.timeflow.audit.AuditLogPage;
import com.timeflow.audit.AuditLogService;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

class AdminPlatformActivityControllerTest {

  private UserRepository users;
  private AuditLogService audit;
  private AdminPlatformActivityController controller;

  @BeforeEach
  void setUp() {
    users = mock(UserRepository.class);
    audit = mock(AuditLogService.class);
    controller = new AdminPlatformActivityController(users, audit);
  }

  @Test
  void listsPlatformActivities() {
    UUID userId = UUID.randomUUID();
    AppUser user = new AppUser("user@example.com", "user1", "hash", true);
    user.id = userId;
    user.createdAt = Instant.now();
    user.lastLoginAt = Instant.now();

    when(users.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(user));
    AuditLogEntry entry = new AuditLogEntry(
        UUID.randomUUID().toString(),
        Instant.now().toString(),
        "USER_BANNED",
        "SUCCESS",
        "admin@example.com",
        userId.toString(),
        "user@example.com",
        "Temporary ban: 1 day"
    );
    when(audit.search(any())).thenReturn(new AuditLogPage(List.of(entry), 0, 25, 1, 1));

    AdminPlatformActivityController.PlatformActivityResponse res = controller.list(null, null, 0, 25);
    assertNotNull(res);
    assertTrue(res.totalItems() >= 2);
    assertFalse(res.items().isEmpty());
  }

  @Test
  void filtersByEventType() {
    UUID userId = UUID.randomUUID();
    AppUser user = new AppUser("user@example.com", "user1", "hash", true);
    user.id = userId;
    user.createdAt = Instant.now();

    when(users.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(user));
    when(audit.search(any())).thenReturn(new AuditLogPage(List.of(), 0, 25, 0, 0));

    AdminPlatformActivityController.PlatformActivityResponse res = controller.list("REGISTRATION", null, 0, 25);
    assertEquals(1, res.totalItems());
    assertEquals("REGISTRATION", res.items().get(0).type());
  }

  @Test
  void includesRealOtpVerificationsWhenRepositoryPresent() {
    com.timeflow.repository.OtpVerificationRepository otpRepo = mock(com.timeflow.repository.OtpVerificationRepository.class);
    AdminPlatformActivityController ctrlWithOtp = new AdminPlatformActivityController(users, audit, otpRepo);

    com.timeflow.entity.OtpVerification v1 = new com.timeflow.entity.OtpVerification();
    v1.id = UUID.randomUUID();
    v1.email = "verified@example.com";
    v1.purpose = com.timeflow.entity.OtpVerification.Purpose.REGISTRATION;
    v1.verifiedAt = Instant.now();

    com.timeflow.entity.OtpVerification v2 = new com.timeflow.entity.OtpVerification();
    v2.id = UUID.randomUUID();
    v2.email = "reset@example.com";
    v2.purpose = com.timeflow.entity.OtpVerification.Purpose.PASSWORD_RESET;
    v2.verifiedAt = Instant.now();

    when(otpRepo.findTop100ByVerifiedAtIsNotNullOrderByVerifiedAtDesc()).thenReturn(List.of(v1, v2));
    when(users.findAllByOrderByCreatedAtDesc()).thenReturn(List.of());
    when(audit.search(any())).thenReturn(new AuditLogPage(List.of(), 0, 25, 0, 0));

    AdminPlatformActivityController.PlatformActivityResponse res = ctrlWithOtp.list(null, null, 0, 25);
    assertEquals(2, res.totalItems());
    assertTrue(res.items().stream().anyMatch(i -> "VERIFICATION".equals(i.type())));
    assertTrue(res.items().stream().anyMatch(i -> "PASSWORD_RESET".equals(i.type())));
  }
}
