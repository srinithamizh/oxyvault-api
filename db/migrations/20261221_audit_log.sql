CREATE TABLE IF NOT EXISTS audit_entries (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL,
    actor_id uuid,
    actor varchar(24) NOT NULL,
    occurred_at timestamptz NOT NULL,
    area varchar(20) NOT NULL,
    action varchar(100) NOT NULL,
    target_id uuid,
    detail varchar(512)
);
CREATE INDEX IF NOT EXISTS audit_owner_time ON audit_entries (owner_id, occurred_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS audit_owner_area_time ON audit_entries (owner_id, area, occurred_at DESC, id DESC);
