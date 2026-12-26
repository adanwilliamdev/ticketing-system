ALTER TABLE accounts ADD COLUMN role VARCHAR(10) NOT NULL DEFAULT 'USER';
ALTER TABLE payments ADD COLUMN review_required BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE reservations ADD COLUMN checked_in_at TIMESTAMP;

CREATE INDEX idx_reservations_user ON reservations (user_id, id DESC);
CREATE INDEX idx_reservations_event_status ON reservations (event_id, status);
CREATE INDEX idx_payments_pending ON payments (created_at) WHERE status = 'PENDING';
