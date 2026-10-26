CREATE TABLE working_days (id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE, day_of_week INTEGER NOT NULL CHECK(day_of_week BETWEEN 0 AND 6), UNIQUE(user_id,day_of_week));
CREATE INDEX idx_working_days_user ON working_days(user_id);
