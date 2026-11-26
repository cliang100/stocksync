-- sync_events was never used; per-listing state replaces it.
DROP TABLE sync_events;

CREATE TABLE channel_connections (
    owner_id BIGINT NOT NULL REFERENCES users(id),
    channel VARCHAR(20) NOT NULL CHECK (channel IN ('SHOPIFY', 'AMAZON', 'EBAY')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (owner_id, channel)
);

-- One row per product per connected channel. Any stock change bumps dirty_seq in the
-- same transaction; the worker pushes and records the dirty_seq it pushed in synced_seq.
CREATE TABLE channel_listings (
    product_id BIGINT NOT NULL REFERENCES products(id),
    channel VARCHAR(20) NOT NULL,
    status VARCHAR(10) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SYNCED', 'FAILED')),
    dirty_seq BIGINT NOT NULL DEFAULT 1,
    synced_seq BIGINT NOT NULL DEFAULT 0,
    synced_quantity INT,
    synced_at TIMESTAMPTZ,
    attempts INT NOT NULL DEFAULT 0,
    last_error TEXT,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    PRIMARY KEY (product_id, channel)
);

CREATE INDEX channel_listings_due ON channel_listings (next_attempt_at) WHERE status = 'PENDING';
