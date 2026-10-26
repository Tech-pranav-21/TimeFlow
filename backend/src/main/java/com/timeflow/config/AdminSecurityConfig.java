package com.timeflow.config;

import com.timeflow.security.AdminJwtAuthenticationFilter;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtAuthenticationFilter;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * TIMEFLOW-FIX-30 Stage 1: a second, independent Spring Security filter chain scoped to
 * {@code /api/admin/**} via {@link HttpSecurity#securityMatcher}.
 *
 * <p>This is deliberately a second {@link SecurityFilterChain} rather than a change to the
 * existing one in {@link SecurityConfig}: a request outside {@code /api/admin/**} never enters
 * this chain at all and falls straight through, unmodified, to {@link SecurityConfig}'s chain -
 * so the existing normal-user login/JWT flow keeps working exactly as it did before this file
 * existed. The only edit made to {@link SecurityConfig} for this is giving its chain bean an
 * explicit {@code @Order}, required once a second {@code SecurityFilterChain} bean exists so
 * Spring Security knows which one to try first.
 *
 * <p>Authorization here is deny-by-default: only {@code POST /api/admin/auth/login} is
 * {@code permitAll}; every other {@code /api/admin/**} request requires {@code ROLE_ADMIN},
 * which only {@link AdminJwtAuthenticationFilter} (backed by {@link AdminJwtService}) can grant.
 * A normal authenticated user's own JWT is never accepted on this chain, so an authenticated
 * normal user cannot reach an admin-only endpoint simply by calling it - the backend, not the
 * frontend, is what decides this.
 */
@Configuration
public class AdminSecurityConfig {

  @Bean
  AdminJwtAuthenticationFilter adminJwtAuthenticationFilter(AdminJwtService adminJwt) {
    return new AdminJwtAuthenticationFilter(adminJwt);
  }

  /**
   * Root cause of the normal-user 403 (TIMEFLOW-FIX-30 Stage 2 fix, round 2): {@link
   * AdminJwtAuthenticationFilter} is a plain {@code @Bean} of type {@code jakarta.servlet.Filter},
   * so - exactly like {@link JwtAuthenticationFilter} before the fix in {@link SecurityConfig} -
   * Spring Boot's servlet-filter auto-registration (which scans for any bean of that type) finds
   * it too, in addition to the one place it is meant to run: inside {@link #adminFilterChain},
   * scoped to {@code /api/admin/**} via {@code securityMatcher}. That scoping is a property of
   * the {@code SecurityFilterChain}, not of the filter bean itself, so the auto-registered copy
   * runs globally, on every request, with no path restriction at all.
   * <p>
   * Unlike {@link JwtAuthenticationFilter}, this filter has no {@code shouldNotFilter} guard -
   * it was never meant to need one, since it is only ever supposed to run on the admin chain -
   * so its auto-registered copy executes on every normal-user request too, always after the
   * main {@code springSecurityFilterChain} (a plain {@code @Bean} filter with no explicit
   * {@code Ordered} position defaults to {@code Ordered.LOWEST_PRECEDENCE}, i.e. last, while
   * Spring Security's own filter registers itself far earlier). By the time it runs, the real
   * chain has already authenticated the normal user's {@code AppUser} and passed {@code
   * .anyRequest().authenticated()} - but this stray copy sees the same bearer token, finds it is
   * not a valid admin token, and calls {@code SecurityContextHolder.clearContext()}: exactly the
   * "not admin, stay unauthenticated" behavior it is supposed to have, just applied to a request
   * it was never supposed to see. That wipes the SecurityContext moments before the controller
   * reads it via {@code @AuthenticationPrincipal}, so {@code AppUser u} arrives {@code null} and
   * {@code ApiSupport.me(u)} throws {@code AccessDeniedException} - which {@code
   * ApiExceptionHandler} maps to 403, not 401, because that exception is resolved by Spring MVC
   * inside the dispatch itself and never reaches Spring Security's {@code
   * ExceptionTranslationFilter} to be reinterpreted as "needs authentication".
   * <p>
   * Same standard fix as {@link SecurityConfig#jwtAuthenticationFilterRegistration}: keep the
   * single {@code @Bean} above (nothing about it changes) but wrap it in a disabled {@link
   * FilterRegistrationBean} so Spring Boot's auto-registration sees the bean already claimed and
   * does not also register it bare. The filter now runs exactly once, only where {@link
   * #adminFilterChain} places it.
   */
  @Bean
  FilterRegistrationBean<AdminJwtAuthenticationFilter> adminJwtAuthenticationFilterRegistration(AdminJwtAuthenticationFilter adminJwt) {
    FilterRegistrationBean<AdminJwtAuthenticationFilter> registration = new FilterRegistrationBean<>(adminJwt);
    registration.setEnabled(false);
    return registration;
  }

  @Bean
  @Order(1)
  SecurityFilterChain adminFilterChain(HttpSecurity http, AdminJwtAuthenticationFilter adminJwt, AuthenticationEntryPoint entryPoint) throws Exception {
    return http.securityMatcher("/api/admin/**")
        .csrf(c -> c.disable())
        .cors(c -> {})
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint))
        .authorizeHttpRequests(a -> a
            .requestMatchers("/api/admin/auth/login").permitAll()
            .anyRequest().hasRole("ADMIN"))
        .addFilterBefore(adminJwt, UsernamePasswordAuthenticationFilter.class)
        .build();
  }
}
