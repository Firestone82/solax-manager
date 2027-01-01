-- Odd behaviour of the battery the statistics found in a day's samples (stats.checks): its
-- charge not following the energy that went in or out, standing idle when it should work,
-- its temperature out of range. Finished days only; today's are worked out on request.
CREATE TABLE anomaly (
    id       INTEGER PRIMARY KEY AUTOINCREMENT,
    day      TEXT    NOT NULL,
    kind     TEXT    NOT NULL,
    severity TEXT    NOT NULL,
    start_ts INTEGER NOT NULL,
    end_ts   INTEGER NOT NULL,
    title    TEXT    NOT NULL,
    detail   TEXT
);
CREATE INDEX idx_anomaly_day ON anomaly (day);

-- Every finished day that has been checked, with the battery capacity its charging and
-- discharging implied (kWh per 100 % of charge; null when the battery moved too little).
CREATE TABLE battery_day (
    day                TEXT PRIMARY KEY,
    charge_capacity    REAL,
    discharge_capacity REAL,
    checked_at         INTEGER NOT NULL
);
