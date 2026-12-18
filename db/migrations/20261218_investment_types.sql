-- Apply before starting the updated API on existing PostgreSQL installations.
BEGIN;
ALTER TABLE loans
    DROP CONSTRAINT IF EXISTS loans_kind_check,
    ADD CONSTRAINT loans_kind_check CHECK (kind IN ('DEBIT', 'RD', 'FD', 'CHIT', 'MF', 'SIP'));
COMMIT;
