package com.timeflow.entity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity @Table(name = "users")
public class AppUser {
  @Id @GeneratedValue(strategy = GenerationType.UUID) public UUID id;
  @Column(nullable=false, unique=true, length=254) public String email;
  @Column(nullable=false, unique=true, length=64) public String username;
  @Column(name="password_hash", nullable=false) public String passwordHash;
  @Column(name="created_at", nullable=false) public Instant createdAt = Instant.now();
  // TIMEFLOW-FIX-30 Stage 2 (Admin User Management). Deliberately no stored "status" column:
  // ACTIVE / TEMPORARILY_BANNED / DISABLED is always derived from these two fields (see
  // isBlocked/effectiveStatus below), the same way this project already avoids storing a
  // continuously-changing "account age" - a stored status would either need a background job to
  // flip TEMPORARILY_BANNED back to ACTIVE at ban expiry, or could drift out of sync with
  // bannedUntil; computing it on read has neither problem.
  @Column(nullable=false) public boolean disabled = false;
  @Column(name="banned_until") public Instant bannedUntil;
  @Column(name="last_login_at") public Instant lastLoginAt;
  // TIMEFLOW-FIX-30 Stage 3 (Public Demo Mode). A demo session is a real row in this same table
  // rather than a second, parallel user/data model: every existing repository query is already
  // scoped by user_id, so a demo row gets full data isolation, ownership checks, and JWT
  // authentication for free, with no second authorization architecture. isDemo defaults false
  // (NOT NULL), so every pre-Stage-3 row - and every ordinary signup from now on - is
  // unambiguously "not a demo account". demoExpiresAt is the fixed 2-hour maximum lifetime set
  // once at creation (see DemoSessionPolicy#MAX_LIFETIME); demoLastActivityAt is bumped on every
  // authenticated request the session makes (JwtAuthenticationFilter) and drives the 30-minute
  // inactivity timeout (DemoSessionPolicy#INACTIVITY_TIMEOUT). Both are null for every non-demo
  // account. Expiry itself is evaluated by DemoSessionPolicy, not here, so this class - and its
  // existing tests - are otherwise untouched by this stage.
  @Column(name="is_demo", nullable=false) public boolean isDemo = false;
  @Column(name="demo_expires_at") public Instant demoExpiresAt;
  @Column(name="demo_last_activity_at") public Instant demoLastActivityAt;
  // TIMEFLOW-FIX-30 Stage 10 (Admin Settings): the inactivity timeout, in minutes, this demo session was GIVEN
  // when it was created, taken from the admin settings of that moment. Stored on the session so that changing the
  // setting later only affects sessions created afterwards, never ones that already exist. Null for every non-demo
  // account and for every demo session that predates Stage 10, which then use the original 30-minute default
  // (DemoSessionPolicy#INACTIVITY_TIMEOUT). Read only through DemoSessionPolicy#inactivityTimeout.
  @Column(name="demo_inactivity_timeout_minutes") public Integer demoInactivityTimeoutMinutes;
  // Phase 4: OTP Authentication and Email Verification. Default true so pre-Phase-4 users remain verified.
  @Column(name="email_verified", nullable=false) public boolean emailVerified = true;
  protected AppUser() {}
  public AppUser(String email, String username, String passwordHash) { this.email=email; this.username=username; this.passwordHash=passwordHash; this.emailVerified=true; }
  public AppUser(String email, String username, String passwordHash, boolean emailVerified) { this.email=email; this.username=username; this.passwordHash=passwordHash; this.emailVerified=emailVerified; }

  /**
   * True when this account cannot currently authenticate or use authenticated endpoints:
   * disabled, or temporarily banned with a ban that has not yet expired. Checked both at login
   * (AuthController) and on every already-authenticated request (JwtAuthenticationFilter), so a
   * ban/disable takes effect immediately, not just for a future login attempt.
   *
   * <p>A ban whose bannedUntil has passed returns false here without anything having to clear
   * that field - see the class-level comment: TEMPORARILY_BANNED -&gt; ACTIVE happens automatically
   * just by time passing, never by a scheduled job or an admin action.
   */
  public boolean isBlocked(Instant now) {
    return disabled || (bannedUntil != null && bannedUntil.isAfter(now));
  }

  /** The current account status as Admin User Management displays it. */
  public String effectiveStatus(Instant now) {
    if (disabled) return "DISABLED";
    if (bannedUntil != null && bannedUntil.isAfter(now)) return "TEMPORARILY_BANNED";
    return "ACTIVE";
  }
}
