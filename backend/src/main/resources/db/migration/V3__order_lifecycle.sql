ALTER TABLE orders DROP CONSTRAINT orders_status_check;
ALTER TABLE orders ADD CONSTRAINT orders_status_check
    CHECK (status IN ('CONFIRMED', 'REJECTED', 'FULFILLED', 'CANCELLED'));
ALTER TABLE orders ADD COLUMN updated_at TIMESTAMPTZ;
