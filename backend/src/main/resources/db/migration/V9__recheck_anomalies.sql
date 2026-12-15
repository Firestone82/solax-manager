-- The checks changed (one finding per event, however long; no time in the detail; slow charges
-- off by a few points no longer reported): every finished day is checked again.
DELETE FROM anomaly;
DELETE FROM battery_day;
