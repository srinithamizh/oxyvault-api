CREATE TABLE IF NOT EXISTS savings_goals (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name varchar(100) NOT NULL,
    target numeric(19,2) NOT NULL CHECK (target > 0),
    saved numeric(19,2) NOT NULL DEFAULT 0 CHECK (saved >= 0 AND saved <= target),
    deadline date,
    version bigint NOT NULL DEFAULT 0,
    archived boolean NOT NULL DEFAULT false CHECK (NOT archived OR saved = 0)
);
CREATE INDEX IF NOT EXISTS idx_savings_owner ON savings_goals(owner_id);
CREATE TABLE IF NOT EXISTS savings_movements (
    id uuid PRIMARY KEY,
    goal_id uuid NOT NULL REFERENCES savings_goals(id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL,
    amount numeric(19,2) NOT NULL CHECK (amount <> 0)
);
CREATE INDEX IF NOT EXISTS idx_savings_history ON savings_movements(goal_id,created_at);
