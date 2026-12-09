# StockSync

Inventory and order hub for sellers who list the same products on several sales channels. It keeps one stock count, reserves units atomically when an order arrives from any channel, never oversells under concurrent load, and pushes the current available quantity back to every connected channel.

![Products page with stock levels and per-channel sync status](docs/screenshot.png)

## Features

- **No overselling.** An order reserves stock for all of its items in one transaction, or none of them. Tested with 200 concurrent buyers racing for 500 units ([load test](loadtest/README.md)).
- **Idempotent orders.** Channels retry webhooks. Sending the same `(channel, externalOrderId)` again returns the original order instead of reserving twice.
- **Order lifecycle.** Confirmed orders can be fulfilled (the units leave on-hand stock) or cancelled (the reservation is released).
- **Product editing.** Rename a product or change its SKU, or delete it once no open order holds its stock. Past orders keep their items and quantities.
- **Channel sync.** Connect Shopify, Amazon or eBay, and a background worker keeps each one showing the right available quantity, with retries and backoff when a channel fails. Shopify is a real integration through the Admin GraphQL API ([setup](docs/shopify.md)); Amazon and eBay are simulated.
- **Shopify orders.** A signed `orders/create` webhook places the order through the same idempotent path, so Shopify's retries never reserve twice.
- **Multi-tenant.** Every product, order and channel belongs to the signed-in user. Other users' IDs return 404.
- **Account protection.** Signup and login are rate limited per IP, changes per account, throwaway email domains are refused, and connecting a channel needs a verified email address.
- **Demo mode.** "Try the demo" creates a private sample account, so nobody has to sign up to look around.

## Stack

| Layer | Technology |
|---|---|
| Backend | Java 25, Spring Boot 4, Spring Security (JWT), Spring Data JPA, Flyway |
| Database | PostgreSQL 17 |
| Frontend | React 19, TypeScript, Vite |
| Testing | JUnit 5, Testcontainers, MockMvc, Vitest, React Testing Library, Postman/Newman, k6 |
| Infra | Docker, GitHub Actions, Render, Neon, Netlify |

## How it works

```mermaid
flowchart LR
    UI[React dashboard] -->|REST + JWT| API[Spring Boot API]
    CH[Sales channel] -->|POST /orders| API
    SH[Shopify] -->|signed orders/create webhook| API
    API -->|reserve, release, ship| DB[(PostgreSQL)]
    W[Sync worker] -->|claim due listings| DB
    W -->|inventorySetQuantities| SH
    W -->|push available qty| MC[Amazon / eBay<br/>simulated]
```

### Reserving stock

Each product has one `inventory` row with `on_hand` and `reserved`. Reserving is a single conditional update:

```sql
UPDATE inventory SET reserved = reserved + :qty
WHERE product_id = :id AND on_hand - reserved >= :qty
```

If it matches no row, there isn't enough stock and the whole order rolls back. The row lock makes concurrent orders for the same product take turns, so two orders can never both take the last unit. Database `CHECK` constraints (`reserved <= on_hand`, no negatives) back this up. Multi-item orders lock products in ID order, so two orders can't deadlock each other.

### Idempotency

`(owner_id, channel, external_order_id)` is unique. A replay finds the existing order and returns it with `200`. If two copies arrive at the same moment, one insert wins and the other hits the unique constraint and returns the winner.

| Response | Meaning |
|---|---|
| `201 Created` | Stock reserved, order confirmed |
| `409 Conflict` | Not enough stock, order recorded as rejected |
| `200 OK` | This order was already placed; here's the original result |

### Fulfill and cancel

Changing an order's status is a conditional update (`... WHERE status = 'CONFIRMED'`), so a fulfill and a cancel racing on the same order can't both apply. Fulfilling lowers `on_hand` and `reserved` together. Cancelling only lowers `reserved`.

### Channel sync

Each product has one row in `channel_listings` per connected channel.

1. Any change to available stock bumps that listing's `dirty_seq` **in the same transaction** as the change, so the change and the need to push it commit together or not at all.
2. A scheduled worker claims due listings with `FOR UPDATE SKIP LOCKED`, reading the current available quantity in the same statement. Several workers can run at once without claiming the same listing.
3. It pushes the quantity to the channel outside any transaction, then records the `dirty_seq` it pushed. The listing is marked synced only if `dirty_seq` hasn't moved since the claim; otherwise it goes out again.
4. Failed pushes retry after 2, 4, 8... seconds (capped at 5 minutes) and are marked failed after six attempts. They can be retried from the UI.

Ten stock changes in a row become one push of the latest number. A worker that crashes mid-push loses its 30-second claim, and the listing becomes due again.

### Shopify

One deployment connects to one Shopify store, owned by the account named in `SHOPIFY_OWNER_EMAIL`. That account's Shopify pushes go to the real store; every other account's Shopify channel, and Amazon and eBay for everyone, go to `MockChannelClient`, which fails 10% of pushes on purpose so retries are visible. Without the Shopify variables, everything is simulated.

