-- Track initialization separately from the editable category rows.
ALTER TABLE users ADD COLUMN IF NOT EXISTS categories_initialized boolean NOT NULL DEFAULT false;
