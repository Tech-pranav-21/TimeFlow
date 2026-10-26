package com.timeflow.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.timeflow.audit.AuditAction;
import com.timeflow.audit.AuditLogService;
import com.timeflow.audit.AuditResult;
import com.timeflow.audit.InMemoryAuditLogStore;
import com.timeflow.audit.InMemoryAuditLogStore.Row;
import com.timeflow.audit.RecordingTransactionManager;
import com.timeflow.entity.AppUser;
import com.timeflow.repository.LearningAreaRepository;
import com.timeflow.repository.RoadmapTopicRepository;
import com.timeflow.repository.TaskRepository;
import com.timeflow.repository.TimeRecordRepository;
import com.timeflow.repository.UserRepository;
import com.timeflow.security.AdminJwtService;
import com.timeflow.security.JwtService;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindingResult;

/**
 * TIMEFLOW-FIX-30 Stage 7: what each admin action writes to the audit log. The real controllers run with
 * the real {@link AuditLogService}; only storage is in memory (so no database and no Spring context),
 * and the user repositories are small hand-written fakes that fail the test on any call a controller
 * should not make. Everything an administrator can do that is audited is checked here: the SUCCESS
 * record, the FAILURE records, the contents of each record (no secrets), the order of audit and delete,
 * and that an audit problem never blocks a reversible action.
 *
 * <p>This is the audit <em>behaviour</em>. Who may call the endpoints is the HTTP tests' job, and how the
 * transactions really behave on PostgreSQL is PostgresAuditLogTest's.
 */
class AdminAuditControllersTest {

    static final String ADMIN_EMAIL = "admin@example.com";
    static final String ADMIN_PASSWORD = "correct-horse-battery-staple";
    /** Not a real hash: the test PasswordEncoder below accepts exactly this pairing. */
    static final String ADMIN_PASSWORD_HASH = "test-hash-of:" + ADMIN_PASSWORD;

    final InMemoryAuditLogStore store = new InMemoryAuditLogStore();
    final RecordingTransactionManager tx = new RecordingTransactionManager();
    final AuditLogService audit = new AuditLogService(store, tx, ADMIN_EMAIL);

    /** Repository calls and audit inserts, in the order they happened. */
    final List<String> events = new ArrayList<>();
    final Map<UUID, AppUser> db = new LinkedHashMap<>();
    RuntimeException deleteFailure;

    final UserRepository users = fakeUsers();
    final AdminUserController userController = new AdminUserController(users, ADMIN_EMAIL, audit);

    @BeforeEach
    void observeAuditInserts() {
        store.onInsert = row -> events.add("audit:" + row.event().action() + ":" + row.event().result());
    }

    // ---------------------------------------------------------------- fixtures

    private AppUser user(String email) {
        AppUser u = new AppUser(email, email.substring(0, email.indexOf('@')), "stored-password-hash");
        u.id = UUID.randomUUID();
        db.put(u.id, u);
        return u;
    }

