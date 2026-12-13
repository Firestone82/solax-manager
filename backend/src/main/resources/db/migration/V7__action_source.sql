-- Which device a dashboard action came from: its name in the dashboard, system and browser,
-- and its address. Empty for what the automation did by itself.
ALTER TABLE action_log ADD COLUMN source_name TEXT;
ALTER TABLE action_log ADD COLUMN source_device TEXT;
ALTER TABLE action_log ADD COLUMN source_address TEXT;
