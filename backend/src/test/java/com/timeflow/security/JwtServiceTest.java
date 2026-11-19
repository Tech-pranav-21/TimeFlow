package com.timeflow.security;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JwtServiceTest {
  @Test
  void issuedTokenResolvesItsAuthenticatedUser() {
    JwtService jwt = new JwtService("test-secret-that-is-at-least-thirty-two-bytes-long", 60);
    UUID userId = UUID.randomUUID();
    assertEquals(userId, jwt.userId(jwt.issue(userId)));
  }

  @Test
  void missingOrShortSecretFailsFast() {
    assertThrows(IllegalArgumentException.class, () -> new JwtService("", 60));
    assertThrows(IllegalArgumentException.class, () -> new JwtService("too-short", 60));
  }

  @Test
  void issuedTokenCarries48HourExpiration() {
    JwtService jwt = new JwtService("test-secret-that-is-at-least-thirty-two-bytes-long", 2880);
    UUID userId = UUID.randomUUID();
    String token = jwt.issue(userId);

    var claims = io.jsonwebtoken.Jwts.parser()
        .verifyWith(jwt.signingKey())
        .build()
        .parseSignedClaims(token)
        .getPayload();

    long lifetimeMillis = claims.getExpiration().getTime() - claims.getIssuedAt().getTime();
    assertEquals(java.time.Duration.ofHours(48).toMillis(), lifetimeMillis);
  }

  @Test
  void expiredTokenThrowsExceptionOnVerification() {
    JwtService jwt = new JwtService("test-secret-that-is-at-least-thirty-two-bytes-long", -1);
    UUID userId = UUID.randomUUID();
    String token = jwt.issue(userId);
    assertThrows(RuntimeException.class, () -> jwt.userId(token));
  }
}
