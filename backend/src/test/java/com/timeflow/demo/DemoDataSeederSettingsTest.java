package com.timeflow.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.timeflow.entity.AppUser;
import com.timeflow.repository.CategoryRepository;
import com.timeflow.repository.LearningAreaRepository;
import com.timeflow.repository.MonthlyRoadmapSelectionRepository;
import com.timeflow.repository.RoadmapRepository;
import com.timeflow.repository.TaskRepository;
import com.timeflow.repository.TimeRecordRepository;
import com.timeflow.repository.TimetableMonthRepository;
import com.timeflow.repository.UserRepository;
import com.timeflow.settings.AdminSettingsService;
import com.timeflow.settings.InMemoryAdminSettingsStore;
import jakarta.persistence.EntityManager;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * TIMEFLOW-FIX-30 Stage 10: the Admin Settings are actually <em>enforced</em> where a demo session comes into existence.
 * The real DemoDataSeeder and the real AdminSettingsService run together (over an in-memory store); only the
 * repositories, the EntityManager and the password encoder are recording fakes - plain {@code java.lang.reflect.Proxy}
 * objects, so this test needs nothing beyond JUnit. What is proven: a disabled demo is refused <em>before</em> any write,
 * saved limits land on the new session, and a later change never touches a session that already exists.
 *
 * <p>DemoDataSeederTest (unchanged) keeps covering what is seeded; this file is only about the settings.
 */
class DemoDataSeederSettingsTest {

    private static final String ZONE = "Asia/Kolkata";

    /** Every call made on any fake, as "Type.method", in order. Empty means nothing was written or read. */
    private final List<String> calls = new ArrayList<>();
    private InMemoryAdminSettingsStore store;
    private AdminSettingsService settings;
    private DemoDataSeeder seeder;

    @BeforeEach
    void setup() {
        store = new InMemoryAdminSettingsStore();
        settings = new AdminSettingsService(store);
        seeder = newSeeder(settings);
    }

    private DemoDataSeeder newSeeder(AdminSettingsService service) {
        return new DemoDataSeeder(
                fake(UserRepository.class), fake(CategoryRepository.class), fake(TaskRepository.class),
                fake(TimetableMonthRepository.class), fake(LearningAreaRepository.class), fake(RoadmapRepository.class),
                fake(MonthlyRoadmapSelectionRepository.class), fake(TimeRecordRepository.class),
                fake(PasswordEncoder.class), fake(EntityManager.class), ZONE, service);
    }

