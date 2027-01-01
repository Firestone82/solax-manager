CREATE INDEX idx_action_log_failures ON action_log (ts) WHERE success = 0;
