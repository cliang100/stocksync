-- Dev-only: reset existing data before adding ownership.
DELETE FROM order_items;
DELETE FROM orders;
DELETE FROM sync_events;
DELETE FROM inventory;
DELETE FROM products;

CREATE TABLE users (
    id BIGSERIAL PRIMARY KEY,
    email VARCHAR UNIQUE NOT NULL,
    password_hash VARCHAR NOT NULL,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

ALTER TABLE products
    ADD COLUMN owner_id BIGINT NOT NULL REFERENCES users(id);

ALTER TABLE products
    DROP CONSTRAINT products_sku_key;

ALTER TABLE products
    ADD CONSTRAINT products_owner_sku_key UNIQUE (owner_id, sku);

ALTER TABLE orders
    ADD COLUMN owner_id BIGINT NOT NULL REFERENCES users(id);

ALTER TABLE orders
    DROP CONSTRAINT orders_channel_external_order_id_key;

ALTER TABLE orders
    ADD CONSTRAINT orders_owner_channel_external_order_id_key UNIQUE (owner_id, channel, external_order_id);
