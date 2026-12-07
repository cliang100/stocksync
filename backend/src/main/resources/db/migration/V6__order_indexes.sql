-- Listing orders loads their items by order_id, which had no index, so every page scanned
-- every tenant's order items. The second index serves the newest-first order list.
CREATE INDEX order_items_order_id ON order_items (order_id);
CREATE INDEX orders_owner_created ON orders (owner_id, created_at DESC, id DESC);
