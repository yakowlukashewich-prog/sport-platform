ALTER TABLE accounts ADD COLUMN telegram_id BIGINT;
CREATE UNIQUE INDEX ux_accounts_telegram_id ON accounts(telegram_id);

CREATE TABLE telegram_tickets (
    token VARCHAR(64) PRIMARY KEY,
    purpose VARCHAR(16) NOT NULL,
    account_id BIGINT REFERENCES accounts(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    approved_at TIMESTAMP WITH TIME ZONE,
    consumed_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX ix_telegram_tickets_expires ON telegram_tickets(expires_at);
