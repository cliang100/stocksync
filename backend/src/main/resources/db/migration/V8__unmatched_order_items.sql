-- Line items of channel orders whose SKU matched no product. They're skipped rather than failing
-- the order, and kept here so the seller can see what didn't sync. A webhook retry records nothing new.
CREATE TABLE unmatched_order_items (
    id BIGSERIAL PRIMARY KEY,
    owner_id BIGINT NOT NULL REFERENCES users(id),
    channel VARCHAR NOT NULL,
    external_order_id VARCHAR NOT NULL,
    sku VARCHAR NOT NULL,
    quantity INT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (owner_id, channel, external_order_id, sku)
);
