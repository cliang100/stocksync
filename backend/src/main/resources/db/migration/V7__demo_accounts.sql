-- Demo accounts are deleted a day after they're made (see DemoCleanup).
ALTER TABLE users ADD COLUMN demo BOOLEAN NOT NULL DEFAULT FALSE;
UPDATE users SET demo = TRUE WHERE email LIKE '%@demo.stocksync.dev';
CREATE INDEX users_demo_created ON users (created_at) WHERE demo;
