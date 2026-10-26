package com.timeflow.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Authenticates the {@code /api/admin/**} filter chain (see AdminSecurityConfig) from the
 * administrator JWT only. Deliberately not a {@code @Component}: it is registered as a
 * {@code @Bean} inside {@code AdminSecurityConfig} instead, so it is only ever wired into that
 * one filter chain and is never auto-detected by a {@code @WebMvcTest} slice that does not
 * import that configuration - the normal-user {@link JwtAuthenticationFilter} (a
 * {@code @Component}) and its existing tests are completely unaffected by this class existing.
 *
 * <p>Mirrors {@link JwtAuthenticationFilter}'s shape (read the bearer token, resolve it, set or
 * clear the security context) but resolves it against {@link AdminJwtService} instead, and
 * grants {@code ROLE_ADMIN} to a distinct {@link AdminPrincipal} rather than an {@code AppUser}.
 */
public class AdminJwtAuthenticationFilter extends OncePerRequestFilter {

  private final AdminJwtService adminJwt;

  public AdminJwtAuthenticationFilter(AdminJwtService adminJwt) {
    this.adminJwt = adminJwt;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
    String h = req.getHeader("Authorization");
    if (h != null && h.startsWith("Bearer ")) {
      try {
        if (adminJwt.isValidAdminToken(h.substring(7))) {
          var auth = new UsernamePasswordAuthenticationToken(AdminPrincipal.INSTANCE, null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
          SecurityContextHolder.getContext().setAuthentication(auth);
        } else {
          // Well-formed token, but not an admin token (e.g. a normal user's own JWT) - stays
          // unauthenticated on this chain, same as a missing token: 401 downstream, never a
          // ClassCastException from some other controller expecting an AppUser principal.
          SecurityContextHolder.clearContext();
        }
      } catch (RuntimeException invalidToken) {
        // Malformed / badly signed / expired token: stays unauthenticated, 401 downstream.
        // Deliberately not logged - the exception text can quote token fragments.
        SecurityContextHolder.clearContext();
      }
    }
    chain.doFilter(req, res);
  }
}
