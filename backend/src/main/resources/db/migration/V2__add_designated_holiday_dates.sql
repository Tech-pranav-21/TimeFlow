CREATE TABLE designated_holiday_dates (id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE, holiday_date DATE NOT NULL, UNIQUE(user_id,holiday_date));
CREATE INDEX idx_designated_holiday_dates_user ON designated_holiday_dates(user_id);
