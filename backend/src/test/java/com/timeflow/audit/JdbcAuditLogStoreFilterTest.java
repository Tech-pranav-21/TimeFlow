package com.timeflow.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * TIMEFLOW-FIX-30 Stage 7: the WHERE clause {@link JdbcAuditLogStore} builds. Pure string logic - what the
 * SQL then <em>does</em> is proven against real PostgreSQL by PostgresAuditLogTest. The point here: an unset
 * filter adds nothing, and no filter value is ever spliced into the SQL text (only bound).
 */
class JdbcAuditLogStoreFilterTest {

  private static JdbcAuditLogStore.Filter filter(AuditAction a, AuditResult r, String target) {
    return JdbcAuditLogStore.filterFor(AuditLogQuery.of(a, r, target, null, null));
  }

  @Test
  void noFiltersMeansNoWhereClauseAndNoParameters() {
    JdbcAuditLogStore.Filter f = filter(null, null, null);
    assertEquals("", f.whereClause());
    assertTrue(f.params().getValues().isEmpty());
  }

  @Test
  void eachFilterAddsExactlyItsOwnCondition() {
    assertEquals(" WHERE action = :action", filter(AuditAction.USER_BANNED, null, null).whereClause());
    assertEquals(" WHERE result = :result", filter(null, AuditResult.FAILURE, null).whereClause());
    assertEquals(" WHERE POSITION(LOWER(:target) IN LOWER(target_user_identifier)) > 0", filter(null, null, "bob").whereClause());
  }

  @Test
  void filtersAreCombinedWithAnd() {
    JdbcAuditLogStore.Filter f = filter(AuditAction.USER_DELETED, AuditResult.SUCCESS, "bob");
    assertEquals(" WHERE action = :action AND result = :result AND POSITION(LOWER(:target) IN LOWER(target_user_identifier)) > 0",
        f.whereClause());
    assertEquals(Map.of("action", "USER_DELETED", "result", "SUCCESS", "target", "bob"), f.params().getValues());
  }

  @Test
  void aFullUuidAlsoMatchesTheHistoricalUserIdExactly() {
    JdbcAuditLogStore.Filter f = filter(null, null, "123E4567-E89B-12D3-A456-426614174000");
    assertTrue(f.whereClause().contains("target_user_id = CAST(:targetUserId AS uuid)"));
    assertTrue(f.whereClause().contains("POSITION(LOWER(:target) IN LOWER(target_user_identifier)) > 0"));
    assertEquals("123e4567-e89b-12d3-a456-426614174000", f.params().getValue("targetUserId"));
  }

  @Test
  void aTextTargetNeverBindsAUserId() {
    assertFalse(filter(null, null, "bob").params().hasValue("targetUserId"));
  }

  @Test
  void filterValuesAreBoundNeverSplicedIntoTheSql() {
    String hostile = "x'; DROP TABLE admin_audit_logs; -- %_\\";
    JdbcAuditLogStore.Filter f = filter(null, null, hostile);
    assertFalse(f.whereClause().contains("DROP"), f.whereClause());
    assertFalse(f.whereClause().contains("'"), f.whereClause());
    assertEquals(hostile, f.params().getValue("target"));
  }
}
