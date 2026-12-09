# Progress: Shopify integration and missing features

Branch `overnight/stocksync-shopify`, following `PLAN.md`.

## Environment

The session came with Java 21 and no running Docker daemon. I installed Temurin JDK 25 under
`/opt/jdk25` and started `dockerd`, so the full backend suite, Testcontainers included, ran
locally before every commit. CI on the PR runs it again.

## Steps

### 1. Shopify channel client: done

- `sync/ShopifyChannelClient` pushes the available quantity with `inventorySetQuantities`
  (`name: available`, `reason: correction`, `changeFromQuantity: null` because StockSync is the
  source of truth). API version is pinned to `2026-10` in `application.properties`, where the
  `@idempotent(key:)` directive is required; each push gets one key, reused if the request is
  resent after throttling.
- It finds the variant by SKU (exact match, since Shopify's search matches tokens) and the store's
  first location, and caches both. A stale cached item or location is dropped when Shopify says
  it's invalid.
- Throttling: a 429 waits for `Retry-After`; a `THROTTLED` GraphQL error waits until the cost
  bucket holds enough points (`requestedQueryCost - currentlyAvailable) / restoreRate`). At most
  two waits of up to 10 s each; past that it throws `ChannelPushException` and `SyncWorker`'s
  backoff takes over. Every other failure (401/403, 5xx, network, GraphQL errors, `userErrors`,
  unknown SKU) is also a `ChannelPushException`.
- `sync/ShopifyStore` reads the credentials; `sync/ChannelClientRouter` (the `@Primary`
  `ChannelClient`) sends the store owner's Shopify pushes to the real store and everything else
  to `MockChannelClient`.
- Tests: `ShopifyChannelClientTests` (10) against a local fake server with recorded responses in
  `backend/src/test/resources/shopify/`; `ShopifyStoreTests` (5) for configuration and routing.

Decisions:

- **A fourth variable, `SHOPIFY_OWNER_EMAIL`.** The app is multi-tenant and anyone can make a demo
  account. Without saying which account owns the store, every account's Shopify channel would
  write to the one real store, and webhook orders would have no owner. Only the account with this
  email uses the real store; everyone else stays simulated. All four variables are set together
  or not at all, and the app refuses to start when only some are set.
- **`SHOPIFY_SHOP` must be `*.myshopify.com`**, because the access token is sent to that host.
- **The fake server is the JDK's `com.sun.net.httpserver.HttpServer`**, not WireMock or
  MockWebServer: it does everything these tests need, so no new test dependency.
- **Recorded bodies** follow the shapes in Shopify's 2026-10 docs (the mutation's example, the
  `userErrors` codes, `extensions.cost`). The docs pages I could read don't show a `THROTTLED`
  error body, so `throttled.json` uses the long-standing documented shape
  (`errors[].extensions.code = "THROTTLED"` plus `extensions.cost`). Worth re-recording against a
  development store.

Questions for the owner:

- Stores with several locations: the client uses the first one Shopify returns. Should it be
  configurable?

## How to run

```bash
cd backend && ./mvnw test        # Java 25 and Docker
```
