package com.timeflow.admin;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.entity.AppUser;
import java.lang.reflect.RecordComponent;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * TIMEFLOW-FIX-30 Stage 6: pure unit tests (no Spring, no database) for the rules behind the Admin
 * User Activity &amp; Usage response - what AdminUserActivity.of copies from the account, how the
 * status and ban expiry are derived, how the usage counts are turned into the response, and the
 * exact JSON that results. A fixed {@code now} is passed in, so nothing depends on the clock.
 */
class AdminUserActivityTest {

  private static final Instant NOW = Instant.parse("2026-10-02T09:30:00Z");

  private static AppUser account() {
    AppUser u = new AppUser("alice@example.com", "alice", "$2a$10$secret-hash-value");
    u.id = UUID.fromString("11111111-2222-3333-4444-555555555555");
    u.createdAt = Instant.parse("2026-01-15T08:00:00Z");
    return u;
  }

  private static AdminUserActivity activityOf(AppUser u) {
    return AdminUserActivity.of(u, NOW, 0, 0, 0, 0, 0, 0L);
  }

  // ---- Account information -------------------------------------------------------------------

  @Test
  void copiesUsernameEmailIdAndCreationDateFromTheAccount() {
    AdminUserActivity.UserInfo info = activityOf(account()).user();
    assertEquals("alice", info.username());
    assertEquals("alice@example.com", info.email());
    assertEquals("11111111-2222-3333-4444-555555555555", info.id());
    assertEquals("2026-01-15T08:00:00Z", info.createdAt());
  }

  @Test
  void lastLoginIsReportedWhenTheAccountHasSignedIn() {
    AppUser u = account();
    u.lastLoginAt = Instant.parse("2026-10-01T18:45:00Z");
    assertEquals("2026-10-01T18:45:00Z", activityOf(u).user().lastLoginAt());
  }

  @Test
  void lastLoginIsNullForAnAccountThatNeverSignedIn() {
    assertNull(activityOf(account()).user().lastLoginAt());
  }

  @Test
  void demoSessionFlagFollowsTheAccount() {
    AppUser demo = account();
    demo.isDemo = true;
    assertTrue(activityOf(demo).user().demoSession());
    assertFalse(activityOf(account()).user().demoSession());
  }

  // ---- Status and ban expiry: the Stage 2 rule, not a second one -----------------------------

  @Test
  void ordinaryAccountIsActiveWithNoBanExpiry() {
    AdminUserActivity.UserInfo info = activityOf(account()).user();
    assertEquals("ACTIVE", info.status());
    assertNull(info.bannedUntil());
  }

  @Test
  void accountWithABanInForceIsTemporarilyBannedAndReportsWhenItEnds() {
    AppUser u = account();
    u.bannedUntil = NOW.plus(Duration.ofDays(2));
    AdminUserActivity.UserInfo info = activityOf(u).user();
    assertEquals("TEMPORARILY_BANNED", info.status());
    assertEquals(NOW.plus(Duration.ofDays(2)).toString(), info.bannedUntil());
  }

  @Test
  void expiredBanReadsActiveAndReportsNoBanExpiry() {
    AppUser u = account();
    u.bannedUntil = NOW.minus(Duration.ofMinutes(1));
    AdminUserActivity.UserInfo info = activityOf(u).user();
    assertEquals("ACTIVE", info.status());
    assertNull(info.bannedUntil());
  }

  @Test
  void banExpiringExactlyNowIsAlreadyOver() {
    AppUser u = account();
    u.bannedUntil = NOW;
    assertEquals("ACTIVE", activityOf(u).user().status());
    assertNull(activityOf(u).user().bannedUntil());
  }

  @Test
  void disabledAccountIsDisabledAndReportsNoBanExpiry() {
    AppUser u = account();
    u.disabled = true;
    AdminUserActivity.UserInfo info = activityOf(u).user();
    assertEquals("DISABLED", info.status());
    assertNull(info.bannedUntil());
  }

  @Test
  void disabledWinsOverAStaleBanAndHidesItsExpiry() {
    // Stage 2 keeps ban and disable mutually exclusive, but if a row ever carries both the status is
    // still exactly the one AppUser#effectiveStatus gives (DISABLED) - and no ban expiry is shown.
    AppUser u = account();
    u.disabled = true;
    u.bannedUntil = NOW.plus(Duration.ofDays(1));
    AdminUserActivity.UserInfo info = activityOf(u).user();
    assertEquals("DISABLED", info.status());
    assertNull(info.bannedUntil());
  }

  @Test
  void statusIsAlwaysTheSameValueAppUserEffectiveStatusGives() {
    List<AppUser> accounts = new ArrayList<>();
    accounts.add(account());
    AppUser banned = account();
    banned.bannedUntil = NOW.plusSeconds(1);
    accounts.add(banned);
    AppUser expired = account();
    expired.bannedUntil = NOW.minusSeconds(1);
    accounts.add(expired);
    AppUser disabled = account();
    disabled.disabled = true;
    accounts.add(disabled);
    for (AppUser u : accounts) {
      assertEquals(u.effectiveStatus(NOW), activityOf(u).user().status());
    }
  }

  // ---- Usage ---------------------------------------------------------------------------------

  @Test
  void usageCountsAreCarriedThroughAndPendingIsTotalMinusCompleted() {
    AdminUserActivity.Usage usage = AdminUserActivity.of(account(), NOW, 10, 4, 3, 7, 12, 2535L).usage();
    assertEquals(10, usage.totalTasks());
    assertEquals(4, usage.completedTasks());
    assertEquals(6, usage.pendingTasks());
    assertEquals(3, usage.learningAreas());
    assertEquals(7, usage.roadmapTopics());
    assertEquals(12, usage.timeRecords());
    assertEquals(2535, usage.totalTrackedMinutes()); // 42h 15m
  }

