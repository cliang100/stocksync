# Progress: Shopify integration and missing features

Branch `overnight/stocksync-shopify`, following `PLAN.md`. All eight steps are done; open questions
for the owner are collected at the end.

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

### 2. Shopify order webhook: done

- `POST /webhooks/shopify/orders-create` (`shopify/ShopifyWebhookController`) takes the body as raw
  bytes and checks `X-Shopify-Hmac-Sha256` (HMAC-SHA256 with `SHOPIFY_API_SECRET`, base64, compared
  with `MessageDigest.isEqual`) before parsing anything. A missing, malformed or wrong signature is a
  401. The route is open in `SecurityConfig` because Shopify signs instead of sending a JWT.
- `shopify/ShopifyOrderImporter` maps line items to the owner's products by SKU (summing repeated
  SKUs) and calls the existing `OrderService.placeOrder` with channel `SHOPIFY` and Shopify's order
  id as `externalOrderId`, so a retried delivery returns the original order.
- Unknown SKUs are skipped and stored in a new `unmatched_order_items` table (migration V8, unique
  per order and SKU so retries add nothing). Demo cleanup deletes them with the account.
- Tests: `ShopifyWebhookTests` (6): valid signature, bad/missing/garbled signature (401, nothing
  reserved), replay (one order, reserved once), unknown SKU, no known SKU, out of stock.

Decisions:

- **Every processed delivery answers 200**, including orders rejected for lack of stock or with no
  known SKU. Shopify retries any non-2xx for days, and a retry can't change the outcome. The body
  says what happened (`status`: `CONFIRMED`, `REJECTED` or `SKIPPED`, plus `skippedSkus`).
- **503 when the owner hasn't signed up yet**, so Shopify's retries deliver the order once they do.
  404 when no store is configured.
- Unmatched items aren't shown in the UI yet; they're in the table and the log.

### 3. Shopify setup docs: done

- `docs/shopify.md`: developer account and development store, the app with the four scopes, the
  protected-customer-data request `read_orders` needs, environment variables, a `curl` to check the
  credentials, the webhook subscription (Render URL or a `cloudflared` tunnel), and how to try the
  whole path without a Shopify account (contract tests, or a hand-signed webhook with `openssl`).
- README: features, diagram, a Shopify section, API and configuration tables, limits and project
  structure now say Shopify is real and Amazon/eBay are simulated. `render.yaml` lists the Shopify
  variables; the Channels page text says which channels are simulated.

Decision, a change from the plan:

- **`SHOPIFY_CLIENT_ID` instead of `SHOPIFY_ACCESS_TOKEN`.** Shopify stopped allowing new custom
  apps in the store admin on 2026-01-01. New apps are made in the Dev Dashboard, and their Admin API
  tokens come from the client credentials grant and last 24 hours, so a token pasted into an
  environment variable would stop working the next day. `shopify/ShopifyAccessToken` asks for a
  token with the client ID and secret, renews it 5 minutes before expiry, and drops it when Shopify
  answers 401. The client secret (`SHOPIFY_API_SECRET`) also verifies webhook signatures. Tested in
  `ShopifyChannelClientTests` (renewal, refused token, refused credentials).

Questions for the owner:

- The webhook subscription in the docs uses the GraphQL `webhookSubscriptionCreate` mutation with
  the `uri` field, or the CLI's `shopify.app.toml`. I couldn't run either against a real store, so
  check the first delivery shows up.

### 4. Frontend tests: done

- Vitest with jsdom and React Testing Library (dev dependencies only); `npm test` runs them and CI
  runs it between lint and build.
- `format.test.ts`: `ago()` at every unit boundary. Writing it showed a bug: 59.9 minutes read
  "60 minutes ago" and 23.9 hours "24 hours ago". `ago()` now rounds before choosing the unit.
- `api.test.ts`: token header, 401 on a signed-in request calls the session-expired handler, 401 on
  sign-in doesn't, the 429 message is shown, field errors, non-JSON errors, network failure, and the
  409 rejected order returned as data.
- `App.test.tsx`: a 401 while signed in goes back to sign-in with "Your session expired."
- `Products.test.tsx`: stock bar widths (25%, 100%, 0%) and the empty bar at zero on hand.
- `Orders.test.tsx`: Place order is disabled while the request is in flight, and a double click
  sends one order (the PR #4 fix).
- `src/test-setup.ts` gives jsdom's `<dialog>` the `showModal`/`close` methods `Drawer` calls.

### 5. Product rename and delete: done

- `PATCH /products/{id}` changes the name and/or SKU (fields left out stay as they are; blank is a
  400). A taken SKU is a 409 through the existing unique constraint. A new SKU marks the product's
  listings dirty, since channels find the listing by SKU.
- `DELETE /products/{id}` runs in one transaction: a conditional
  `DELETE FROM inventory ... WHERE reserved = 0` (so a concurrent reservation either lands first and
  makes this a 409, or waits on the row lock and finds no row), then the channel listings, then the
  product. Another user's product is a 404 for both.
- CORS now allows `PATCH`.
- Frontend: clicking a product's name opens an "Edit product" drawer (the same `Drawer` component
  as "Add product") with SKU and name, and a Delete button that asks for confirmation first. A 409
  shows the server's reason.