    /** A recording stand-in: save/saveAll hand back what they were given, encode returns a fixed hash, the rest return empties. */
    @SuppressWarnings("unchecked")
    private <T> T fake(Class<T> type) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            String name = method.getName();
            if (method.getDeclaringClass() == Object.class) {
                return switch (name) {
                    case "toString" -> "fake " + type.getSimpleName();
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                };
            }
            calls.add(type.getSimpleName() + "." + name);
            if (name.equals("save") || name.equals("saveAndFlush")) {
                return args[0];
            }
            if (name.equals("saveAll")) {
                return args[0] instanceof List<?> list ? list : new ArrayList<>();
            }
            if (name.equals("encode")) {
                return "$2a$10$fakehashfakehashfakehashfakehashfakehashfakehashfa";
            }
            Class<?> returned = method.getReturnType();
            if (returned == boolean.class) return false;
            if (returned == int.class) return 0;
            if (returned == long.class) return 0L;
            if (returned == List.class) return new ArrayList<>();
            if (returned == Optional.class) return Optional.empty();
            return null;
        });
    }

    private void saveSettings(Object... keyValues) {
        Map<String, Object> patch = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            patch.put((String) keyValues[i], keyValues[i + 1]);
        }
        settings.update(patch);
    }

    private static Duration lifetimeOf(AppUser u, Instant createdAround) {
        return Duration.between(createdAround, u.demoExpiresAt);
    }

    private static void assertAbout(Duration expected, Duration actual) {
        assertTrue(actual.compareTo(expected.minusSeconds(60)) >= 0 && actual.compareTo(expected.plusSeconds(60)) <= 0,
                "expected about " + expected + " but was " + actual);
    }

    // ---------------------------------------------------------------- defaults

    @Test
    void withNothingConfiguredANewSessionGetsTheOriginalTwoHoursAndThirtyMinutes() {
        Instant before = Instant.now();

        AppUser session = seeder.createDemoSession();

        assertTrue(session.isDemo);
        assertAbout(Duration.ofHours(2), lifetimeOf(session, before));
        assertEquals(30, session.demoInactivityTimeoutMinutes);
        assertEquals(Duration.ofMinutes(30), DemoSessionPolicy.inactivityTimeout(session));
    }

    @Test
    void theOriginalElevenArgumentConstructorStillWorksAndAppliesTheDefaults() {
        DemoDataSeeder legacy = new DemoDataSeeder(
                fake(UserRepository.class), fake(CategoryRepository.class), fake(TaskRepository.class),
                fake(TimetableMonthRepository.class), fake(LearningAreaRepository.class), fake(RoadmapRepository.class),
                fake(MonthlyRoadmapSelectionRepository.class), fake(TimeRecordRepository.class),
                fake(PasswordEncoder.class), fake(EntityManager.class), ZONE);
        Instant before = Instant.now();

        AppUser session = legacy.createDemoSession();

        assertAbout(Duration.ofHours(2), lifetimeOf(session, before));
        assertEquals(30, session.demoInactivityTimeoutMinutes);
    }

    // ---------------------------------------------------------------- saved limits are applied

    @Test
    void savedLifetimeAndInactivityTimeoutAreStampedOnTheNewSession() {
        saveSettings("demoMaxLifetimeMinutes", 45, "demoInactivityTimeoutMinutes", 10);
        Instant before = Instant.now();

        AppUser session = seeder.createDemoSession();

        assertAbout(Duration.ofMinutes(45), lifetimeOf(session, before));
        assertEquals(10, session.demoInactivityTimeoutMinutes);
        // ... and the one expiry rule really uses them:
        assertFalse(DemoSessionPolicy.isExpired(session, Instant.now().plus(Duration.ofMinutes(9))));
        assertTrue(DemoSessionPolicy.isExpired(session, Instant.now().plus(Duration.ofMinutes(11))));
        assertTrue(DemoSessionPolicy.isExpired(session, Instant.now().plus(Duration.ofMinutes(46))));
    }

    @Test
    void theLargestAndSmallestAllowedLimitsAreAppliedAsGiven() {
        saveSettings("demoMaxLifetimeMinutes", 480, "demoInactivityTimeoutMinutes", 120);
        Instant before = Instant.now();
        AppUser longest = seeder.createDemoSession();
        assertAbout(Duration.ofMinutes(480), lifetimeOf(longest, before));
        assertEquals(120, longest.demoInactivityTimeoutMinutes);

        saveSettings("demoMaxLifetimeMinutes", 15, "demoInactivityTimeoutMinutes", 5);
        AppUser shortest = seeder.createDemoSession();
        assertAbout(Duration.ofMinutes(15), lifetimeOf(shortest, before));
        assertEquals(5, shortest.demoInactivityTimeoutMinutes);
    }

    @Test
    void aSessionIsStillSeededWithDataWhenCreatedUnderCustomSettings() {
        saveSettings("demoMaxLifetimeMinutes", 60);
        seeder.createDemoSession();

        assertTrue(calls.contains("UserRepository.save"));
        assertTrue(calls.contains("CategoryRepository.save"));
        assertTrue(calls.contains("TaskRepository.save"));
        assertTrue(calls.contains("TimeRecordRepository.save"));
    }

    // ---------------------------------------------------------------- disabling

    @Test
    void aDisabledDemoIsRefusedBeforeAnythingIsReadOrWritten() {
        saveSettings("demoEnabled", false);
        calls.clear();

        DemoDisabledException e = assertThrows(DemoDisabledException.class, () -> seeder.createDemoSession());

        assertEquals(DemoDisabledException.MESSAGE, e.getMessage());
        assertEquals(List.of(), calls, "no user, category, task or any other row may be created, and no password hashed");
    }

    @Test
    void everyAttemptWhileDisabledIsRefusedNotJustTheFirst() {
        saveSettings("demoEnabled", false);

        for (int i = 0; i < 3; i++) {
            assertThrows(DemoDisabledException.class, () -> seeder.createDemoSession());
        }
        assertEquals(List.of(), calls);
    }

    @Test
    void turningTheDemoBackOnAllowsNewSessionsAgain() {
        saveSettings("demoEnabled", false);
        assertThrows(DemoDisabledException.class, () -> seeder.createDemoSession());

        saveSettings("demoEnabled", true);
        AppUser session = seeder.createDemoSession();

        assertTrue(session.isDemo);
        assertNotNull(session.demoInactivityTimeoutMinutes);
    }

    @Test
    void theRefusalIsReadFromTheSavedSettingsOnEveryCallSoAnotherSeederInstanceAgrees() {
        saveSettings("demoEnabled", false);

        DemoDataSeeder anotherInstance = newSeeder(new AdminSettingsService(store)); // e.g. another server, same database

        assertThrows(DemoDisabledException.class, anotherInstance::createDemoSession);
    }

    // ---------------------------------------------------------------- existing sessions are never touched

    @Test
    void changingTheSettingsNeverExtendsOrShortensASessionThatAlreadyExists() {
        Instant before = Instant.now();
        AppUser existing = seeder.createDemoSession();                     // created under the defaults: 2 h / 30 min
        Instant expiresAtCreation = existing.demoExpiresAt;

        saveSettings("demoMaxLifetimeMinutes", 480, "demoInactivityTimeoutMinutes", 120);   // an administrator widens it

        assertEquals(expiresAtCreation, existing.demoExpiresAt, "its end time did not move");
        assertEquals(30, existing.demoInactivityTimeoutMinutes, "its own inactivity timeout did not change");
        assertAbout(Duration.ofHours(2), lifetimeOf(existing, before));
        assertTrue(DemoSessionPolicy.isExpired(existing, Instant.now().plus(Duration.ofMinutes(31))),
                "idle for 31 minutes: still expired under ITS 30-minute rule, though the setting now says 120");
        assertTrue(DemoSessionPolicy.isExpired(existing, Instant.now().plus(Duration.ofHours(3))),
                "past ITS 2-hour maximum, though the setting now says 8 hours");

        AppUser fresh = seeder.createDemoSession();                         // only sessions created afterwards get the new limits
        assertAbout(Duration.ofMinutes(480), lifetimeOf(fresh, before));
        assertEquals(120, fresh.demoInactivityTimeoutMinutes);
    }

    @Test
    void shorteningTheSettingsDoesNotCutAnExistingSessionShort() {
        AppUser existing = seeder.createDemoSession();

        saveSettings("demoMaxLifetimeMinutes", 15, "demoInactivityTimeoutMinutes", 5);

        assertFalse(DemoSessionPolicy.isExpired(existing, Instant.now().plus(Duration.ofMinutes(20))),
                "20 idle minutes is within ITS 30-minute timeout, even though new sessions now get 5");
    }

    @Test
    void disablingTheDemoLeavesExistingSessionsValid() {
        AppUser existing = seeder.createDemoSession();

        saveSettings("demoEnabled", false);

        assertFalse(DemoSessionPolicy.isExpired(existing, Instant.now().plus(Duration.ofMinutes(5))));
    }

    // ---------------------------------------------------------------- failures

    @Test
    void ifTheSettingsCannotBeReadNothingIsCreatedAndNoDefaultIsAssumed() {
        saveSettings("demoEnabled", false);
        store.failOnFind = true;
        calls.clear();

        assertThrows(IllegalStateException.class, () -> seeder.createDemoSession());

        assertEquals(List.of(), calls, "an unreadable setting must not be treated as 'enabled'");
    }

    @Test
    void aRefusedSettingsUpdateChangesNothingAboutSessionCreation() {
        assertThrows(IllegalArgumentException.class, () -> saveSettings("demoMaxLifetimeMinutes", 99999));
        Instant before = Instant.now();

        AppUser session = seeder.createDemoSession();

        assertAbout(Duration.ofHours(2), lifetimeOf(session, before));
        assertEquals(30, session.demoInactivityTimeoutMinutes);
    }
}
