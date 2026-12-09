Shopify Admin GraphQL responses for the contract tests, in the shapes shown in Shopify's API docs
(API version 2026-10): `inventorySetQuantities` and its `userErrors` codes, the `extensions.cost`
block with `throttleStatus`, and the `THROTTLED` error. IDs are the ones in Shopify's examples.
Re-record against a development store when the pinned API version changes.

`orders-create.json` is a trimmed copy of Shopify's sample `orders/create` webhook payload, with the
fields StockSync reads (`id`, `line_items[].sku`, `line_items[].quantity`) and a few for context.