- Tests: `ProductEditTests` (8, MockMvc) and three Vitest cases in `Products.test.tsx`.

Decisions:

- **Past orders keep their items.** `order_items.product_id` was already nullable, so deleting sets
  it to NULL on those rows rather than deleting order history or refusing the delete. The API
  returns `productId: null` and the UI says "deleted product". The SKU becomes free to reuse.
- **No soft delete.** The plan asked for removal, and a soft delete would have touched every query.

Questions for the owner:

- Deleting a product leaves its last pushed quantity on the real Shopify store. Should a delete push
  0 first, or is that the seller's business on Shopify?

### 6. Order pagination and real counts: done

- `GET /orders/counts` returns every status with its count (zeros included) from one `GROUP BY`
  over the owner's orders.
- The dashboard's open-order numbers (sidebar, products page, orders page) come from it instead of
  counting the newest 50 orders.
- The orders page shows 20 a page with Newer/Older buttons and "Page n of m"; the page count comes
  from the sum of the counts. The first page arrives with the regular 3-second poll; an older page
  is fetched with `?page=` and fetched again after each poll so its statuses stay current. The
  activity feed uses the newest 20.
- Tests: `ordersArePagedNewestFirst` and `orderCountsCoverEveryOrderAndOnlyTheOwnersOrders` (55
  confirmed orders, so more than the old 50) in `ApiIntegrationTests`; a paging test in
  `Orders.test.tsx`.
- README "Limits" no longer lists the 50-order dashboard.

### 7. Shared rate limits: done

- `common/RateLimiter` keeps its `check(key, limit, window)` signature, so its callers didn't
  change. Each hit is one `INSERT ... ON CONFLICT DO UPDATE ... RETURNING` on a new
  `rate_limits` table (migration V9) that starts a new window once the old one has passed; hits on
  one key queue on its row, so none are lost. A scheduled job deletes expired windows.
- The upsert runs in its own transaction (`REQUIRES_NEW`), so a hit still counts when the caller's
  transaction rolls back, as a failed login's might.
- The table is `UNLOGGED`: no WAL write per request, and a database crash only resets the current
  windows. I haven't checked how Neon treats unlogged tables across compute restarts; at worst
  that resets the windows too.
- Tests: `RateLimiterTests` now runs against Postgres: window reset and `Retry-After`, two limiter
  instances and a restart sharing one count, a rolled-back caller, 40 concurrent hits against a
  limit of 25 (exactly 25 allowed), and eviction.

### 8. Wrap-up: done

- README: features, the Shopify section, API and configuration tables, test counts and list,
  limits, and project structure match the code. It explains how to test the Shopify path without
  an account and links to `docs/shopify.md`.
- I ran the built jar with the frontend and drove it in a headless browser: demo account, rename a
  product, try to delete one with open orders (refused, with the reason shown in the drawer), page 2
  of 25 orders with the right "14 open" count. That run is why the delete error now names the SKU
  rather than the database id.

## What's real now, and what's still simulated

| Part | State |
|---|---|
| Shopify stock push | Real, for the account named by `SHOPIFY_OWNER_EMAIL` once the four variables are set. Untested against a live store (no account from here) |
| Shopify orders | Real webhook with HMAC verification, same caveat |
| Shopify for other accounts, Amazon, eBay | Simulated by `MockChannelClient` |
| Product rename/delete, order paging and counts, shared rate limits | Real, tested |

## Questions for the owner

1. Run through `docs/shopify.md` with a development store; the client and webhook have only met
   recorded responses. In particular, check the first webhook arrives (`webhookSubscriptionCreate`
   with `uri`).
2. Stores with several locations: the client uses the first one. Configurable?
3. Deleting a product leaves its last quantity on Shopify. Push 0 first?
4. Unmatched Shopify line items are only in a table and the log. Worth a UI?
5. I replaced `SHOPIFY_ACCESS_TOKEN` with `SHOPIFY_CLIENT_ID` (step 3 explains why) and added
   `SHOPIFY_OWNER_EMAIL` (step 1). Both differ from the plan.

## How to run

```bash
cd backend && ./mvnw test        # Java 25 and Docker
cd frontend && npm ci && npm run lint && npm test && npm run build
```
