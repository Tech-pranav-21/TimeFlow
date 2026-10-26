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
}
