package com.timeflow.config;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class SecurityConfigCorsTest {
    @Test
    void localhostDevOriginsAreAllowed() {
        assertEquals(
                java.util.List.of("http://localhost:5173", "http://localhost:3000"),
                SecurityConfig.parseOrigins("http://localhost:5173,http://localhost:3000")
        );
    }

    @Test
    void productionOriginIsAccepted() {
        assertEquals(java.util.List.of("https://app.example.com"), SecurityConfig.parseOrigins("https://app.example.com"));
    }

    @Test
    void wildcardAndBlankAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> SecurityConfig.parseOrigins("*"));
        assertThrows(IllegalArgumentException.class, () -> SecurityConfig.parseOrigins(""));
        assertThrows(IllegalArgumentException.class, () -> SecurityConfig.parseOrigins(" * "));
    }
}
