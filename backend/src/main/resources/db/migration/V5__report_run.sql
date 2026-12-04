-- Attempts at the monthly report: when, why, how it ended.
CREATE TABLE report_run (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    month       TEXT    NOT NULL,
    trigger     TEXT    NOT NULL,
    email       INTEGER NOT NULL,
    started_at  INTEGER NOT NULL,
    finished_at INTEGER,
    status      TEXT    NOT NULL,
    step        TEXT,
    message     TEXT,
    emails_sent INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX idx_report_run_month ON report_run (month);
