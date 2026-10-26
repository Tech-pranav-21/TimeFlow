package com.timeflow.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** TIMEFLOW-FIX-30 Stage 7: defaults and validation of an audit-log page request. */
class AuditLogQueryTest {

  @Test
  void defaultsToTheFirstPageOfTwentyFive() {
    AuditLogQuery q = AuditLogQuery.of(null, null, null, null, null);
    assertEquals(0, q.page());
    assertEquals(25, q.size());
    assertEquals(AuditLogQuery.DEFAULT_SIZE, q.size());
    assertNull(q.action());
    assertNull(q.result());
    assertNull(q.target());
  }

  @Test
  void acceptsTheLimitsOfTheSizeRange() {
    assertEquals(1, AuditLogQuery.of(null, null, null, 0, 1).size());
    assertEquals(100, AuditLogQuery.of(null, null, null, 0, 100).size());
  }

  @Test
  void rejectsAnOutOfRangeSizeOrNegativePage() {
    assertThrows(IllegalArgumentException.class, () -> AuditLogQuery.of(null, null, null, 0, 0));
    assertThrows(IllegalArgumentException.class, () -> AuditLogQuery.of(null, null, null, 0, 101));
    assertThrows(IllegalArgumentException.class, () -> AuditLogQuery.of(null, null, null, 0, -5));
    assertThrows(IllegalArgumentException.class, () -> AuditLogQuery.of(null, null, null, -1, 25));
  }

  @Test
  void aPageBeyondTheDataIsAllowed() {
    assertEquals(1_000_000, AuditLogQuery.of(null, null, null, 1_000_000, 25).page());
  }

  @Test
  void targetIsTrimmedAndBlankMeansNoFilter() {
    assertEquals("alice@example.com", AuditLogQuery.of(null, null, "  alice@example.com \n", null, null).target());
    assertNull(AuditLogQuery.of(null, null, "   ", null, null).target());
    assertNull(AuditLogQuery.of(null, null, "", null, null).target());
  }

  @Test
  void anOverLongTargetIsRejected() {
    assertEquals(254, AuditLogQuery.of(null, null, "x".repeat(254), null, null).target().length());
    assertThrows(IllegalArgumentException.class, () -> AuditLogQuery.of(null, null, "x".repeat(255), null, null));
  }

  @Test
  void filtersArePassedThrough() {
    AuditLogQuery q = AuditLogQuery.of(AuditAction.USER_DELETED, AuditResult.FAILURE, "bob", 2, 10);
    assertEquals(AuditAction.USER_DELETED, q.action());
    assertEquals(AuditResult.FAILURE, q.result());
    assertEquals("bob", q.target());
    assertEquals(2, q.page());
    assertEquals(10, q.size());
  }

  @Test
  void onlyACompleteCanonicalUuidCountsAsAUserId() {
    assertTrue(AuditLogQuery.of(null, null, "123e4567-e89b-12d3-a456-426614174000", null, null).targetIsUserId());
    assertTrue(AuditLogQuery.of(null, null, "123E4567-E89B-12D3-A456-426614174000", null, null).targetIsUserId());
    assertFalse(AuditLogQuery.of(null, null, "1-1-1-1-1", null, null).targetIsUserId());
    assertFalse(AuditLogQuery.of(null, null, "123e4567", null, null).targetIsUserId());
    assertFalse(AuditLogQuery.of(null, null, "alice@example.com", null, null).targetIsUserId());
    assertFalse(AuditLogQuery.of(null, null, null, null, null).targetIsUserId());
  }
}
