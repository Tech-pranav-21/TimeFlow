package com.timeflow.http;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.timeflow.audit.AuditLogService;
import com.timeflow.config.AdminSecurityConfig;
import com.timeflow.config.SecurityConfig;
import com.timeflow.controller.AdminUserController;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * TIMEFLOW-FIX-30 Stage 2: Admin User Management HTTP tests. Same style as
 * AdminAuthenticationHttpTest (Stage 1): a real {@code @WebMvcTest} slice with the real Stage 1
 * security chain wired in (proving this new controller is protected by it with zero
 * configuration of its own) and the repository mocked, no database involved.
 *
 * <p>What a mocked-repository slice test cannot prove - and what is instead guaranteed by the
 * schema itself - is documented on {@link AdminUserController}: every user-owned table's
 * {@code user_id} foreign key is {@code ON DELETE CASCADE} and every soft cross-reference is
 * {@code ON DELETE SET NULL} (see V1__initial_timeflow_schema.sql,
 * V6__fk_constraints_for_soft_references.sql). What this file does verify at the controller
 * level is that a delete/ban/disable/enable call only ever resolves and acts on the single user
 * the {@code id} path variable names - never any other row.
 */
@WebMvcTest(controllers = {AdminUserController.class})
@Import({SecurityConfig.class, AdminSecurityConfig.class, JwtService.class, AdminJwtService.class})
@TestPropertySource(properties = {
        "app.jwt.secret=admin-users-http-test-jwt-secret-0123456789",
        "app.jwt.expiry-minutes=60",
        "app.admin.jwt.expiry-minutes=60",
        "app.admin.email=admin@example.com"
})
class AdminUserManagementHttpTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    AdminJwtService adminJwtService;

    @Autowired
    JwtService jwtService;

    // TIMEFLOW-FIX-30 Stage 7: the controller under test now records audit events. This slice has no
    // database, so the audit service is a mock here; what it records is covered by
    // AdminAuditControllersTest and AdminAuditTrailHttpTest, and the SQL by PostgresAuditLogTest.
    @MockBean
    AuditLogService audit;

    @MockBean
    UserRepository users;

    private String adminAuthHeader() {
        return "Bearer " + adminJwtService.issue();
    }

    private AppUser activeUser() {
        AppUser u = new AppUser("someone@example.com", "someone", "hash");
        u.id = UUID.randomUUID();
        return u;
    }

    // ---- Authorization: proves this new controller inherits Stage 1's protection ----

    @Test
    void unauthenticatedCallerCannotListUsers() throws Exception {
        mvc.perform(get("/api/admin/users"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(users);
    }

    @Test
    void normalUserTokenCannotListUsers() throws Exception {
        String normalUserToken = jwtService.issue(UUID.randomUUID());

        mvc.perform(get("/api/admin/users").header("Authorization", "Bearer " + normalUserToken))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(users);
    }

    @Test
    void normalUserTokenCannotBanAUser() throws Exception {
        String normalUserToken = jwtService.issue(UUID.randomUUID());

        mvc.perform(post("/api/admin/users/" + UUID.randomUUID() + "/ban")
                        .header("Authorization", "Bearer " + normalUserToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minutes\":60}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(users);
    }

    // ---- List ----

    @Test
    void adminCanListUsers() throws Exception {
        AppUser a = activeUser();
        AppUser b = activeUser();
        when(users.findAllByOrderByCreatedAtDesc()).thenReturn(List.of(a, b));

        mvc.perform(get("/api/admin/users").header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$[0].passwordHash").doesNotExist())
                .andExpect(jsonPath("$[0].password").doesNotExist());
    }

    @Test
    void listSupportsSearchQuery() throws Exception {
        AppUser match = activeUser();
        when(users.findByEmailContainingIgnoreCaseOrUsernameContainingIgnoreCaseOrderByCreatedAtDesc("shu", "shu"))
                .thenReturn(List.of(match));

        mvc.perform(get("/api/admin/users").param("q", "shu").header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        verify(users).findByEmailContainingIgnoreCaseOrUsernameContainingIgnoreCaseOrderByCreatedAtDesc("shu", "shu");
        verify(users, never()).findAllByOrderByCreatedAtDesc();
    }

    // ---- Ban / unban ----

    @Test
    void adminCanTemporarilyBanAUser() throws Exception {
        AppUser target = activeUser();
        when(users.findById(target.id)).thenReturn(Optional.of(target));
        when(users.save(any())).thenAnswer(inv -> inv.getArgument(0));

        mvc.perform(post("/api/admin/users/" + target.id + "/ban")
                        .header("Authorization", adminAuthHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minutes\":1440}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TEMPORARILY_BANNED"))
                .andExpect(jsonPath("$.bannedUntil").exists());
        verify(users).save(target);
    }

    @Test
    void banningAnAlreadyBannedUserIsRejected() throws Exception {
        AppUser target = activeUser();
        target.bannedUntil = Instant.now().plus(1, ChronoUnit.HOURS);
        when(users.findById(target.id)).thenReturn(Optional.of(target));

        mvc.perform(post("/api/admin/users/" + target.id + "/ban")
                        .header("Authorization", adminAuthHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minutes\":60}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("User is already temporarily banned."));
        verify(users, never()).save(any());
    }

    @Test
    void negativeOrZeroBanDurationIsRejected() throws Exception {
        mvc.perform(post("/api/admin/users/" + UUID.randomUUID() + "/ban")
                        .header("Authorization", adminAuthHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minutes\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid request"));
        verifyNoInteractions(users);
    }

    @Test
    void excessiveBanDurationIsRejected() throws Exception {
        mvc.perform(post("/api/admin/users/" + UUID.randomUUID() + "/ban")
                        .header("Authorization", adminAuthHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minutes\":999999999}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Invalid request"));
        verifyNoInteractions(users);
    }

    @Test
    void banningAnUnknownUserReturnsNotFound() throws Exception {
        UUID unknownId = UUID.randomUUID();
        when(users.findById(unknownId)).thenReturn(Optional.empty());

        mvc.perform(post("/api/admin/users/" + unknownId + "/ban")
                        .header("Authorization", adminAuthHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minutes\":60}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void adminCanUnbanAUser() throws Exception {
        AppUser target = activeUser();
        target.bannedUntil = Instant.now().plus(1, ChronoUnit.HOURS);
        when(users.findById(target.id)).thenReturn(Optional.of(target));
        when(users.save(any())).thenAnswer(inv -> inv.getArgument(0));

        mvc.perform(post("/api/admin/users/" + target.id + "/unban").header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        verify(users).save(target);
    }

    @Test
    void unbanningAUserWhoIsNotBannedIsRejected() throws Exception {
        AppUser target = activeUser();
        when(users.findById(target.id)).thenReturn(Optional.of(target));

        mvc.perform(post("/api/admin/users/" + target.id + "/unban").header("Authorization", adminAuthHeader()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("User is not currently banned."));
        verify(users, never()).save(any());
    }

    // ---- Disable / enable ----

    @Test
    void adminCanDisableAUser() throws Exception {
        AppUser target = activeUser();
        when(users.findById(target.id)).thenReturn(Optional.of(target));
        when(users.save(any())).thenAnswer(inv -> inv.getArgument(0));

        mvc.perform(post("/api/admin/users/" + target.id + "/disable").header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DISABLED"));
        verify(users).save(target);
    }

    @Test
    void disablingAnAlreadyDisabledUserIsRejected() throws Exception {
        AppUser target = activeUser();
        target.disabled = true;
        when(users.findById(target.id)).thenReturn(Optional.of(target));

        mvc.perform(post("/api/admin/users/" + target.id + "/disable").header("Authorization", adminAuthHeader()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("User is already disabled."));
        verify(users, never()).save(any());
    }

    @Test
    void adminCanReEnableADisabledUser() throws Exception {
        AppUser target = activeUser();
        target.disabled = true;
        when(users.findById(target.id)).thenReturn(Optional.of(target));
        when(users.save(any())).thenAnswer(inv -> inv.getArgument(0));

        mvc.perform(post("/api/admin/users/" + target.id + "/enable").header("Authorization", adminAuthHeader()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        verify(users).save(target);
    }

    @Test
    void enablingAUserWhoIsNotDisabledIsRejected() throws Exception {
        AppUser target = activeUser();
        when(users.findById(target.id)).thenReturn(Optional.of(target));

        mvc.perform(post("/api/admin/users/" + target.id + "/enable").header("Authorization", adminAuthHeader()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("User is not currently disabled."));
        verify(users, never()).save(any());
    }

    // ---- Delete ----

    @Test
    void adminCanDeleteAUser() throws Exception {
        AppUser target = activeUser();
        when(users.findById(target.id)).thenReturn(Optional.of(target));

        mvc.perform(delete("/api/admin/users/" + target.id).header("Authorization", adminAuthHeader()))
                .andExpect(status().isNoContent());
        verify(users).delete(target);
    }

    @Test
    void deletingOneUserNeverTouchesAnotherUsersRow() throws Exception {
        AppUser userA = activeUser();
        AppUser userB = activeUser();
        when(users.findById(userA.id)).thenReturn(Optional.of(userA));

        mvc.perform(delete("/api/admin/users/" + userA.id).header("Authorization", adminAuthHeader()))
                .andExpect(status().isNoContent());

        verify(users).delete(userA);
        verify(users, never()).delete(userB);
        verify(users, never()).deleteAll();
    }

    // ---- Admin account protection ----

    @Test
    void banIsRejectedForTheConfiguredAdminAccount() throws Exception {
        AppUser adminAsAUser = activeUser();
        adminAsAUser.email = "admin@example.com"; // matches app.admin.email above
        when(users.findById(adminAsAUser.id)).thenReturn(Optional.of(adminAsAUser));

        mvc.perform(post("/api/admin/users/" + adminAsAUser.id + "/ban")
                        .header("Authorization", adminAuthHeader())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minutes\":60}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("The administrator account cannot be managed here."));
        verify(users, never()).save(any());
    }

    @Test
    void disableIsRejectedForTheConfiguredAdminAccount() throws Exception {
        AppUser adminAsAUser = activeUser();
        adminAsAUser.email = "Admin@Example.com"; // case-insensitive match
        when(users.findById(adminAsAUser.id)).thenReturn(Optional.of(adminAsAUser));

        mvc.perform(post("/api/admin/users/" + adminAsAUser.id + "/disable").header("Authorization", adminAuthHeader()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("The administrator account cannot be managed here."));
        verify(users, never()).save(any());
    }

    @Test
    void deleteIsRejectedForTheConfiguredAdminAccount() throws Exception {
        AppUser adminAsAUser = activeUser();
        adminAsAUser.email = "admin@example.com";
        when(users.findById(adminAsAUser.id)).thenReturn(Optional.of(adminAsAUser));

        mvc.perform(delete("/api/admin/users/" + adminAsAUser.id).header("Authorization", adminAuthHeader()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("The administrator account cannot be managed here."));
        verify(users, never()).delete(any());
    }
}
