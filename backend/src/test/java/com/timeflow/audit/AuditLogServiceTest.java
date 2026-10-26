package com.timeflow.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;

/**
 * TIMEFLOW-FIX-30 Stage 7: {@link AuditLogService} - what it adds to a record, and the two failure
 * behaviours (independent best-effort vs. joined). Real transaction semantics against a real database
 * are in PostgresAuditLogTest; this proves the service asks for the right ones and reacts correctly to
 * a failing store.
 */
class AuditLogServiceTest {

  private final InMemoryAuditLogStore store = new InMemoryAuditLogStore();
  private final RecordingTransactionManager tx = new RecordingTransactionManager();

  private AuditLogService service(String adminEmail) {
    return new AuditLogService(store, tx, adminEmail);
  }

  @Test
  void recordStoresTheEventWithTheConfiguredAdminIdentity() {
    UUID target = UUID.randomUUID();
    service("admin@example.com").record(AuditEvent.success(AuditAction.USER_BANNED).withTarget(target, "u@example.com").withDetails("Temporary ban: 7 days"));

    InMemoryAuditLogStore.Row row = store.only();
    assertEquals("admin@example.com", row.adminIdentity());
    assertEquals(AuditAction.USER_BANNED, row.event().action());
    assertEquals(AuditResult.SUCCESS, row.event().result());
    assertEquals(target, row.event().targetUserId());
    assertEquals("u@example.com", row.event().targetUserIdentifier());
    assertEquals("Temporary ban: 7 days", row.event().details());
  }

  @Test
  void theAdminIdentityIsTrimmedAndFallsBackToAdminWhenNoneIsConfigured() {
    service("  boss@example.com ").record(AuditEvent.success(AuditAction.ADMIN_LOGIN_SUCCESS));
    service("").record(AuditEvent.success(AuditAction.ADMIN_LOGIN_SUCCESS));
    service("   ").record(AuditEvent.success(AuditAction.ADMIN_LOGIN_SUCCESS));
    service(null).record(AuditEvent.success(AuditAction.ADMIN_LOGIN_SUCCESS));

    List<String> identities = store.rows().stream().map(InMemoryAuditLogStore.Row::adminIdentity).toList();
    assertEquals(List.of("boss@example.com", "admin", "admin", "admin"), identities);
  }

  @Test
  void recordRunsInItsOwnIndependentTransaction() {
    service("a@example.com").record(AuditEvent.success(AuditAction.USER_ENABLED));
    assertEquals(List.of(TransactionDefinition.PROPAGATION_REQUIRES_NEW), tx.propagationsSnapshot());
  }

  @Test
  void recordNeverThrowsWhenTheAuditStoreFails() {
    store.failInserts = true;
    AuditLogService service = service("a@example.com");

    service.record(AuditEvent.failure(AuditAction.ADMIN_LOGIN_FAILURE)); // must not throw

    assertTrue(store.rows().isEmpty());
    // ...and the service keeps working once the store recovers.
    store.failInserts = false;
    service.record(AuditEvent.success(AuditAction.ADMIN_LOGIN_SUCCESS));
    assertEquals(1, store.rows().size());
  }

  @Test
  void recordInCurrentTransactionJoinsTheCallersTransaction() {
    service("a@example.com").recordInCurrentTransaction(AuditEvent.success(AuditAction.USER_DELETED));
    assertEquals(List.of(TransactionDefinition.PROPAGATION_MANDATORY), tx.propagationsSnapshot());
    assertEquals(1, store.rows().size());
  }

  @Test
  void recordInCurrentTransactionRefusesToRunWithoutATransaction() {
    tx.outerActive = false;
    AuditLogService service = service("a@example.com");

    assertThrows(IllegalTransactionStateException.class,
        () -> service.recordInCurrentTransaction(AuditEvent.success(AuditAction.USER_DELETED)));
    assertTrue(store.rows().isEmpty(), "nothing may be written outside a transaction");
  }

  @Test
  void recordInCurrentTransactionPropagatesAStoreFailureSoTheCallerCanAbort() {
    store.failInserts = true;
    AuditLogService service = service("a@example.com");

    assertThrows(IllegalStateException.class,
        () -> service.recordInCurrentTransaction(AuditEvent.success(AuditAction.USER_DELETED)));
  }

  @Test
  void searchReturnsWhatTheStoreReturns() {
    AuditLogService service = service("a@example.com");
    service.record(AuditEvent.success(AuditAction.USER_BANNED));
    AuditLogQuery query = AuditLogQuery.of(null, null, null, null, null);

    AuditLogPage page = service.search(query);

    assertEquals(1, page.totalItems());
    assertEquals("USER_BANNED", page.items().get(0).action());
  }

  @Test
  void thePublicApiTakesNeitherATimestampNorAnAdminIdentity() {
    // Nothing a caller passes can set the time or the acting admin.
    for (Method m : AuditLogService.class.getDeclaredMethods()) {
      if (!Modifier.isPublic(m.getModifiers())) continue;
      List<String> paramTypes = Arrays.stream(m.getParameterTypes()).map(Class::getSimpleName).toList();
      assertTrue(paramTypes.stream().noneMatch(t -> t.equals("Instant") || t.equals("Date") || t.equals("String") || t.equals("long")),
          m.getName() + " takes " + paramTypes);
    }
  }
}
