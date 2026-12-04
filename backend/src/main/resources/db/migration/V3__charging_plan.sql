-- Charging windows (buying from the grid), planned by hand from the dashboard.
CREATE TABLE charging_plan (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    day           TEXT    NOT NULL,
    start_ts      INTEGER NOT NULL,
    end_ts        INTEGER NOT NULL,
    power         INTEGER NOT NULL,
    target_soc    INTEGER,
    average_price REAL,
    expected_kwh  REAL,
    expected_cost REAL,
    state         TEXT    NOT NULL,
    reason        TEXT,
    created_at    INTEGER NOT NULL,
    updated_at    INTEGER NOT NULL
);
CREATE INDEX idx_charging_plan_day ON charging_plan (day);
