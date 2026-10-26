package com.timeflow.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** TIMEFLOW-FIX-30 Stage 7: what an {@link AuditEvent} can carry, and how its free text is cleaned. */
class AuditEventTest {

  @Test
  void successAndFailureFactoriesSetTheResult() {
    AuditEvent ok = AuditEvent.success(AuditAction.USER_BANNED);
    AuditEvent bad = AuditEvent.failure(AuditAction.USER_BANNED);
    assertEquals(AuditResult.SUCCESS, ok.result());
    assertEquals(AuditResult.FAILURE, bad.result());
    assertEquals(AuditAction.USER_BANNED, ok.action());
    assertNull(ok.targetUserId());
    assertNull(ok.targetUserIdentifier());
    assertNull(ok.details());
  }

  @Test
  void actionAndResultAreRequired() {
    assertThrows(NullPointerException.class, () -> new AuditEvent(null, AuditResult.SUCCESS, null, null, null));
    assertThrows(NullPointerException.class, () -> new AuditEvent(AuditAction.USER_BANNED, null, null, null, null));
  }

  @Test
  void withTargetAndWithDetailsKeepEverythingElse() {
    UUID id = UUID.randomUUID();
    AuditEvent e = AuditEvent.failure(AuditAction.USER_DELETED).withTarget(id, "a@example.com").withDetails("User not found");
    assertEquals(AuditAction.USER_DELETED, e.action());
    assertEquals(AuditResult.FAILURE, e.result());
    assertEquals(id, e.targetUserId());
    assertEquals("a@example.com", e.targetUserIdentifier());
    assertEquals("User not found", e.details());
  }

  @Test
  void anEventHasNoTimestampAndNoAdminField() {
    // The structural guarantee behind "the timestamp is server-side" and "the admin identity cannot come
    // from request data": a caller has nowhere to put either, and nowhere to put a secret.
    List<String> components = Arrays.stream(AuditEvent.class.getRecordComponents()).map(c -> c.getName()).toList();
    assertEquals(List.of("action", "result", "targetUserId", "targetUserIdentifier", "details"), components);
  }

  @Test
  void controlCharactersCannotForgeLogLines() {
    AuditEvent e = AuditEvent.success(AuditAction.USER_BANNED).withDetails("first\nSECOND\r\nthird\u0000\u2028x");
    assertEquals("first SECOND  third  x", e.details());
  }

  @Test
  void blankTextBecomesNull() {
    AuditEvent e = AuditEvent.success(AuditAction.USER_BANNED).withTarget(null, "   ").withDetails(" \n\t ");
    assertNull(e.targetUserIdentifier());
    assertNull(e.details());
  }

  @Test
  void surroundingWhitespaceIsTrimmed() {
    assertEquals("Temporary ban: 7 days", AuditEvent.success(AuditAction.USER_BANNED).withDetails("  Temporary ban: 7 days \n").details());
  }

  @Test
  void textIsCutToTheColumnLengthSoTheInsertCannotFail() {
    String longDetails = "d".repeat(2000);
    String longEmail = "e".repeat(1000);
    AuditEvent e = AuditEvent.success(AuditAction.USER_BANNED).withTarget(null, longEmail).withDetails(longDetails);
    assertEquals(AuditEvent.MAX_DETAILS_LENGTH, e.details().length());
    assertEquals(AuditEvent.MAX_IDENTIFIER_LENGTH, e.targetUserIdentifier().length());
  }

  @Test
  void aSurrogatePairIsNeverCutInHalf() {
    // 499 characters + one emoji (two UTF-16 units) = 501 units: the cut at 500 would split the emoji.
    String text = "a".repeat(499) + "\uD83D\uDE00";
    String cleaned = AuditEvent.success(AuditAction.USER_BANNED).withDetails(text).details();
    assertEquals(499, cleaned.length());
    assertEquals("a".repeat(499), cleaned);
  }

  @Test
  void everyRecordedActionExistsExactlyOnceUnderItsRequiredName() {
    // Stage 7's eight, then Stage 8's two demo-management actions, then Stage 10's Admin Settings action.
    assertEquals(
        List.of("ADMIN_LOGIN_SUCCESS", "ADMIN_LOGIN_FAILURE", "USER_BANNED", "USER_UNBANNED", "USER_DISABLED",
            "USER_ENABLED", "USER_DELETED", "USER_ACTIVITY_VIEWED", "DEMO_SESSION_TERMINATED", "DEMO_SESSIONS_CLEANED",
            "ADMIN_SETTINGS_UPDATED"),
        Arrays.stream(AuditAction.values()).map(Enum::name).toList());
    assertEquals(List.of("SUCCESS", "FAILURE"), Arrays.stream(AuditResult.values()).map(Enum::name).toList());
  }
}