    private UserRepository fakeUsers() {
        return (UserRepository) Proxy.newProxyInstance(UserRepository.class.getClassLoader(), new Class<?>[] {UserRepository.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "findById":
                            events.add("findById");
                            return Optional.ofNullable(db.get(args[0]));
                        case "save": {
                            AppUser u = (AppUser) args[0];
                            events.add("save");
                            db.put(u.id, u);
                            return u;
                        }
                        case "delete":
                            events.add("delete");
                            if (deleteFailure != null) {
                                throw deleteFailure;
                            }
                            db.remove(((AppUser) args[0]).id);
                            return null;
                        case "flush":
                            events.add("flush");
                            return null;
                        case "toString":
                            return "FakeUsers";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
                        default:
                            throw new UnsupportedOperationException("unexpected repository call: " + method.getName());
                    }
                });
    }

    /** A repository whose count queries return 0 and whose sum returns 5 - enough for an activity response. */
    private static <T> T countingRepository(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            String name = method.getName();
            if (name.startsWith("count")) return 0L;
            if (name.startsWith("sum")) return 5L;
            if (name.equals("toString")) return type.getSimpleName();
            if (name.equals("hashCode")) return System.identityHashCode(proxy);
            if (name.equals("equals")) return proxy == args[0];
            throw new UnsupportedOperationException("unexpected repository call: " + name);
        }));
    }

    private AdminUserActivityController activityController() {
        return new AdminUserActivityController(users, countingRepository(TaskRepository.class),
                countingRepository(LearningAreaRepository.class), countingRepository(RoadmapTopicRepository.class),
                countingRepository(TimeRecordRepository.class), audit);
    }

    private AdminAuthController authController(AdminJwtService jwt) {
        PasswordEncoder encoder = new PasswordEncoder() {
            @Override
            public String encode(CharSequence raw) {
                return "test-hash-of:" + raw;
            }

            @Override
            public boolean matches(CharSequence raw, String encoded) {
                return encoded != null && encoded.equals("test-hash-of:" + raw);
            }
        };
        return new AdminAuthController(ADMIN_EMAIL, ADMIN_PASSWORD_HASH, encoder, jwt, audit);
    }

    private static AdminJwtService adminJwt() {
        return new AdminJwtService(new JwtService("test-secret-that-is-at-least-thirty-two-bytes-long", 60), 60);
    }

    private static BindingResult valid() {
        return new BeanPropertyBindingResult(new Object(), "request");
    }

    private static BindingResult invalid() {
        BindingResult r = valid();
        r.reject("invalid");
        return r;
    }

    private static AdminUserController.BanRequest minutes(long m) {
        return new AdminUserController.BanRequest(m);
    }

    private Row onlyRow(AuditAction action, AuditResult result) {
        Row row = store.only();
        assertEquals(action, row.event().action());
        assertEquals(result, row.event().result());
        assertEquals(ADMIN_EMAIL, row.adminIdentity());
        return row;
    }

    // ---------------------------------------------------------------- successful user actions

    @Test
    void banRecordsUserBannedWithTheSelectedDuration() {
        AppUser alice = user("alice@example.com");

        userController.ban(alice.id, minutes(7 * 24 * 60), valid());

        Row row = onlyRow(AuditAction.USER_BANNED, AuditResult.SUCCESS);
        assertEquals(alice.id, row.event().targetUserId());
        assertEquals("alice@example.com", row.event().targetUserIdentifier());
        assertEquals("Temporary ban: 7 days", row.event().details());
        assertTrue(alice.bannedUntil != null && alice.bannedUntil.isAfter(Instant.now()), "the ban was really applied");
    }

    @Test
    void banDurationsAreDescribedInTheLargestWholeUnit() {
        assertEquals("1 minute", AdminUserController.describeBanDuration(1));
        assertEquals("90 minutes", AdminUserController.describeBanDuration(90));
        assertEquals("1 hour", AdminUserController.describeBanDuration(60));
        assertEquals("2 hours", AdminUserController.describeBanDuration(120));
        assertEquals("1 day", AdminUserController.describeBanDuration(1440));
        assertEquals("7 days", AdminUserController.describeBanDuration(10080));
        assertEquals("30 days", AdminUserController.describeBanDuration(43200));
    }

    @Test
    void unbanRecordsUserUnbanned() {
        AppUser bob = user("bob@example.com");
        bob.bannedUntil = Instant.now().plusSeconds(3600);

        userController.unban(bob.id);

        Row row = onlyRow(AuditAction.USER_UNBANNED, AuditResult.SUCCESS);
        assertEquals(bob.id, row.event().targetUserId());
        assertEquals("bob@example.com", row.event().targetUserIdentifier());
        assertNull(bob.bannedUntil);
    }

    @Test
    void disableRecordsUserDisabled() {
        AppUser carol = user("carol@example.com");

        userController.disable(carol.id);

        Row row = onlyRow(AuditAction.USER_DISABLED, AuditResult.SUCCESS);
        assertEquals(carol.id, row.event().targetUserId());
        assertEquals("carol@example.com", row.event().targetUserIdentifier());
        assertTrue(carol.disabled);
    }

    @Test
    void enableRecordsUserEnabled() {
        AppUser dave = user("dave@example.com");
        dave.disabled = true;

        userController.enable(dave.id);

        Row row = onlyRow(AuditAction.USER_ENABLED, AuditResult.SUCCESS);
        assertEquals(dave.id, row.event().targetUserId());
        assertFalse(dave.disabled);
    }

    // ---------------------------------------------------------------- delete

    @Test
    void deleteRecordsUserDeletedWithTheIdAndEmailAtTheTimeOfTheAction() {
        AppUser erin = user("erin@example.com");
        UUID id = erin.id;

        ResponseEntity<Void> response = userController.delete(id);

        assertEquals(204, response.getStatusCode().value());
        assertFalse(db.containsKey(id), "the user is gone");
        Row row = onlyRow(AuditAction.USER_DELETED, AuditResult.SUCCESS);
        assertEquals(id, row.event().targetUserId());
        assertEquals("erin@example.com", row.event().targetUserIdentifier());
    }

    @Test
    void theDeleteRecordIsWrittenBeforeTheUserIsDeletedAndJoinsTheDeleteTransaction() {
        AppUser frank = user("frank@example.com");
        events.clear();

        userController.delete(frank.id);

        assertEquals(List.of("findById", "audit:USER_DELETED:SUCCESS", "delete", "flush"), events,
                "the audit insert must come before the delete");
        assertEquals(List.of(TransactionDefinition.PROPAGATION_MANDATORY), tx.propagationsSnapshot(),
                "the delete record must join the delete's own transaction, not commit independently");
    }

    @Test
    void ifTheAuditRecordCannotBeWrittenTheUserIsNotDeleted() {
        AppUser gina = user("gina@example.com");
        store.failInserts = true;
        events.clear();

        assertThrows(IllegalStateException.class, () -> userController.delete(gina.id));

        assertTrue(db.containsKey(gina.id), "a deletion must never go unrecorded");
        assertFalse(events.contains("delete"), "delete must not even be attempted: " + events);
    }

    @Test
    void ifTheDeleteFailsAFailureRecordIsWrittenIndependentlyAndTheErrorIsRethrown() {
        AppUser hank = user("hank@example.com");
        deleteFailure = new IllegalStateException("simulated database error");

        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> userController.delete(hank.id));

        assertSame(deleteFailure, thrown);
        List<Row> rows = store.rows();
        assertEquals(2, rows.size(), "the in-transaction SUCCESS (which the failing transaction rolls back) and the FAILURE");
        Row failure = rows.get(1);
        assertEquals(AuditAction.USER_DELETED, failure.event().action());
        assertEquals(AuditResult.FAILURE, failure.event().result());
        assertEquals("Deletion failed", failure.event().details());
        assertEquals(hank.id, failure.event().targetUserId());
        // the SUCCESS was joined (rolled back with the transaction), the FAILURE was independent (survives it)
        assertEquals(List.of(TransactionDefinition.PROPAGATION_MANDATORY, TransactionDefinition.PROPAGATION_REQUIRES_NEW),
                tx.propagationsSnapshot());
    }

    // ---------------------------------------------------------------- activity view

    @Test
    void viewingActivityRecordsUserActivityViewedAndChangesNothing() {
        AppUser iris = user("iris@example.com");
        iris.demoLastActivityAt = Instant.parse("2026-01-01T00:00:00Z");
        Instant lastLogin = Instant.parse("2026-01-02T00:00:00Z");
        iris.lastLoginAt = lastLogin;
        events.clear();

        activityController().activity(iris.id);

        Row row = onlyRow(AuditAction.USER_ACTIVITY_VIEWED, AuditResult.SUCCESS);
        assertEquals(iris.id, row.event().targetUserId());
        assertEquals("iris@example.com", row.event().targetUserIdentifier());
        assertFalse(events.contains("save"), "viewing must not write the user: " + events);
        assertEquals(Instant.parse("2026-01-01T00:00:00Z"), iris.demoLastActivityAt, "the demo inactivity timer is untouched");
        assertEquals(lastLogin, iris.lastLoginAt);
    }

    // ---------------------------------------------------------------- failed actions

    @Test
    void everyUserActionOnANonexistentUserIsRecordedAsAFailure() {
        UUID missing = UUID.randomUUID();
        record Case(AuditAction action, Runnable call) {}
        List<Case> cases = List.of(
                new Case(AuditAction.USER_BANNED, () -> userController.ban(missing, minutes(60), valid())),
                new Case(AuditAction.USER_UNBANNED, () -> userController.unban(missing)),
                new Case(AuditAction.USER_DISABLED, () -> userController.disable(missing)),
                new Case(AuditAction.USER_ENABLED, () -> userController.enable(missing)),
                new Case(AuditAction.USER_DELETED, () -> userController.delete(missing)),
                new Case(AuditAction.USER_ACTIVITY_VIEWED, () -> activityController().activity(missing)));

        for (Case c : cases) {
            store.clear();
            NoSuchElementException e = assertThrows(NoSuchElementException.class, c.call()::run, c.action().name());
            assertEquals("User not found", e.getMessage());
            Row row = onlyRow(c.action(), AuditResult.FAILURE);
            assertEquals(missing, row.event().targetUserId(), c.action().name());
            assertNull(row.event().targetUserIdentifier(), "there is no user to name");
            assertEquals("User not found", row.event().details());
        }
    }

    @Test
    void anInvalidBanDurationIsRecordedAsAFailureWithoutLookingAnythingUp() {
        UUID id = UUID.randomUUID();

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> userController.ban(id, minutes(0), invalid()));

        assertEquals("Invalid request", e.getMessage(), "same 400 message the framework's validation produced before");
        Row row = onlyRow(AuditAction.USER_BANNED, AuditResult.FAILURE);
        assertEquals("Invalid ban duration", row.event().details());
        assertEquals(id, row.event().targetUserId());
        assertTrue(events.stream().noneMatch(s -> s.equals("findById") || s.equals("save")), "validation fails first: " + events);
    }

    @Test
    void theAdministratorAccountCannotBeManagedAndEachAttemptIsRecorded() {
        AppUser sneaky = user(ADMIN_EMAIL);
        record Case(AuditAction action, Runnable call) {}
        List<Case> cases = List.of(
                new Case(AuditAction.USER_BANNED, () -> userController.ban(sneaky.id, minutes(60), valid())),
                new Case(AuditAction.USER_DISABLED, () -> userController.disable(sneaky.id)),
                new Case(AuditAction.USER_DELETED, () -> userController.delete(sneaky.id)));

        for (Case c : cases) {
            store.clear();
            assertThrows(IllegalArgumentException.class, c.call()::run, c.action().name());
            Row row = onlyRow(c.action(), AuditResult.FAILURE);
            assertEquals("The administrator account cannot be managed here.", row.event().details());
            assertEquals(sneaky.id, row.event().targetUserId());
        }
        assertTrue(db.containsKey(sneaky.id));
        assertFalse(sneaky.disabled);
        assertNull(sneaky.bannedUntil);
    }

    @Test
    void rejectedStateChangesAreRecordedWithTheReason() {
        AppUser banned = user("banned@example.com");
        banned.bannedUntil = Instant.now().plusSeconds(3600);
        AppUser disabled = user("disabled@example.com");
        disabled.disabled = true;
        AppUser plain = user("plain@example.com");

        assertThrows(IllegalArgumentException.class, () -> userController.ban(banned.id, minutes(60), valid()));
        assertEquals("User is already temporarily banned.", onlyRow(AuditAction.USER_BANNED, AuditResult.FAILURE).event().details());

        store.clear();
        assertThrows(IllegalArgumentException.class, () -> userController.unban(plain.id));
        assertEquals("User is not currently banned.", onlyRow(AuditAction.USER_UNBANNED, AuditResult.FAILURE).event().details());

        store.clear();
        assertThrows(IllegalArgumentException.class, () -> userController.disable(disabled.id));
        assertEquals("User is already disabled.", onlyRow(AuditAction.USER_DISABLED, AuditResult.FAILURE).event().details());

        store.clear();
        assertThrows(IllegalArgumentException.class, () -> userController.enable(plain.id));
        assertEquals("User is not currently disabled.", onlyRow(AuditAction.USER_ENABLED, AuditResult.FAILURE).event().details());
    }

    @Test
    void aFailedActionRecordsNoSuccessAndChangesNothing() {
        AppUser ivan = user("ivan@example.com");
        ivan.disabled = true;
        events.clear();

        assertThrows(IllegalArgumentException.class, () -> userController.disable(ivan.id));

        assertEquals(1, store.rows().size());
        assertEquals(AuditResult.FAILURE, store.rows().get(0).event().result());
        assertFalse(events.contains("save"));
    }

    @Test
    void failureRecordsAreWrittenIndependentlySoTheyOutliveTheRolledBackRequest() {
        // The controller throws after recording; ControllerTransactionsConfig then rolls its transaction
        // back. A FAILURE record must therefore never join that transaction.
        AppUser jan = user("jan@example.com");
        jan.disabled = true;

        assertThrows(IllegalArgumentException.class, () -> userController.disable(jan.id));

        assertEquals(List.of(TransactionDefinition.PROPAGATION_REQUIRES_NEW), tx.propagationsSnapshot());
    }

    // ---------------------------------------------------------------- an audit problem never blocks a reversible action

    @Test
    void aBrokenAuditStoreDoesNotBlockBanUnbanDisableOrEnable() {
        store.failInserts = true;
        AppUser kim = user("kim@example.com");

        userController.ban(kim.id, minutes(60), valid());
        assertTrue(kim.bannedUntil != null);
        userController.unban(kim.id);
        assertNull(kim.bannedUntil);
        userController.disable(kim.id);
        assertTrue(kim.disabled);
        userController.enable(kim.id);
        assertFalse(kim.disabled);
        assertTrue(store.rows().isEmpty());
    }

    @Test
    void aBrokenAuditStoreDoesNotBlockTheActivityViewOrChangeAFailureResponse() {
        store.failInserts = true;
        AppUser lena = user("lena@example.com");

        assertEquals("lena@example.com", activityController().activity(lena.id).user().email());
        // ...and a failing action still produces its normal error, not an audit error
        assertThrows(NoSuchElementException.class, () -> userController.unban(UUID.randomUUID()));
    }

    // ---------------------------------------------------------------- admin login

    @Test
    void successfulAdminLoginRecordsAdminLoginSuccessAndNeverTheTokenOrPassword() {
        AdminAuthController controller = authController(adminJwt());

        Map<String, Object> response = controller.login(new AdminAuthController.Login(ADMIN_EMAIL, ADMIN_PASSWORD), valid());

        String token = (String) response.get("token");
        assertTrue(token != null && !token.isBlank());
        Row row = onlyRow(AuditAction.ADMIN_LOGIN_SUCCESS, AuditResult.SUCCESS);
        assertNull(row.event().targetUserId());
        assertNull(row.event().targetUserIdentifier());
        assertNoSecrets(row, token, ADMIN_PASSWORD, ADMIN_PASSWORD_HASH);
    }

    @Test
    void failedAdminLoginRecordsAdminLoginFailureWithAGenericDetail() {
        AdminAuthController controller = authController(adminJwt());

        assertThrows(IllegalArgumentException.class,
                () -> controller.login(new AdminAuthController.Login(ADMIN_EMAIL, "wrong-password-123"), valid()));

        Row row = onlyRow(AuditAction.ADMIN_LOGIN_FAILURE, AuditResult.FAILURE);
        assertEquals("Invalid admin credentials", row.event().details());
        assertNoSecrets(row, "wrong-password-123", ADMIN_PASSWORD, ADMIN_PASSWORD_HASH);
    }

    @Test
    void wrongPasswordWrongEmailAndNoAdminConfiguredAreIndistinguishableInTheAuditLog() {
        // Same record - action, result, details, admin identity - whatever the cause, so the log cannot be
        // used to learn which part was wrong or whether an account exists. The submitted email is not stored.
        AdminAuthController controller = authController(adminJwt());
        AdminAuthController unconfigured = new AdminAuthController("", "", new PasswordEncoder() {
            @Override
            public String encode(CharSequence raw) {
                return "x";
            }

            @Override
            public boolean matches(CharSequence raw, String encoded) {
                return false;
            }
        }, adminJwt(), audit);

        assertThrows(IllegalArgumentException.class, () -> controller.login(new AdminAuthController.Login(ADMIN_EMAIL, "nope-nope-nope"), valid()));
        assertThrows(IllegalArgumentException.class, () -> controller.login(new AdminAuthController.Login("other@example.com", ADMIN_PASSWORD), valid()));
        assertThrows(IllegalArgumentException.class, () -> unconfigured.login(new AdminAuthController.Login("other@example.com", "whatever-123"), valid()));

        List<Row> rows = store.rows();
        assertEquals(3, rows.size());
        for (Row r : rows) {
            assertEquals(AuditAction.ADMIN_LOGIN_FAILURE, r.event().action());
            assertEquals(AuditResult.FAILURE, r.event().result());
            assertEquals("Invalid admin credentials", r.event().details());
            assertEquals(ADMIN_EMAIL, r.adminIdentity());
            assertNull(r.event().targetUserId());
            assertNull(r.event().targetUserIdentifier());
            assertFalse(r.toString().contains("other@example.com"), "the submitted email must not be stored: " + r);
        }
    }

    @Test
    void aBlankLoginRequestIsAFailedAttemptTooWithTheSame400() {
        AdminAuthController controller = authController(adminJwt());

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> controller.login(new AdminAuthController.Login("", ""), invalid()));

        assertEquals("Invalid request", e.getMessage());
        Row row = onlyRow(AuditAction.ADMIN_LOGIN_FAILURE, AuditResult.FAILURE);
        assertEquals("Invalid admin login request", row.event().details());
    }

    @Test
    void aBrokenAuditStoreNeverBlocksAdminLogin() {
        store.failInserts = true;
        AdminAuthController controller = authController(adminJwt());

        Map<String, Object> response = controller.login(new AdminAuthController.Login(ADMIN_EMAIL, ADMIN_PASSWORD), valid());

        assertTrue(response.get("token") != null);
        // a failed login still reports the usual error, not an audit error
        assertThrows(IllegalArgumentException.class,
                () -> controller.login(new AdminAuthController.Login(ADMIN_EMAIL, "wrong-password-123"), valid()));
    }

    // ---------------------------------------------------------------- privacy

    @Test
    void noRecordAnywhereContainsASecret() {
        AppUser mia = user("mia@example.com");
        mia.passwordHash = "$2a$10$thisIsAPasswordHashThatMustNeverBeStored";
        AdminJwtService jwt = adminJwt();
        AdminAuthController login = authController(jwt);

        String token = (String) login.login(new AdminAuthController.Login(ADMIN_EMAIL, ADMIN_PASSWORD), valid()).get("token");
        assertThrows(IllegalArgumentException.class, () -> login.login(new AdminAuthController.Login(ADMIN_EMAIL, "wrong-password-123"), valid()));
        userController.ban(mia.id, minutes(90), valid());
        userController.unban(mia.id);
        userController.disable(mia.id);
        userController.enable(mia.id);
        activityController().activity(mia.id);
        assertThrows(NoSuchElementException.class, () -> userController.disable(UUID.randomUUID()));
        userController.delete(mia.id);

        assertEquals(9, store.rows().size());
        for (Row row : store.rows()) {
            assertNoSecrets(row, token, ADMIN_PASSWORD, ADMIN_PASSWORD_HASH, "wrong-password-123", mia.passwordHash, "stored-password-hash");
        }
    }

    private static void assertNoSecrets(Row row, String... secrets) {
        String everything = row.toString().toLowerCase();
        for (String secret : secrets) {
            assertFalse(everything.contains(secret.toLowerCase()), "audit row must not contain '" + secret + "': " + row);
        }
        for (String word : List.of("password", "passwd", "bearer", "authorization", "cookie", "jwt", "secret")) {
            assertFalse(row.event().details() != null && row.event().details().toLowerCase().contains(word),
                    "details mention '" + word + "': " + row.event().details());
        }
    }
}
