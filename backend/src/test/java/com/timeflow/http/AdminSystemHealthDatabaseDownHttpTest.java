package com.timeflow.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.timeflow.admin.SystemHealthService;
import com.timeflow.config.AdminSecurityConfig;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AdminSystemHealthController;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * TIMEFLOW-FIX-30 Stage 9: the whole web path with the REAL SystemHealthService and a database that fails the way a real
 * one does - a JDBC exception whose message is full of connection details. The administrator must get a normal 200
 * that says the database is down, never a 500, and nothing from that message may appear in the response.
 */
@WebMvcTest(controllers = {AdminSystemHealthController.class})
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class, SystemHealthService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=admin-health-down-http-test-jwt-secret-0123456789",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=admin@example.com",
        "app.health.database-timeout-ms=500",
        "app.health.database-slow-ms=250"
})
class AdminSystemHealthDatabaseDownHttpTest {

    private static final String PATH = "/api/admin/system-health";

    private static final String SECRET_MESSAGE =
            "Connection to db.internal.example:5432 refused. url=jdbc:postgresql://db.internal.example:5432/timeflow_prod "
                    + "user=timeflow_admin password=hunter2-super-secret";
    private static final List<String> SECRET_FRAGMENTS =
            List.of("db.internal", "5432", "jdbc", "timeflow_prod", "timeflow_admin", "hunter2", "password", "refused", "exception", "sqlstate");

    @Autowired
    MockMvc mvc;

    @Autowired
    AdminJwtService adminJwtService;

    @MockBean
    UserRepository users;

    @MockBean
    DataSource dataSource;

    private String adminAuth() {
        return "Bearer " + adminJwtService.issue();
    }

    @Test
    void aDatabaseThatRefusesConnectionsIsAnUnhealthyStatusNotAServerError() throws Exception {
        when(dataSource.getConnection()).thenThrow(new SQLException(SECRET_MESSAGE, "08001"));

        String body = mvc.perform(get(PATH).header("Authorization", adminAuth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.backend.status").value("UP"))
                .andExpect(jsonPath("$.database.status").value("DOWN"))
                .andExpect(jsonPath("$.database.reason").value("CHECK_FAILED"))
                .andReturn().getResponse().getContentAsString();

        String lower = body.toLowerCase();
        for (String fragment : SECRET_FRAGMENTS) {
            assertFalse(lower.contains(fragment.toLowerCase()), "response mentions '" + fragment + "': " + body);
        }
        JsonNode json = new ObjectMapper().readTree(body);
        assertEquals(new TreeSet<>(Set.of("status", "reason")), fieldNames(json.get("database")));
    }

    @Test
    void aConnectionThatDoesNotValidateIsReportedUnhealthyToo() throws Exception {
        Connection connection = mock(Connection.class);
        when(connection.isValid(org.mockito.ArgumentMatchers.anyInt())).thenReturn(false);
        when(dataSource.getConnection()).thenReturn(connection);

        mvc.perform(get(PATH).header("Authorization", adminAuth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DOWN"))
                .andExpect(jsonPath("$.database.reason").value("CHECK_FAILED"));
    }

    @Test
    void aWorkingDatabaseIsReportedHealthyWithAMeasuredResponseTime() throws Exception {
        Connection connection = mock(Connection.class);
        when(connection.isValid(org.mockito.ArgumentMatchers.anyInt())).thenReturn(true);
        when(dataSource.getConnection()).thenReturn(connection);

        mvc.perform(get(PATH).header("Authorization", adminAuth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.database.status").value("UP"))
                .andExpect(jsonPath("$.database.responseTimeMs").isNumber());
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new TreeSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
