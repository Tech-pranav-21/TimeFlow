package com.timeflow.security;

import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.*;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

    final JwtService jwt;
    final UserRepository users;

    public JwtAuthenticationFilter(JwtService j, UserRepository u) {
        jwt = j;
        users = u;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        if (path == null || path.isEmpty()) {
            path = request.getRequestURI();
        }
        return path != null && (path.equals("/api/admin") || path.startsWith("/api/admin/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        String h = req.getHeader("Authorization");
        if (h != null && h.startsWith("Bearer ")) {
            UUID userId = null;
            try {
                userId = jwt.userId(h.substring(7));
            } catch (RuntimeException invalidToken) {
                // Malformed / badly signed / expired token (or a subject that is not a UUID):
                // the request simply stays unauthenticated and is answered 401 downstream.
                // Deliberately not logged - the exception text can quote token fragments.
                SecurityContextHolder.clearContext();
            }
            if (userId != null) {
                Optional<AppUser> user;
                try {
                    user = users.findById(userId);
                } catch (RuntimeException e) {
                    // Issue 25: this is an infrastructure failure (e.g. the database is down),
                    // not a bad credential. It used to be swallowed together with invalid-token
                    // errors, which answered 401 - and the frontend's fetchApi clears the stored
                    // session on any 401, so a database blip signed every user out. Answer 500
                    // instead, in the app's normal {"error": ...} shape. This runs in a servlet
                    // filter, i.e. before/outside ApiExceptionHandler, so the response is
                    // written here; the full exception is logged server-side only.
                    SecurityContextHolder.clearContext();
                    log.error("Could not load the user for a validly signed token; responding with HTTP 500", e);
                    res.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
                    res.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    res.getWriter().write("{\"error\":\"Unexpected server error\"}");
                    return;
                }
                java.time.Instant now = java.time.Instant.now();
                if (user.isPresent() && !user.get().isBlocked(now)) {
                    AppUser appUser = user.get();
                    // TIMEFLOW-FIX-30 Stage 3: a demo session's token is a completely ordinary
                    // user JWT (see DemoController) - this is the one place that enforces its
                    // extra, demo-only expiration rules (com.timeflow.demo.DemoSessionPolicy), so
                    // every other check above/below (isBlocked, deleted-user, infra failure) is
                    // unchanged and applies to a demo account exactly like any other. For a
                    // non-demo account (appUser.isDemo is false by default) neither branch below
                    // ever runs, so this stage changes nothing about existing behavior.
                    if (appUser.isDemo && com.timeflow.demo.DemoSessionPolicy.isExpired(appUser, now)) {
                        // Responds directly (bypassing AuthenticationEntryPoint's fixed
                        // "Authentication required" message) so the frontend can tell a demo
                        // session expiring apart from any other 401 and offer a fresh one.
                        SecurityContextHolder.clearContext();
                        res.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
                        res.getWriter().write("{\"error\":\"Your demo session has expired. Please start a new demo.\"}");
                        return;
                    }
                    if (appUser.isDemo) {
                        // Any authenticated request counts as activity - resets the 30-minute
                        // inactivity window without touching the fixed 2-hour maximum lifetime.
                        appUser.demoLastActivityAt = now;
                        users.save(appUser);
                    }
                    var auth = new UsernamePasswordAuthenticationToken(appUser, null, List.of(new SimpleGrantedAuthority("ROLE_USER")));
                    SecurityContextHolder.getContext().setAuthentication(auth);
                } else {
                    // Token is valid but either the user no longer exists (e.g. deleted account)
                    // or the account is currently blocked (TIMEFLOW-FIX-30 Stage 2: temporarily
                    // banned with a ban that has not yet expired, or disabled by an admin) -> 401.
                    // This is what makes a ban/disable take effect immediately for an existing
                    // session, not just for a future login attempt: the very next authenticated
                    // request this user makes is rejected the same way a deleted account already
                    // was, and the frontend's existing 401 handling (see api.ts) signs them out.
                    SecurityContextHolder.clearContext();
                }
            }
        }
        chain.doFilter(req, res);
    }
}
