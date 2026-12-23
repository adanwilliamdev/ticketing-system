CREATE TABLE accounts (
    id            BIGSERIAL PRIMARY KEY,
    email         VARCHAR(255) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_accounts_email UNIQUE (email)
);

ALTER TABLE reservations ADD COLUMN client_ip VARCHAR(64);

CREATE INDEX idx_reservations_active_user ON reservations (user_id) WHERE status = 'ACTIVE';
CREATE INDEX idx_reservations_active_ip ON reservations (client_ip) WHERE status = 'ACTIVE';
