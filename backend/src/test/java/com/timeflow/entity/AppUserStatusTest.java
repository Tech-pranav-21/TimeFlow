package com.timeflow.entity;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;

/** Pure unit tests for the account-status logic Stage 2 adds to AppUser - no Spring context. */
class AppUserStatusTest {

  private AppUser freshUser() {
    return new AppUser("user@example.com", "someuser", "hash");
  }

  @Test
  void freshlyCreatedUserIsActiveAndNotBlocked() {
    AppUser u = freshUser();
    Instant now = Instant.now();
    assertEquals("ACTIVE", u.effectiveStatus(now));
    assertFalse(u.isBlocked(now));
  }

  @Test
  void temporaryBanInTheFutureBlocksAndReportsBanned() {
    AppUser u = freshUser();
    Instant now = Instant.now();
    u.bannedUntil = now.plus(1, ChronoUnit.HOURS);
    assertTrue(u.isBlocked(now));
    assertEquals("TEMPORARILY_BANNED", u.effectiveStatus(now));
  }

  @Test
  void banThatHasAlreadyExpiredNoLongerBlocksAndReportsActive() {
    // This is the whole mechanism behind "a ban expires automatically, with no admin action and
    // no scheduled job": bannedUntil is left in place, but simply stops applying once it is in
    // the past.
    AppUser u = freshUser();
    Instant now = Instant.now();
    u.bannedUntil = now.minus(1, ChronoUnit.HOURS);
    assertFalse(u.isBlocked(now));
    assertEquals("ACTIVE", u.effectiveStatus(now));
  }

  @Test
  void banExpiringExactlyNowNoLongerBlocks() {
    AppUser u = freshUser();
    Instant now = Instant.now();
    u.bannedUntil = now;
    assertFalse(u.isBlocked(now));
    assertEquals("ACTIVE", u.effectiveStatus(now));
  }

  @Test
  void disabledUserBlocksRegardlessOfBanState() {
    AppUser u = freshUser();
    Instant now = Instant.now();
    u.disabled = true;
    assertTrue(u.isBlocked(now));
    assertEquals("DISABLED", u.effectiveStatus(now));
  }

  @Test
  void disabledTakesPrecedenceOverAnActiveBanInReportedStatus() {
    AppUser u = freshUser();
    Instant now = Instant.now();
    u.disabled = true;
    u.bannedUntil = now.plus(1, ChronoUnit.HOURS);
    assertEquals("DISABLED", u.effectiveStatus(now));
  }
}
