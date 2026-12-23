-- Permite várias tentativas de pagamento por reserva (após recusa), mas no máximo uma em aberto ou concluída.
ALTER TABLE payments DROP CONSTRAINT uk_payments_reservation;

CREATE UNIQUE INDEX uk_payments_open_reservation ON payments (reservation_id)
    WHERE status IN ('PENDING', 'COMPLETED');

CREATE INDEX idx_payments_reservation ON payments (reservation_id);

-- O prazo de uma reserva só pode ser estendido uma vez.
ALTER TABLE reservations ADD COLUMN deadline_extended BOOLEAN NOT NULL DEFAULT FALSE;
