CREATE TABLE IF NOT EXISTS expense_plans (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id),
    name varchar(100) NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_plans_owner ON expense_plans(user_id);
CREATE TABLE IF NOT EXISTS plan_items (
    id uuid PRIMARY KEY,
    plan_id uuid NOT NULL REFERENCES expense_plans(id),
    title varchar(200) NOT NULL,
    kind varchar(20) NOT NULL CHECK (kind IN ('INCOME','EXPENSE')),
    total numeric(19,2) NOT NULL CHECK (total > 0),
    due_date date
);
CREATE INDEX IF NOT EXISTS idx_items_plan ON plan_items(plan_id);
ALTER TABLE transactions ADD COLUMN IF NOT EXISTS plan_item_id uuid REFERENCES plan_items(id);
CREATE INDEX IF NOT EXISTS idx_transactions_plan_item ON transactions(plan_item_id);
