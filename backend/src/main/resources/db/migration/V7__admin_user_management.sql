-- TIMEFLOW-FIX-30 Stage 2: Admin User Management.
--
-- Three additive, nullable-or-defaulted columns on users - safe for both a fresh database and
-- an upgrade from Stage 1, since every existing row automatically gets disabled = false and
-- NULL for the other two, which is exactly "never banned, never disabled, never logged in
-- (unknown)" - the correct value for every account that existed before this migration ran.
--
-- Deliberately no "status" column: ACTIVE / TEMPORARILY_BANNED / DISABLED is always computed
-- from disabled + banned_until (see AppUser#effectiveStatus), the same way this project already
-- avoids storing a continuously-changing "account age". This also means a ban really does expire
-- automatically at banned_until with no scheduled job required - there is no separate status
-- value that would need to be flipped back.
ALTER TABLE users ADD COLUMN disabled BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE users ADD COLUMN banned_until TIMESTAMPTZ;
ALTER TABLE users ADD COLUMN last_login_at TIMESTAMPTZ;
