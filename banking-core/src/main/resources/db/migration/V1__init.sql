CREATE TABLE accounts (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_name  VARCHAR(255) NOT NULL,
    balance     NUMERIC(19, 4) NOT NULL DEFAULT 0,
    currency    VARCHAR(3) NOT NULL DEFAULT 'GBP',
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE transactions (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    source_account_id   UUID NOT NULL REFERENCES accounts(id),
    target_account_id   UUID NOT NULL REFERENCES accounts(id),
    amount              NUMERIC(19, 4) NOT NULL,
    currency            VARCHAR(3) NOT NULL,
    status              VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    fraud_score         NUMERIC(5, 4),
    fraud_reason        TEXT,
    initiated_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    settled_at          TIMESTAMPTZ,
    CONSTRAINT chk_status CHECK (status IN ('PENDING','APPROVED','QUARANTINED','FAILED')),
    CONSTRAINT chk_amount CHECK (amount > 0),
    CONSTRAINT chk_different_accounts CHECK (source_account_id <> target_account_id)
);

CREATE TABLE transaction_audit (
    id              BIGSERIAL PRIMARY KEY,
    transaction_id  UUID NOT NULL REFERENCES transactions(id),
    event           VARCHAR(50) NOT NULL,
    detail          TEXT,
    recorded_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_transactions_source ON transactions(source_account_id);
CREATE INDEX idx_transactions_status ON transactions(status);
CREATE INDEX idx_transactions_initiated ON transactions(initiated_at DESC);
