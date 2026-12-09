-- Fixed-window rate limit counters, shared by every instance. Unlogged: no WAL per hit, and a crash
-- that empties the table only resets the current windows.
CREATE UNLOGGED TABLE rate_limits (
    key VARCHAR PRIMARY KEY,
    count INT NOT NULL,
    reset_at TIMESTAMPTZ NOT NULL
);
