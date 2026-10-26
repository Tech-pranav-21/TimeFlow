# TimeFlow Security Policy & Hardening Guide

This document outlines the security architecture, credential protections, authentication mechanisms, and production hardening procedures for TimeFlow.

---

## 1. Environment & Credential Protections

### 1.1 Local `.env` File Exclusion
- Local `.env` files are strictly excluded from source control.
- **Root `.gitignore`** explicitly excludes:
  ```gitignore
  .env
  .env.local
  .env.*.local
  !.env.example
  ```
- **Backend `.gitignore`** additionally confirms:
  ```gitignore
  .env
  ```
- Before committing, always verify with `git check-ignore backend/.env`.

### 1.2 Secret Management in Cloud Environments
- In cloud platforms (Render, Vercel), secrets are injected directly into process environment variables.
- Secrets are never written to disk, included in container layers, or printed to build logs.
- Spring Boot's `loadLocalDotenv()` only applies values when they are not already defined by the host environment (`System.getenv(key) == null`).

---

## 2. JWT Configuration & Token Lifecycle

### 2.1 Cryptographic Key Strength
- TimeFlow uses HMAC-SHA algorithms via JJWT (`io.jsonwebtoken`).
- In `JwtService.java`, the signing key is derived directly from `TIMEFLOW_JWT_SECRET`.
- **Fail-Fast Defense**: If `TIMEFLOW_JWT_SECRET` is missing, empty, or shorter than 32 UTF-8 bytes (256 bits), the application refuses to start with an `IllegalArgumentException`.

### 2.2 Token Expiry & Isolation
- **User Tokens**:
  - Subject: User UUID (`java.util.UUID`).
  - Default expiration: 1,440 minutes (24 hours), configurable via `JWT_EXPIRY_MINUTES`.
  - Rejection on Admin Chain: The Admin security filter chain inspects token claims and rejects any token lacking `role: ADMIN`.
- **Administrator Tokens**:
  - Subject: Literal string `"admin"` (non-UUID).
  - Claims: `role: "ADMIN"`.
  - Shorter expiration: 480 minutes (8 hours), configurable via `ADMIN_JWT_EXPIRY_MINUTES`.
  - Rejection on User Chain: The user filter chain attempts to parse the subject as a UUID (`UUID.fromString()`), causing admin tokens to fail fast on user routes.

---

## 3. Administrator Authentication Architecture

TimeFlow implements a zero-trust administrator authentication pipeline:
1. **No Database Presence**:
   - There is no admin user row in the `users` table.
   - There is no registration endpoint (`/api/admin/auth/signup` does not exist).
   - An administrator account exists solely through backend environment variables:
     - `ADMIN_EMAIL`
     - `ADMIN_PASSWORD_HASH`
2. **BCrypt Hash Enforcement**:
   - `ADMIN_PASSWORD_HASH` must be an offline-generated BCrypt hash (e.g., rounds = 12).
   - Plaintext passwords are never accepted.
3. **Fail-Closed Default**:
   - If `ADMIN_EMAIL` or `ADMIN_PASSWORD_HASH` is left blank, admin sign-in is disabled outright.
   - Any attempt to access `/api/admin/auth/login` returns a generic `400 {"error": "Invalid administrator credentials"}` indistinguishable from a wrong password.
4. **Independent Security Filter Chain**:
   - Scoped strictly to `/api/admin/**` (`AdminSecurityConfig`, `@Order(1)`).
   - Deny-by-default on all endpoints other than login.

---

## 4. Database Security & Tenant Isolation

1. **SSL/TLS Encryption**:
   - Remote database connections to Supabase must enforce SSL transport via `?sslmode=require` in `DATABASE_URL`.
2. **Row-Level Tenant Isolation**:
   - Every domain query in repositories includes `WHERE user_id = :userId`.
   - Access attempts to records owned by another user return `404 Not Found` (deliberately disguising whether the ID exists).
3. **Foreign Key Cascade & Orphan Protection**:
   - Deleting a user cascades (`ON DELETE CASCADE`) to all personal data.
   - Deleting a referenced parent (such as a Category or Task) sets the foreign key to `NULL` (`ON DELETE SET NULL`) to prevent orphan dangling pointers.
4. **SQL Injection Prevention**:
   - All persistence queries utilize parameterized JPA repository queries or `NamedParameterJdbcTemplate` with typed bind parameters.
   - Dynamic raw SQL concatenation is strictly prohibited.

---

## 5. Rate Limiting & Denial-of-Service Defense

TimeFlow protects its public authentication routes via a database-backed fixed-window rate limiter (`JdbcRateLimitStore`):

| Target Endpoint | Allowed Attempts | Window | Failure Action |
|---|---|---|---|
| `POST /api/auth/login` | 5 failed attempts | 15 minutes | HTTP 429 (`Retry-After` header) |
| `POST /api/admin/auth/login` | 5 failed attempts | 24 hours | HTTP 429 (`Retry-After` header) |
| `POST /api/auth/signup` | 5 attempts | 1 hour | HTTP 429 (`Retry-After` header) |
| `POST /api/demo/start` | 10 session creations | 1 hour | HTTP 429 (`Retry-After` header) |

### Key Defense Features:
- **Atomicity (Reserve-then-Refund)**:
  Uses PostgreSQL `INSERT ... ON CONFLICT (bucket, client_key) DO UPDATE` to lock the counter row atomically.
  - Successful logins refund the reserved slot.
  - Failed logins consume the quota.
- **Account Enumeration Immunity**:
  Rate limits are keyed strictly by **client IP address**, never by username or email. An attacker cannot rotate usernames to bypass limits.
- **Reverse Proxy Protection (`TIMEFLOW_TRUSTED_PROXY_HOPS`)**:
  Prevents spoofing of `X-Forwarded-For` by reading only the trusted hop position from the right.

---

## 6. CORS Policy & Web Protections

1. **Explicit Origin Allowlist**:
   - Configured via `CORS_ALLOWED_ORIGINS`.
   - Wildcards (`*`) are explicitly rejected at startup by `SecurityConfig.parseOrigins()`.
2. **Allowed Methods & Headers**:
   - Methods: `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS`.
   - Headers: `Authorization`, `Content-Type`.
   - Credentials: `allowCredentials(true)`.
3. **Stateless Session Management**:
   - `SessionCreationPolicy.STATELESS` ensures Spring Security creates no server-side HTTP sessions.
4. **Error Sanitization**:
   - `ApiExceptionHandler` prevents technical details, Java exception class names, or SQL statements from leaking in HTTP response bodies.

---

## 7. Production Pre-Launch Security Checklist

Before releasing TimeFlow to a public audience, verify:

- [ ] `TIMEFLOW_JWT_SECRET` is generated using a cryptographically secure random generator (>= 32 bytes).
- [ ] `ADMIN_PASSWORD_HASH` is a high-cost BCrypt hash (cost factor >= 12).
- [ ] `ALLOW_DEMO_LOGIN` and `VITE_ENABLE_DEMO_LOGIN` are set to `false`.
- [ ] `DATABASE_URL` specifies `?sslmode=require`.
- [ ] `CORS_ALLOWED_ORIGINS` contains only your production frontend domain (no `localhost` or wildcards).
- [ ] `TIMEFLOW_TRUSTED_PROXY_HOPS` is configured according to your reverse proxy setup (e.g. `3` on Render).
- [ ] `backend/.env` is verified as uncommitted via `git status`.
