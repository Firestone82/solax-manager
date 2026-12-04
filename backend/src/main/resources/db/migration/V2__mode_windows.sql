-- Remote control sessions can now also be work mode windows: the inverter behaves like
-- `mode` until `ends_at`. `managed` marks sessions this application has to end itself
-- (the persistent fallbacks); cloud remote control sessions end on the inverter.
ALTER TABLE remote_session ADD COLUMN mode TEXT;
ALTER TABLE remote_session ADD COLUMN managed INTEGER NOT NULL DEFAULT 0;
UPDATE remote_session SET managed = 1 WHERE transport = 'MODBUS';
