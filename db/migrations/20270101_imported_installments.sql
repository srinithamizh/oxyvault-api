CREATE TABLE IF NOT EXISTS loan_imported_amounts (
    loan_id uuid NOT NULL REFERENCES loans(id),
    installment_index integer NOT NULL,
    amount numeric(16,2) NOT NULL CHECK (amount > 0),
    PRIMARY KEY (loan_id, installment_index)
);
