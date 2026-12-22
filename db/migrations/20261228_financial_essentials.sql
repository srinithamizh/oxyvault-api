CREATE TABLE IF NOT EXISTS account_transfers (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    request_id uuid NOT NULL,
    origin_id uuid NOT NULL,
    destination_id uuid NOT NULL CHECK (destination_id <> origin_id),
    origin varchar(255) NOT NULL,
    destination varchar(255) NOT NULL,
    amount numeric(19,2) NOT NULL CHECK (amount > 0),
    created_at timestamptz NOT NULL,
    UNIQUE(owner_id,request_id)
);
CREATE INDEX IF NOT EXISTS idx_transfer_owner_date ON account_transfers(owner_id,created_at);
CREATE TABLE IF NOT EXISTS monthly_budgets (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    scope varchar(255) NOT NULL,
    starts date NOT NULL,
    amount numeric(19,2) NOT NULL CHECK (amount >= 0),
    rollover boolean NOT NULL,
    UNIQUE(owner_id,scope,starts)
);
