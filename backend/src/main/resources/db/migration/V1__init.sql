CREATE TABLE products (
    id BIGSERIAL PRIMARY KEY,
    sku VARCHAR UNIQUE NOT NULL,
    name VARCHAR NOT NULL,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

CREATE TABLE inventory (
    product_id BIGINT PRIMARY KEY REFERENCES products(id),
    on_hand INT NOT NULL,
    reserved INT NOT NULL DEFAULT 0,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT inventory_on_hand_nonneg CHECK (on_hand >= 0),
    CONSTRAINT inventory_reserved_nonneg CHECK (reserved >= 0),
    CONSTRAINT inventory_reserved_leq_on_hand CHECK (reserved <= on_hand)
);

CREATE TABLE orders (
    id BIGSERIAL PRIMARY KEY,
    channel VARCHAR NOT NULL,
    external_order_id VARCHAR NOT NULL,
    status VARCHAR NOT NULL CHECK (status IN ('CONFIRMED', 'REJECTED')),
    created_at TIMESTAMPTZ DEFAULT NOW(),
    UNIQUE (channel, external_order_id)
);

CREATE TABLE order_items (
    id BIGSERIAL PRIMARY KEY,
    order_id BIGINT REFERENCES orders(id),
    product_id BIGINT REFERENCES products(id),
    quantity INT NOT NULL CHECK (quantity > 0)
);

CREATE TABLE sync_events (
    id BIGSERIAL PRIMARY KEY,
    product_id BIGINT REFERENCES products(id),
    channel VARCHAR NOT NULL,
    status VARCHAR NOT NULL CHECK (status IN ('PENDING', 'DONE', 'FAILED')),
    attempts INT NOT NULL DEFAULT 0,
    last_error TEXT,
    next_attempt_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ DEFAULT NOW()
);