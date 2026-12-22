CREATE INDEX IF NOT EXISTS idx_loan_payments_loan ON loan_payments (loan_id);
CREATE INDEX IF NOT EXISTS idx_loan_installments_loan ON loan_installments (loan_id);
