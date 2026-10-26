package com.timeflow.security;
import io.jsonwebtoken.*; import io.jsonwebtoken.security.Keys; import org.springframework.beans.factory.annotation.Value; import org.springframework.stereotype.Service; import javax.crypto.SecretKey; import java.nio.charset.StandardCharsets; import java.time.*; import java.util.*;
@Service public class JwtService { private final SecretKey key; private final Duration expiry; public JwtService(@Value("${app.jwt.secret}") String secret,@Value("${app.jwt.expiry-minutes}") long mins){ if(secret.getBytes(StandardCharsets.UTF_8).length<32) throw new IllegalArgumentException("TIMEFLOW_JWT_SECRET is not set (or is too short): set it to a random secret of at least 32 bytes before starting the app."); key=Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)); expiry=Duration.ofMinutes(mins); } public String issue(UUID id){Instant now=Instant.now();return Jwts.builder().subject(id.toString()).issuedAt(Date.from(now)).expiration(Date.from(now.plus(expiry))).signWith(key).compact();} public UUID userId(String token){return UUID.fromString(Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload().getSubject());}
  // Package-private on purpose: lets AdminJwtService (TIMEFLOW-FIX-30 Stage 1) sign/verify
  // the separate administrator token with the exact same key - so TIMEFLOW_JWT_SECRET is
  // still the single secret that must be configured and rotated - without widening this
  // key's visibility outside com.timeflow.security, and without touching the normal-user
  // issue()/userId() methods or this constructor's signature at all.
  SecretKey signingKey(){return key;}
}
