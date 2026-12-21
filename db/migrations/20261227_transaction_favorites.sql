CREATE TABLE IF NOT EXISTS transaction_favorites (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    version bigint NOT NULL,
    description varchar(500) NOT NULL,
    amount numeric(15,2) CHECK (amount > 0),
    kind varchar(10) NOT NULL CHECK (kind IN ('INCOME','EXPENSE')),
    source_id uuid NOT NULL,
    payment_id uuid,
    category_id uuid NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_favorite_owner ON transaction_favorites(owner_id);
