ALTER TABLE expense_plans ADD COLUMN IF NOT EXISTS status varchar(16) NOT NULL DEFAULT 'ACTIVE'
    CHECK (status IN ('ACTIVE', 'COMPLETED', 'CANCELLED'));
ALTER TABLE expense_plans ADD COLUMN IF NOT EXISTS closed_at timestamp with time zone;
