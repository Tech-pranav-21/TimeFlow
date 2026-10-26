package com.timeflow.security;

/**
 * Authenticated administrator identity for the {@code /api/admin/**} filter chain
 * (see AdminSecurityConfig, AdminJwtAuthenticationFilter).
 *
 * <p>TIMEFLOW-FIX-30 Stage 1 has exactly one administrator, configured entirely through
 * backend environment variables (ADMIN_EMAIL / ADMIN_PASSWORD_HASH - see AdminAuthController)
 * - there is no admin row in the {@code users} table, so this principal deliberately carries
 * no user data of its own, only the fact that the request's admin JWT was valid.
 *
 * <p>Kept as its own type (distinct from {@code AppUser}) so a later stage that adds a
 * database-backed, multi-administrator design can extend or replace what this principal
 * carries without disturbing the normal-user principal type or its controllers.
 */
public final class AdminPrincipal {
  public static final AdminPrincipal INSTANCE = new AdminPrincipal();

  private AdminPrincipal() {}
}
