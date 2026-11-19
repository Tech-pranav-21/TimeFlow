package com.timeflow.security;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class AdminJwtServiceTest {

  private static AdminJwtService service(long userExpiryMins, long adminExpiryMins) {
    JwtService userJwt = new JwtService("test-secret-that-is-at-least-thirty-two-bytes-long", userExpiryMins);
    return new AdminJwtService(userJwt, adminExpiryMins);
  }

  @Test
  void issuedAdminTokenVerifiesAsAdmin() {
    AdminJwtService admin = service(60, 60);
    assertTrue(admin.isValidAdminToken(admin.issue()));
  }

  @Test
  void adminTokenIsNotAUserId() {
    // AdminJwtService's subject ("admin") is not a UUID, so JwtService#userId - the method the
    // normal-user filter relies on - must reject an admin token rather than resolve it to some
    // user. This is the mechanism that keeps an admin token from ever authenticating as a user.
    JwtService userJwt = new JwtService("test-secret-that-is-at-least-thirty-two-bytes-long", 60);
    AdminJwtService admin = new AdminJwtService(userJwt, 60);
    String adminToken = admin.issue();
    assertThrows(IllegalArgumentException.class, () -> userJwt.userId(adminToken));
  }

  @Test
  void normalUserTokenIsNotAValidAdminToken() {
    // A normal user's own, validly-signed JWT has no "role":"ADMIN" claim, so it must not pass
    // AdminJwtService's check - this is what stops an authenticated normal user from reaching
    // an admin-only endpoint just by presenting their own token.
    JwtService userJwt = new JwtService("test-secret-that-is-at-least-thirty-two-bytes-long", 60);
    AdminJwtService admin = new AdminJwtService(userJwt, 60);
    String userToken = userJwt.issue(java.util.UUID.randomUUID());
    assertFalse(admin.isValidAdminToken(userToken));
  }

  @Test
  void adminTokenSignedWithADifferentKeyIsRejected() {
    AdminJwtService admin = service(60, 60);
    JwtService otherUserJwt = new JwtService("a-completely-different-jwt-secret-0123456789AB", 60);
    AdminJwtService otherAdmin = new AdminJwtService(otherUserJwt, 60);
    String tokenFromOtherKey = otherAdmin.issue();
    assertThrows(RuntimeException.class, () -> admin.isValidAdminToken(tokenFromOtherKey));
  }

  @Test
  void expiredAdminTokenIsRejected() {
    AdminJwtService admin = service(60, -1);
    String expiredToken = admin.issue();
    assertThrows(RuntimeException.class, () -> admin.isValidAdminToken(expiredToken));
  }

  @Test
  void issuedAdminTokenCarries8HourExpiration() {
    JwtService userJwt = new JwtService("test-secret-that-is-at-least-thirty-two-bytes-long", 2880);
    AdminJwtService admin = new AdminJwtService(userJwt, 480);
    String token = admin.issue();

    var claims = io.jsonwebtoken.Jwts.parser()
        .verifyWith(userJwt.signingKey())
        .build()
        .parseSignedClaims(token)
        .getPayload();

    long lifetimeMillis = claims.getExpiration().getTime() - claims.getIssuedAt().getTime();
    assertEquals(java.time.Duration.ofHours(8).toMillis(), lifetimeMillis);
  }
}
