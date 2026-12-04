-- A selling window can stop at a chosen charge above the reserve.
ALTER TABLE selling_plan ADD COLUMN stop_soc INTEGER;