- **Pushing stock.** `ShopifyChannelClient` finds the variant by SKU and the store's location, then sets the `available` quantity with `inventorySetQuantities` (API version pinned to `2026-10`). Each push carries its own idempotency key, reused if it's resent after throttling.
- **Throttling.** A `429` waits for `Retry-After`, and a `THROTTLED` error waits until Shopify's cost bucket has refilled enough, up to 10 seconds twice. After that, and for every other error, the push fails and the worker's backoff takes over.
- **Credentials.** The app asks for its own 24-hour access token with its client ID and secret (the client credentials grant) and gets a new one before it runs out.
- **Orders.** `POST /webhooks/shopify/orders-create` checks `X-Shopify-Hmac-Sha256` (HMAC-SHA256 of the raw body with the app secret, compared in constant time) before parsing, then places the order with Shopify's order ID as `externalOrderId`. Line items with unknown SKUs are skipped and recorded in `unmatched_order_items`. Once the signature is valid the answer is `200` even for an order rejected for lack of stock, since Shopify would otherwise retry it for days.

### Accounts

- **Rate limits.** 5 signups an hour and 10 logins a minute per IP address, and 120 changes (POST, PUT, PATCH, DELETE) a minute per signed-in account, so a script on a free demo account can't flood the database. Over that, the API answers `429` with `Retry-After`. Counts are fixed windows in Postgres, one upsert per hit, so they survive restarts and every instance shares them.
- **Disposable emails.** Signup refuses addresses at about 40 common throwaway providers, and their subdomains.
- **Email verification.** Signup emails a one-time link that lasts 24 hours. Only a SHA-256 hash of the token is stored, so a database leak doesn't expose working links. New accounts can sign in and look around right away, like Slack or GitHub, but connecting a sales channel returns `403` until the address is verified. Verification emails can be resent 3 times an hour, and each resend replaces the old link.
- **Demo accounts** are created by the server (`POST /auth/demo`) and start out verified, since there's no inbox behind them. A job deletes each one, with everything in it, a day later.

## API

All endpoints except `/auth/*`, `/actuator/health` and the Shopify webhook need `Authorization: Bearer <token>` from `/auth/login`. Errors use one shape: `{ status, error, message, fieldErrors }`.

| Method | Path | Description |
|---|---|---|
| `POST` | `/auth/signup` | Create an account |
| `POST` | `/auth/login` | Get a JWT (valid 1 hour) |
| `POST` | `/auth/verify` | Verify an email with the token from the link |
| `POST` | `/auth/demo` | Create a demo account and get its JWT |
| `GET` | `/account` | The signed-in user's email and verification status |
| `POST` | `/account/verification-email` | Send a new verification link |
| `GET` | `/products` | List products with stock and channel status |
| `POST` | `/products` | Create a product with starting stock |
| `GET` | `/products/{id}` | Get one product |
| `PUT` | `/products/{id}/stock` | Set on-hand stock (409 if below reserved) |
| `PATCH` | `/products/{id}` | Change the name or SKU (409 if the SKU is taken; a new SKU is pushed to every channel) |
| `DELETE` | `/products/{id}` | Delete a product with its stock and listings (409 while open orders hold some of it) |
| `POST` | `/orders` | Place an order (see responses above) |
| `GET` | `/orders?page=&size=` | List orders, newest first (up to 100 a page) |
| `GET` | `/orders/counts` | How many orders are in each status |
| `GET` | `/orders/{id}` | Get one order |
| `POST` | `/orders/{id}/fulfill` | Ship a confirmed order |
| `POST` | `/orders/{id}/cancel` | Cancel a confirmed order |
| `GET` | `/channels` | Channels with connection status and sync counts |
| `PUT` | `/channels/{channel}` | Connect `SHOPIFY`, `AMAZON` or `EBAY` (needs a verified email) |
| `DELETE` | `/channels/{channel}` | Disconnect |
| `POST` | `/channels/{channel}/retry` | Retry failed pushes |
| `POST` | `/webhooks/shopify/orders-create` | Shopify order webhook (signed with the app secret, no JWT) |

## Running locally

Needs Java 25, Node 24 and Docker.

```bash
docker compose up -d db mailpit
cd backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev   # API on :8080
cd frontend && npm install && npm run dev                             # UI on :5173
```

Or run the backend in Docker too: `docker compose --profile full up --build`.

Emails don't leave your machine: Mailpit catches them, and you can read them at http://localhost:8025 to click verification links.

The `dev` profile supplies a development JWT secret and points email at Mailpit. Without it the app refuses to start, so a deployment can't run on a known key by accident.

### Configuration

