-- All timestamps are epoch milliseconds (UTC); calendar days are ISO dates in the
-- installation's zone (app.zone), as TEXT 'YYYY-MM-DD'.

-- One reading of the inverter, taken every stats.sample-interval.
CREATE TABLE inverter_sample (
    ts                  INTEGER PRIMARY KEY,
    source              TEXT,
    battery_soc         INTEGER,
    battery_soh         REAL,
    battery_power       REAL,
    battery_temperature REAL,
    pv_power            REAL,
    grid_power          REAL,
    load_power          REAL,
    inverter_power      REAL,
    inverter_temperature REAL,
    work_mode           TEXT,
    export_limit        INTEGER,
    remote_control      INTEGER,
    device_status       INTEGER,
    daily_yield         REAL,
    daily_export        REAL,
    daily_import        REAL,
    daily_charged       REAL,
    daily_discharged    REAL,
    metered_grid        INTEGER
);

-- Every change of the persistent work mode, whoever made it.
CREATE TABLE mode_change (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    ts         INTEGER NOT NULL,
    from_mode  TEXT,
    to_mode    TEXT    NOT NULL,
    origin     TEXT    NOT NULL,
    transport  TEXT
);
CREATE INDEX idx_mode_change_ts ON mode_change (ts);

-- Every flip of the supply switch (GPIO).
CREATE TABLE supply_change (
    id        INTEGER PRIMARY KEY AUTOINCREMENT,
    ts        INTEGER NOT NULL,
    state     TEXT    NOT NULL,
    simulated INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX idx_supply_change_ts ON supply_change (ts);

-- What the automation decided and why: the dashboard's activity list.
CREATE TABLE action_log (
    id       INTEGER PRIMARY KEY AUTOINCREMENT,
    ts       INTEGER NOT NULL,
    module   TEXT    NOT NULL,
    type     TEXT    NOT NULL,
    title    TEXT    NOT NULL,
    detail   TEXT,
    success  INTEGER NOT NULL,
    changed  INTEGER NOT NULL
);
CREATE INDEX idx_action_log_ts ON action_log (ts);

-- Spot prices, one row per 15 minute interval.
CREATE TABLE price_slot (
    start_ts  INTEGER PRIMARY KEY,
    end_ts    INTEGER NOT NULL,
    day       TEXT    NOT NULL,
    price_czk REAL    NOT NULL,
    price_eur REAL,
    level     TEXT
);
CREATE INDEX idx_price_slot_day ON price_slot (day);

-- Hourly weather. Future hours are overwritten by every forecast; once an hour has
-- passed it keeps the last forecast made for it, which is what lets the dashboard
-- draw the morning in the afternoon.
CREATE TABLE weather_hour (
    hour_ts     INTEGER PRIMARY KEY,
    quality     REAL    NOT NULL,
    weather     TEXT,
    cloud_cover REAL,
    temperature REAL,
    summary     TEXT,
    recorded_at INTEGER NOT NULL
);

-- Selling windows, planned automatically or by hand.
CREATE TABLE selling_plan (
    id               INTEGER PRIMARY KEY AUTOINCREMENT,
    day              TEXT    NOT NULL,
    start_ts         INTEGER NOT NULL,
    end_ts           INTEGER NOT NULL,
    peak_ts          INTEGER,
    peak_price       REAL,
    average_price    REAL,
    discharge_power  INTEGER NOT NULL,
    expected_kwh     REAL,
    expected_revenue REAL,
    manual           INTEGER NOT NULL DEFAULT 0,
    state            TEXT    NOT NULL,
    reason           TEXT,
    created_at       INTEGER NOT NULL,
    updated_at       INTEGER NOT NULL
);
CREATE INDEX idx_selling_plan_day ON selling_plan (day);

-- Remote control sessions (selling, charging). Kept so that a session that fell back to
-- the persistent MANUAL mode over Modbus is still ended after a restart.
CREATE TABLE remote_session (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    kind         TEXT    NOT NULL,
    transport    TEXT    NOT NULL,
    origin       TEXT    NOT NULL,
    started_at   INTEGER NOT NULL,
    ends_at      INTEGER,
    target_soc   INTEGER,
    power        INTEGER NOT NULL,
    restore_mode TEXT,
    state        TEXT    NOT NULL,
    ended_at     INTEGER,
    end_reason   TEXT
);
CREATE INDEX idx_remote_session_state ON remote_session (state);

-- Modbus writes, so the write budget survives a restart.
CREATE TABLE modbus_write (
    id       INTEGER PRIMARY KEY AUTOINCREMENT,
    ts       INTEGER NOT NULL,
    register TEXT    NOT NULL,
    value    INTEGER NOT NULL
);
CREATE INDEX idx_modbus_write_ts ON modbus_write (ts);

-- Modules switched off from the dashboard. Absent row = configuration default.
CREATE TABLE module_state (
    module  TEXT PRIMARY KEY,
    enabled INTEGER NOT NULL
);

-- Daily totals, accumulated from the samples.
CREATE TABLE daily_stats (
    day                 TEXT PRIMARY KEY,
    yield_kwh           REAL NOT NULL DEFAULT 0,
    export_kwh          REAL NOT NULL DEFAULT 0,
    import_kwh          REAL NOT NULL DEFAULT 0,
    charged_kwh         REAL NOT NULL DEFAULT 0,
    discharged_kwh      REAL NOT NULL DEFAULT 0,
    export_metered_kwh  REAL NOT NULL DEFAULT 0,
    export_second_kwh   REAL NOT NULL DEFAULT 0,
    export_revenue      REAL NOT NULL DEFAULT 0,
    import_cost         REAL NOT NULL DEFAULT 0,
    sold_kwh            REAL NOT NULL DEFAULT 0,
    sold_revenue        REAL NOT NULL DEFAULT 0,
    min_soc             INTEGER,
    max_soc             INTEGER,
    updated_at          INTEGER NOT NULL
);
