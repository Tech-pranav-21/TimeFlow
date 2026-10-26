package com.timeflow.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

/**
 * Issues and verifies the administrator JWT (TIMEFLOW-FIX-30 Stage 1).
 *
 * <p>Signed with the exact same key as the normal-user token ({@link JwtService#signingKey()}),
 * so TIMEFLOW_JWT_SECRET remains the one secret that has to be configured and rotated - but
 * the token shape is deliberately different from a normal-user token: a fixed, non-UUID
 * subject ({@value #SUBJECT}) plus a {@value #ROLE_CLAIM} claim of {@value #ROLE_VALUE}.
 *
 * <p>That difference is what keeps the two token types from being confused with each other:
 * <ul>
 *   <li>An admin token presented to the normal-user filter chain fails there - {@link
 *       JwtService#userId(String)} parses the subject as a {@code UUID}, and {@value #SUBJECT}
 *       is not one - so it is treated as any other invalid token (401), never as a user.</li>
 *   <li>A normal-user token presented to the {@code /api/admin/**} chain fails {@link
 *       #isValidAdminToken(String)} below (no {@value #ROLE_CLAIM} claim), so an authenticated
 *       normal user cannot reach an admin-only endpoint just by calling it with their own,
 *       validly-signed token.</li>
 * </ul>
 */
@Service
public class AdminJwtService {
  static final String SUBJECT = "admin";
  static final String ROLE_CLAIM = "role";
  static final String ROLE_VALUE = "ADMIN";

  private final SecretKey key;
  private final Duration expiry;

  public AdminJwtService(JwtService userJwtService, @Value("${app.admin.jwt.expiry-minutes:480}") long expiryMinutes) {
    this.key = userJwtService.signingKey();
    this.expiry = Duration.ofMinutes(expiryMinutes);
  }

  public String issue() {
    Instant now = Instant.now();
    return Jwts.builder()
        .subject(SUBJECT)
        .claim(ROLE_CLAIM, ROLE_VALUE)
        .issuedAt(Date.from(now))
        .expiration(Date.from(now.plus(expiry)))
        .signWith(key)
        .compact();
  }

  /**
   * True only for a validly signed, unexpired token that carries the admin subject and role
   * claim. Throws the same JJWT runtime exceptions as {@link JwtService#userId(String)} for a
   * malformed, badly signed or expired token - callers treat that the same way the normal
   * filter does: not admin, stay unauthenticated. A well-formed but non-admin token (e.g. a
   * normal-user token, which has no {@value #ROLE_CLAIM} claim) parses successfully and simply
   * returns {@code false}, rather than throwing.
   */
  public boolean isValidAdminToken(String token) {
    Claims claims = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
    return SUBJECT.equals(claims.getSubject()) && ROLE_VALUE.equals(claims.get(ROLE_CLAIM, String.class));
  }
}
