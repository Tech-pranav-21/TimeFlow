-- TIMEFLOW-FIX-30 Stage 7: Admin Audit Logs.
--
-- An append-only, permanent record of important administrative actions: what happened, to which
-- user, when, by which admin, and with what result. See com.timeflow.audit.* and
-- backend/AUDIT_LOGS.md.
--
-- Purely additive: a new, standalone table. It changes no existing table, column or data.
--
-- DELIBERATELY NO FOREIGN KEY to users (and therefore no ON DELETE anything):
--   * an audit record must outlive the user it describes - USER_DELETED is written, and must stay,
--     after the users row is gone, so target_user_id is plain historical data, not a reference;
--   * a foreign key would also make the independent (REQUIRES_NEW) audit insert wait on the row
--     lock the admin action itself is holding on that user.
-- target_user_identifier is the user's email AT THE TIME OF THE ACTION, copied in so the record is
-- still readable once the user no longer exists. It is never looked up again afterwards.
--
-- NEVER stored here (and no column exists for it): passwords, password hashes, JWTs, API keys,
-- secrets, Authorization headers, cookies or request bodies.
CREATE TABLE admin_audit_logs (
    id                     UUID         PRIMARY KEY,
    -- Server-side time, taken from the database clock when the row is inserted. The application
    -- never supplies it and no API accepts one. clock_timestamp() (not now()) so that rows written
    -- in the same transaction still get distinct, increasing times.
    occurred_at            TIMESTAMPTZ  NOT NULL DEFAULT clock_timestamp(),
    -- AuditAction enum name, e.g. USER_BANNED. Intentionally no CHECK list: new actions in later
    -- stages must not need a constraint migration; the Java enum is the single source of names.
    action                 VARCHAR(40)  NOT NULL,
    result                 VARCHAR(10)  NOT NULL,
    -- The configured admin identifier (ADMIN_EMAIL), or "admin" when none is configured.
    admin_identity         VARCHAR(254) NOT NULL,
    target_user_id         UUID,
    target_user_identifier VARCHAR(254),
    -- Short, safe, developer-authored text such as "Temporary ban: 7 days".
    details                VARCHAR(500),
    CONSTRAINT chk_admin_audit_logs_result CHECK (result IN ('SUCCESS', 'FAILURE'))
);

-- Indexes match the viewer's queries: newest-first paging, optionally narrowed by one filter.
-- Each ends in (occurred_at DESC, id DESC) - the exact ORDER BY - so a page is read straight off
-- the index with no sort. Four indexes on a small, append-only table; nothing more.
CREATE INDEX idx_admin_audit_logs_occurred_at ON admin_audit_logs (occurred_at DESC, id DESC);
CREATE INDEX idx_admin_audit_logs_action      ON admin_audit_logs (action, occurred_at DESC, id DESC);
CREATE INDEX idx_admin_audit_logs_result      ON admin_audit_logs (result, occurred_at DESC, id DESC);
-- Partial: only rows that name a target user (login events have none).
CREATE INDEX idx_admin_audit_logs_target_user ON admin_audit_logs (target_user_id, occurred_at DESC, id DESC)
    WHERE target_user_id IS NOT NULL;
