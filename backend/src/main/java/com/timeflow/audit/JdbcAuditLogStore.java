package com.timeflow.audit;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * TIMEFLOW-FIX-30 Stage 7: PostgreSQL-backed audit records ({@code admin_audit_logs}, migration V10).
 *
 * <p>Plain JDBC, like {@code JdbcRateLimitStore}, for three reasons: the table is append-only and
 * needs no entity lifecycle; the filters are built dynamically so an unused filter is simply absent
 * from the SQL (no "{@code :param IS NULL OR ...}" tricks, which PostgreSQL cannot always type);
 * and it takes part in whatever transaction {@link AuditLogService} has arranged (the connection
 * is the transaction manager's, never a private one).
 *
 * <p><b>Append-only.</b> The only write is {@link #insert}. No statement in this class updates or
 * deletes an audit row.
 *
 * <p><b>Time.</b> {@code occurred_at} is filled by the database column default
 * ({@code clock_timestamp()}); the INSERT never mentions it.
 *
 * <p><b>Paging.</b> {@code ORDER BY occurred_at DESC, id DESC} with {@code LIMIT/OFFSET}, plus one
 * {@code count(*)} with the same filters - all in SQL, nothing is loaded and filtered in memory.
 * Every identifier reaches the SQL as a bind parameter; the only text spliced into the statement is
 * fixed, so a filter value can never alter the query.
 *
 * <p><b>Target search.</b> Case-insensitive "contains" on the stored identifier using
 * {@code POSITION(... IN ...)} rather than {@code LIKE}, so the characters {@code % _ \} in what the
 * administrator types are ordinary characters and need no escaping. When the text is a complete
 * UUID it also matches that exact {@code target_user_id}, so a deleted user can be found by the id
 * the record shows.
 */
@Repository
public class JdbcAuditLogStore implements AuditLogStore {

  private static final String INSERT_SQL = """
      INSERT INTO admin_audit_logs
          (id, action, result, admin_identity, target_user_id, target_user_identifier, details)
      VALUES
          (CAST(:id AS uuid), :action, :result, :adminIdentity,
           CAST(:targetUserId AS uuid), :targetUserIdentifier, :details)
      """;

  private static final String SELECT_COLUMNS = """
      SELECT id, occurred_at, action, result, admin_identity,
             target_user_id, target_user_identifier, details
      FROM admin_audit_logs
      """;

  private static final String ORDER_AND_PAGE = " ORDER BY occurred_at DESC, id DESC LIMIT :limit OFFSET :offset";

  private static final String TARGET_BY_TEXT = "POSITION(LOWER(:target) IN LOWER(target_user_identifier)) > 0";
  private static final String TARGET_BY_TEXT_OR_ID = "(target_user_id = CAST(:targetUserId AS uuid) OR " + TARGET_BY_TEXT + ")";

  /** The WHERE clause (possibly empty) and the bind parameters it needs. */
  record Filter(String whereClause, MapSqlParameterSource params) {}

  private final NamedParameterJdbcTemplate jdbc;

  public JdbcAuditLogStore(NamedParameterJdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public void insert(String adminIdentity, AuditEvent event) {
    MapSqlParameterSource p = new MapSqlParameterSource()
        .addValue("id", UUID.randomUUID().toString())
        .addValue("action", event.action().name())
        .addValue("result", event.result().name())
        .addValue("adminIdentity", adminIdentity)
        .addValue("targetUserId", event.targetUserId() == null ? null : event.targetUserId().toString())
        .addValue("targetUserIdentifier", event.targetUserIdentifier())
        .addValue("details", event.details());
    jdbc.update(INSERT_SQL, p);
  }

  @Override
  public AuditLogPage search(AuditLogQuery query) {
    Filter filter = filterFor(query);

    Long total = jdbc.queryForObject("SELECT count(*) FROM admin_audit_logs" + filter.whereClause(), filter.params(), Long.class);
    long totalItems = total == null ? 0 : total;

    MapSqlParameterSource pageParams = new MapSqlParameterSource(filter.params().getValues())
        .addValue("limit", query.size())
        .addValue("offset", (long) query.page() * query.size());
    List<AuditLogEntry> items = jdbc.query(SELECT_COLUMNS + filter.whereClause() + ORDER_AND_PAGE, pageParams, (rs, i) ->
        new AuditLogEntry(
            rs.getString("id"),
            rs.getObject("occurred_at", OffsetDateTime.class).toInstant().toString(),
            rs.getString("action"),
            rs.getString("result"),
            rs.getString("admin_identity"),
            rs.getString("target_user_id"),
            rs.getString("target_user_identifier"),
            rs.getString("details")));

    int totalPages = (int) Math.min(Integer.MAX_VALUE, (totalItems + query.size() - 1) / query.size());
    return new AuditLogPage(items, query.page(), query.size(), totalItems, totalPages);
  }

  /** Builds the WHERE clause for the filters that are actually set; an unset filter adds nothing. */
  static Filter filterFor(AuditLogQuery query) {
    List<String> conditions = new ArrayList<>();
    MapSqlParameterSource params = new MapSqlParameterSource();
    if (query.action() != null) {
      conditions.add("action = :action");
      params.addValue("action", query.action().name());
    }
    if (query.result() != null) {
      conditions.add("result = :result");
      params.addValue("result", query.result().name());
    }
    if (query.target() != null) {
      params.addValue("target", query.target());
      if (query.targetIsUserId()) {
        conditions.add(TARGET_BY_TEXT_OR_ID);
        params.addValue("targetUserId", query.target().toLowerCase(java.util.Locale.ROOT));
      } else {
        conditions.add(TARGET_BY_TEXT);
      }
    }
    String where = conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
    return new Filter(where, params);
  }
}
