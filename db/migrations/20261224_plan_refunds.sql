ALTER TABLE plan_items ADD COLUMN IF NOT EXISTS final_total numeric(19,2) CHECK (final_total >= 0 AND final_total <= total);
