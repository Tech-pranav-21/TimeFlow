-- TIMEFLOW-FIX-30 Stage 3: Public Demo Mode.
--
-- A demo visitor gets a real, isolated `users` row (is_demo = true) rather than a second,
-- parallel user/data model: every existing repository query is already scoped by user_id, so a
-- demo row gets full data isolation, ownership checks, and JWT authentication for free, without
-- a second authorization architecture (see AppUser, JwtAuthenticationFilter,
-- com.timeflow.demo.*). These three columns are additive and nullable-or-defaulted, safe for
-- both a fresh database and an upgrade from Stage 2 - every existing row automatically gets
-- is_demo = false and NULL for the other two, i.e. "not a demo account", the correct value for
-- every account that existed before this migration ran.
ALTER TABLE users ADD COLUMN is_demo BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE users ADD COLUMN demo_expires_at TIMESTAMPTZ;
ALTER TABLE users ADD COLUMN demo_last_activity_at TIMESTAMPTZ;

-- Partial index: demo rows are a tiny, fast-changing subset of `users`. Used by
-- DemoSessionCleanupService's periodic sweep (UserRepository#findByIsDemoTrue).
CREATE INDEX idx_users_is_demo ON users(is_demo) WHERE is_demo = true;
