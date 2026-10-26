package com.timeflow.controller;

import com.timeflow.demo.DemoDataSeeder;
import com.timeflow.entity.AppUser;
import com.timeflow.security.JwtService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * TIMEFLOW-FIX-30 Stage 3: the public "Try Demo" entry point.
 *
 * <p>{@code POST /api/demo/start} is the only route here, and it is deliberately
 * {@code permitAll} (see {@code SecurityConfig}) - no email, password, signup, OAuth, or
 * pre-shared demo credentials of any kind. It creates one freshly-isolated demo session (see
 * {@link DemoDataSeeder}) and issues it a completely ordinary user JWT via the exact same
 * {@link JwtService} normal login/signup use - so a demo session is authenticated, authorized,
 * and rate-limited by exactly the same mechanism as any other account, with no second
 * authentication architecture. That JWT carries only the demo user's own UUID subject, so it is
 * already rejected by the separate {@code /api/admin/**} filter chain (see
 * {@code AdminSecurityConfig}) exactly like any other normal-user token - a demo session can
 * never reach an admin API or become an administrator.
 */
@RestController
@RequestMapping("/api/demo")
public class DemoController {

    private final DemoDataSeeder seeder;
    private final JwtService jwt;

    public DemoController(DemoDataSeeder seeder, JwtService jwt) {
        this.seeder = seeder;
        this.jwt = jwt;
    }

    @PostMapping("/start")
    ResponseEntity<?> start() {
        AppUser demoUser = seeder.createDemoSession();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Map.of("user", AuthController.user(demoUser), "token", jwt.issue(demoUser.id)));
    }
}