| Variable | Default | Purpose |
|---|---|---|
| `JWT_SECRET` | none, required | HS256 signing key, at least 32 bytes |
| `DATABASE_URL` | `jdbc:postgresql://localhost:5434/stocksync` | JDBC URL |
| `DATABASE_USERNAME` | `stocksync` | Database user |
| `DATABASE_PASSWORD` | `stocksync` | Database password |
| `PORT` | `8080` | HTTP port |
| `APP_URL` | `http://localhost:5173` | Frontend address: verification links point to it, and it's the only origin allowed to call the API (CORS) |
| `MAIL_FROM` | `StockSync <no-reply@stocksync.dev>` | Sender of verification emails |
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | unset | SMTP server. Without a host, verification links are written to the log instead of emailed |
| `SHOPIFY_SHOP`, `SHOPIFY_CLIENT_ID`, `SHOPIFY_API_SECRET`, `SHOPIFY_OWNER_EMAIL` | unset | A real Shopify store, its app's credentials, and the StockSync account it belongs to. All four or none; see [docs/shopify.md](docs/shopify.md) |

## Tests

```bash
cd backend && ./mvnw test     # needs Docker for Testcontainers
```

92 tests, most of them against a real PostgreSQL in Testcontainers:

- **API:** auth, validation, error responses, ownership checks, idempotent replays, fulfill and cancel, paging and per-status order counts, renaming and deleting products (refused while open orders hold stock; past orders keep their items).
- **Accounts:** rate limits per IP and per account (shared between instances, counted even when the request fails), CORS, disposable domains, the verification flow (links work once, expire, and are replaced on resend; channels stay locked until verified), and demo accounts being deleted after a day.
- **Concurrency:** 200 threads racing for 10 units, 50 identical orders at once, a fulfill and a cancel racing on the same order.
- **Channel sync:** a change landing during a push is sent again, many changes collapse into one push, retries give up after six attempts, an unexpected error counts as a failed attempt without stopping the batch, parallel workers push each listing exactly once.
- **Shopify:** contract tests run the client against a local fake server answering with recorded Shopify responses (the `inventorySetQuantities` request, exact-SKU variant lookup, token renewal, `429` and cost-based throttling, `userErrors`, a refused token, a dead connection). Webhook tests cover a valid signature, bad and missing signatures, a replayed delivery, unknown SKUs and an order that can't be filled. None of this needs a Shopify account; [docs/shopify.md](docs/shopify.md#trying-it-without-a-shopify-account) also shows how to send a signed webhook to a local backend by hand.
- **Schema:** the database constraints themselves.

```bash
cd frontend && npm test       # Vitest and React Testing Library
```

The frontend tests cover relative-time formatting, the API client's error handling (an expired session, rate limits, validation errors, an unreachable server), the stock bar's reserved and available widths, editing and deleting a product, paging through orders, and the place-order button staying disabled while an order is in flight.

CI also runs the Postman collection against the built jar, lints, tests and builds the frontend, audits npm dependencies, and builds the Docker image. The [load test](loadtest/README.md) runs separately.

## Deploying

Free tiers that don't expire: the API on Render, Postgres on Neon, the UI on Netlify.

1. **Neon:** create a project and copy the connection details. The JDBC URL is `jdbc:postgresql://<host>/<database>?sslmode=require`; the user and password go in their own variables.
2. **Render:** create a Blueprint from this repo. `render.yaml` builds `backend/Dockerfile`, generates `JWT_SECRET`, and asks for the database variables, `APP_URL` (the Netlify URL) and SMTP settings. Flyway creates the tables on first start.
   - For email, [Resend](https://resend.com)'s free tier works over SMTP: host `smtp.resend.com`, port `587`, username `resend`, password an API key. Sending from your own domain needs DNS records; until then, leave the SMTP variables unset and the links go to the Render log.
3. **Netlify:** create a site with base directory `frontend` and set `BACKEND_URL` to the Render URL. The build points the app at it and adds it to the Content-Security-Policy. The browser calls the backend directly rather than through a Netlify proxy, so rate limits see each visitor's own IP; the backend only accepts cross-origin calls from `APP_URL`.

Render's free instance sleeps after 15 minutes without traffic, so the first request after that takes about a minute, and the sync worker pauses while it sleeps.

## Limits

- Shopify is real, Amazon and eBay are simulated. Amazon's SP-API needs a paid seller account.
- One deployment connects to one Shopify store, for one account, and uses the store's first location. Supporting many sellers would need Shopify's OAuth install flow and a token per shop.
- Each product has one stock count; there are no warehouses or locations.
- The JWT lives in `localStorage` and lasts an hour, with no refresh token. An httpOnly cookie would resist XSS better.
- The disposable-domain list is short and static. New throwaway providers appear daily, so it only stops casual use.
- All buyers of one product queue on its inventory row. That's the price of the no-oversell guarantee. Orders for different products don't wait on each other.

## Project structure

```
backend/src/main/java/com/stocksync/stocksync/
  auth/        signup and login
  security/    JWT config and the 401 response
  product/     products and stock
  inventory/   atomic reserve, release, ship and set-stock queries
  order/       placing, fulfilling and cancelling orders
  sync/        channel connections, sync worker, mock channel client
  shopify/     Shopify client, access tokens and order webhook
  common/      error responses
backend/src/main/resources/db/migration/   Flyway migrations
frontend/src/  React dashboard (api.ts is the API client)
postman/       smoke tests run in CI
loadtest/      k6 oversell test and results
```
