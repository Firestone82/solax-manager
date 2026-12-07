-- Which automatic window a selling plan belongs to: the evening one, or the morning one that
-- charges the battery at night first. Manual plans keep EVENING.
ALTER TABLE selling_plan ADD COLUMN kind TEXT NOT NULL DEFAULT 'EVENING';
-- Who planned a charging window: the dashboard, or the morning sale that needs the energy.
ALTER TABLE charging_plan ADD COLUMN origin TEXT NOT NULL DEFAULT 'manual';
