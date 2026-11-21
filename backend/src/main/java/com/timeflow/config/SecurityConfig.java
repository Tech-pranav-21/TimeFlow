package com.timeflow.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.security.JwtAuthenticationFilter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.*;

import java.util.*;

@Configuration
public class SecurityConfig {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * Without this bean, Spring Security has no formLogin()/httpBasic() registered,
     * so it falls back to Http403ForbiddenEntryPoint for every unauthenticated
     * request to a protected endpoint - a bare 403 with no body, indistinguishable
     * from a genuine authorization (AccessDeniedException / ApiExceptionHandler)
     * failure. That is what let an expired/invalid/missing JWT surface as 403
     * instead of 401, which the frontend's fetchApi (api.ts) does not treat as an
     * auth-expiry event, so it never cleared the stale local session (Issue 18).
     * This restores the standard 401 for "not authenticated" while leaving
     * "authenticated but forbidden" (ApiExceptionHandler's AccessDeniedException
     * handler, unaffected by this bean) at 403, using the same {"error": "..."}
     * JSON shape as the rest of the API rather than a second, incompatible format.
     */
    @Bean
    AuthenticationEntryPoint authenticationEntryPoint(ObjectMapper mapper) {
        return (request, response, authException) -> {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(mapper.writeValueAsString(Map.of("error", "Authentication required")));
        };
    }

    /**
     * TIMEFLOW-FIX-30 Stage 2 fix (normal-user 403 after Stage 2 Admin User Management):
     * {@link JwtAuthenticationFilter} is a {@code @Component} - deliberately, so this class and
     * every {@code @WebMvcTest} slice can get it autowired/auto-detected without importing it -
     * which means Spring Boot's own servlet-filter auto-registration (which scans for any bean
     * of type {@code jakarta.servlet.Filter}, exactly the mechanism {@code FilterRegistrationBean}
     * itself is built on) finds that same bean too, in addition to the one place it is meant to
     * run: inside the chain below, added via {@code addFilterBefore}. That gave the filter two
     * registrations sharing one instance. Because it extends {@code OncePerRequestFilter},
     * whichever registration executes first marks the request "already filtered"; Spring
     * Security's own {@code SecurityContextHolderFilter} then (re)installs the security context
     * as the request enters the chain below, and the filter's second, now-skipped invocation
     * never gets to authenticate it - so a normal user's own token stopped reaching the
     * controller as an authenticated {@code AppUser} (401/403 instead), while never running
     * twice for the tests/paths where the first pass happened to already do the job.
     * <p>
     * The standard fix is to keep the single {@code @Component} bean (nothing above changes) but
     * wrap it in a {@link FilterRegistrationBean} and disable that registration: Spring Boot's
     * auto-registration sees the bean already claimed by an explicit (if disabled)
     * {@code FilterRegistrationBean} and does not also register it bare, so the filter now runs
     * exactly once, only where {@link #filterChain} places it.
     */
    @Bean
    FilterRegistrationBean<JwtAuthenticationFilter> jwtAuthenticationFilterRegistration(JwtAuthenticationFilter jwt) {
        FilterRegistrationBean<JwtAuthenticationFilter> registration = new FilterRegistrationBean<>(jwt);
        registration.setEnabled(false);
        return registration;
    }

    // @Order(2): TIMEFLOW-FIX-30 Stage 1 adds a second SecurityFilterChain bean
    // (AdminSecurityConfig#adminFilterChain, @Order(1), matched to /api/admin/** only).
    // Spring Security requires an explicit order once more than one chain bean exists, so it
    // always tries the admin chain's securityMatcher first; every other request - i.e.
    // everything this chain has always handled - falls through to this one, unmodified.
    @Bean
    @Order(2)
    SecurityFilterChain filterChain(HttpSecurity http, JwtAuthenticationFilter jwt, AuthenticationEntryPoint entryPoint) throws Exception {
        return http.csrf(c -> c.disable()).cors(c -> {}).sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(e -> e.authenticationEntryPoint(entryPoint))
                // TIMEFLOW-FIX-30 Stage 3: POST /api/demo/start is the public "Try Demo" entry
                // point (DemoController) - no email/password/signup/OAuth, so it must be
                // reachable with no Authorization header at all, exactly like signup/login.
                .authorizeHttpRequests(a -> a.requestMatchers(
                        "/api/auth/signup",
                        "/api/auth/login",
                        "/api/auth/config",
                        "/api/auth/forgot-password",
                        "/api/auth/forgot-password/**",
                        "/api/auth/reset-password",
                        "/api/auth/register/**",
                        "/api/auth/check-username",
                        "/api/auth/verify-registration-otp",
                        "/api/health",
                        "/actuator/health",
                        "/api/demo/start",
                        "/api/feedback/public",
                        // TIMEFLOW Phase 6 Part 1: Internal scheduler trigger is invoked by external cron
                        // with Bearer SCHEDULER_SECRET_KEY, verified and rate-limited inside InternalSchedulerController
                        "/api/internal/scheduler/trigger"
                ).permitAll().anyRequest().authenticated())
                .addFilterBefore(jwt, UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(@Value("${app.cors.allowed-origins}") String origins) {
        CorsConfiguration c = new CorsConfiguration();
        c.setAllowedOrigins(parseOrigins(origins));
        c.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        c.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        c.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource s = new UrlBasedCorsConfigurationSource();
        s.registerCorsConfiguration("/api/**", c);
        return s;
    }

    static List<String> parseOrigins(String origins) {
        List<String> allowed = Arrays.stream((origins == null ? "" : origins).split(","))
                .map(String::trim)
                .filter(o -> !o.isEmpty())
                .toList();
        if (allowed.isEmpty() || allowed.contains("*")) {
            throw new IllegalArgumentException("CORS_ALLOWED_ORIGINS must list explicit origins; wildcard * is not allowed");
        }
        return allowed;
    }
}
