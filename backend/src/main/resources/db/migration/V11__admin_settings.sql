-- TIMEFLOW-FIX-30 Stage 10: Admin Settings.
--
-- Two purely additive changes. Nothing existing is altered, dropped, renamed or rewritten, and no
-- existing row changes value, so this is safe for a fresh database and for an upgrade from Stage 9.
--
-- 1) admin_settings - the persisted values of the small set of application-level settings an
--    administrator may change (see com.timeflow.settings.* and backend/API.md). One row, enforced by
--    the primary key being pinned to 1; each setting is its own typed, range-checked column rather
--    than a free-form key/value bag, so the database itself refuses a value the application would
--    reject, and nothing outside the listed columns can be stored here. There is deliberately no
--    column that could hold a secret, a credential or arbitrary configuration.
--
--    NO ROW IS INSERTED HERE. "No row" means "never configured", and the application then uses the
--    built-in defaults (the exact limits Stage 3 hard-coded: 2 hours maximum lifetime, 30 minutes of
--    inactivity, demo enabled). An existing installation therefore behaves identically after the
--    upgrade until an administrator saves something; the first save inserts the row.
--
--    The CHECK ranges below are the same bounds the application validates against
--    (com.timeflow.settings.AdminSettings). They are a second line of defence, not the first: the
--    server validates every update and returns a readable message before the database is involved.
CREATE TABLE admin_settings (
    id                              SMALLINT    PRIMARY KEY DEFAULT 1,
    -- When false, POST /api/demo/start refuses to create a new demo session. Existing sessions are untouched.
    demo_enabled                    BOOLEAN     NOT NULL DEFAULT TRUE,
    -- Maximum lifetime given to demo sessions created from now on.
    demo_max_lifetime_minutes       INTEGER     NOT NULL DEFAULT 120,
    -- Inactivity timeout given to demo sessions created from now on.
    demo_inactivity_timeout_minutes INTEGER     NOT NULL DEFAULT 30,
    -- Server-side time of the last save (the application never accepts one from a client).
    updated_at                      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_admin_settings_single_row CHECK (id = 1),
    CONSTRAINT chk_admin_settings_max_lifetime CHECK (demo_max_lifetime_minutes BETWEEN 15 AND 480),
    CONSTRAINT chk_admin_settings_inactivity CHECK (demo_inactivity_timeout_minutes BETWEEN 5 AND 120),
    CONSTRAINT chk_admin_settings_inactivity_within_lifetime
        CHECK (demo_inactivity_timeout_minutes <= demo_max_lifetime_minutes)
);

-- 2) users.demo_inactivity_timeout_minutes - the inactivity timeout a demo session was GIVEN when it
--    was created. Stage 3 applied one global 30-minute constant to every session, so changing the
--    setting would have retroactively shortened or - worse - extended sessions that already exist.
--    Recording the value on the session itself makes a changed setting affect only sessions created
--    afterwards. NULL (every non-demo account, and every demo session that already exists at upgrade
--    time) means "use the 30-minute default Stage 3 applied", so existing sessions keep exactly the
--    behaviour they were created with. demo_expires_at (the maximum lifetime) was already stored per
--    session in V8, which is why it needs no new column.
ALTER TABLE users ADD COLUMN demo_inactivity_timeout_minutes INTEGER;