  @Test
  void completedPlusPendingAlwaysEqualsTotal() {
    for (long total = 0; total <= 6; total++) {
      for (long done = 0; done <= total; done++) {
        AdminUserActivity.Usage u = AdminUserActivity.of(account(), NOW, total, done, 0, 0, 0, 0L).usage();
        assertEquals(total, u.completedTasks() + u.pendingTasks(), "total " + total + ", completed " + done);
      }
    }
  }

  @Test
  void aUserWithNoDataHasZeroForEveryFigure() {
    AdminUserActivity.Usage usage = activityOf(account()).usage();
    assertEquals(0, usage.totalTasks());
    assertEquals(0, usage.completedTasks());
    assertEquals(0, usage.pendingTasks());
    assertEquals(0, usage.learningAreas());
    assertEquals(0, usage.roadmapTopics());
    assertEquals(0, usage.timeRecords());
    assertEquals(0, usage.totalTrackedMinutes());
  }

  @Test
  void pendingNeverGoesNegativeEvenIfTheTwoTaskCountsRaceApart() {
    assertEquals(0, AdminUserActivity.of(account(), NOW, 3, 4, 0, 0, 0, 0L).usage().pendingTasks());
  }

  @Test
  void nullTrackedMinutesFromAnEmptySumIsZero() {
    assertEquals(0, AdminUserActivity.of(account(), NOW, 0, 0, 0, 0, 0, null).usage().totalTrackedMinutes());
  }

  @Test
  void trackedTimeBeyondTheIntRangeDoesNotOverflow() {
    long beyondInt = (long) Integer.MAX_VALUE + 10;
    assertEquals(beyondInt, AdminUserActivity.of(account(), NOW, 0, 0, 0, 0, 1, beyondInt).usage().totalTrackedMinutes());
  }

  // ---- Nothing sensitive, nothing invented ---------------------------------------------------

  @Test
  void theResponseTypeHasNoComponentForAnythingSensitive() {
    List<String> names = new ArrayList<>();
    for (Class<?> type : new Class<?>[] {AdminUserActivity.class, AdminUserActivity.UserInfo.class, AdminUserActivity.Usage.class}) {
      for (RecordComponent c : type.getRecordComponents()) {
        names.add(c.getName().toLowerCase());
      }
    }
    for (String name : names) {
      assertFalse(name.contains("password"), name);
      assertFalse(name.contains("hash"), name);
      assertFalse(name.contains("token"), name);
      assertFalse(name.contains("secret"), name);
      assertFalse(name.contains("jwt"), name);
      // "Last Activity" is deliberately not offered - no reliable timestamp exists for it.
      assertFalse(name.contains("lastactivity"), name);
    }
  }

  // ---- The exact JSON ------------------------------------------------------------------------

  private static JsonNode json(AdminUserActivity a) throws Exception {
    return new ObjectMapper().readTree(new ObjectMapper().writeValueAsString(a));
  }

  private static Set<String> keys(JsonNode node) {
    Set<String> keys = new TreeSet<>();
    node.fieldNames().forEachRemaining(keys::add);
    return keys;
  }

  @Test
  void jsonHasExactlyTheUserAndUsageObjectsWithTheDocumentedFields() throws Exception {
    AppUser u = account();
    u.lastLoginAt = Instant.parse("2026-10-01T18:45:00Z");
    u.bannedUntil = NOW.plus(Duration.ofHours(5));
    JsonNode root = json(AdminUserActivity.of(u, NOW, 10, 4, 3, 7, 12, 2535L));

    assertEquals(new TreeSet<>(Set.of("user", "usage")), keys(root));
    assertEquals(
        new TreeSet<>(Set.of("id", "username", "email", "createdAt", "lastLoginAt", "status", "bannedUntil", "demoSession")),
        keys(root.get("user")));
    assertEquals(
        new TreeSet<>(Set.of("totalTasks", "completedTasks", "pendingTasks", "learningAreas", "roadmapTopics", "timeRecords", "totalTrackedMinutes")),
        keys(root.get("usage")));

    assertEquals("alice", root.at("/user/username").asText());
    assertEquals("TEMPORARILY_BANNED", root.at("/user/status").asText());
    assertEquals(6, root.at("/usage/pendingTasks").asLong());
    assertEquals(2535, root.at("/usage/totalTrackedMinutes").asLong());
    assertTrue(root.at("/usage/totalTasks").isIntegralNumber());
  }

  @Test
  void absentLastLoginAndBanExpiryAreLeftOutOfTheJsonNotSentAsNull() throws Exception {
    JsonNode user = json(activityOf(account())).get("user");
    assertFalse(user.has("lastLoginAt"));
    assertFalse(user.has("bannedUntil"));
    assertEquals("ACTIVE", user.get("status").asText());
  }

  @Test
  void jsonNeverContainsThePasswordHashOrAnySecret() throws Exception {
    AppUser u = account();
    u.lastLoginAt = NOW;
    String body = new ObjectMapper().writeValueAsString(AdminUserActivity.of(u, NOW, 1, 1, 1, 1, 1, 5L));
    assertFalse(body.contains("secret-hash-value"));
    assertFalse(body.contains("$2a$"));
    assertFalse(body.toLowerCase().contains("password"));
    assertFalse(body.toLowerCase().contains("token"));
  }
}
