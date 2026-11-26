# StockSync

Inventory and order hub for sellers who list the same products on several sales channels. It keeps one stock count, reserves units atomically when an order arrives from any channel, never oversells under concurrent load, and pushes the current available quantity back to every connected channel.

![Products page with stock levels and per-channel sync status](docs/screenshot.png)

## Features

- **No overselling.** An order reserves stock for all of its items in one transaction, or none of them. Tested with 200 concurrent buyers racing for 500 units ([load test](loadtest/README.md)).
- **Idempotent orders.** Channels retry webhooks. Sending the same `(channel, externalOrderId)` again returns the original order instead of reserving twice.
- **Order lifecycle.** Confirmed orders can be fulfilled (the units leave on-hand stock) or cancelled (the reservation is released).
- **Channel sync.** Connect Shopify, Amazon or eBay (simulated), and a background worker keeps each one showing the right available quantity, with retries and backoff when a channel fails.
- **Multi-tenant.** Every product, order and channel belongs to the signed-in user. Other users' IDs return 404.
- **Demo mode.** "Try the demo" creates a private sample account, so nobody has to sign up to look around.

## Stack

| Layer | Technology |
|---|---|
| Backend | Java 25, Spring Boot 4, Spring Security (JWT), Spring Data JPA, Flyway |
| Database | PostgreSQL 17 |
| Frontend | React 19, TypeScript, Vite |
| Testing | JUnit 5, Testcontainers, MockMvc, Postman/Newman, k6 |
| Infra | Docker, GitHub Actions, Render, Neon, Netlify |

## How it works

```mermaid
flowchart LR
    UI[React dashboard] -->|/api| API[Spring Boot API]
    CH[Sales channel webhook] -->|POST /orders| API
    API -->|reserve, release, ship| DB[(PostgreSQL)]
    W[Sync worker] -->|claim due listings| DB
    W -->|push available qty| MC[Shopify / Amazon / eBay<br/>simulated]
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

Ten stock changes in a row become one push of the latest number. A worker that crashes mid-push loses its 30-second claim, and the listing becomes due again. Channels are simulated by `MockChannelClient`, which fails 10% of pushes on purpose so retries are visible.

## API

All endpoints except `/auth/*` and `/actuator/health` need `Authorization: Bearer <token>` from `/auth/login`. Errors use one shape: `{ status, error, message, fieldErrors }`.

| Method | Path | Description |
|---|---|---|
| `POST` | `/auth/signup` | Create an account |
| `POST` | `/auth/login` | Get a JWT (valid 1 hour) |
| `GET` | `/products` | List products with stock and channel status |
| `POST` | `/products` | Create a product with starting stock |
| `GET` | `/products/{id}` | Get one product |
| `PUT` | `/products/{id}/stock` | Set on-hand stock (409 if below reserved) |
| `POST` | `/orders` | Place an order (see responses above) |
| `GET` | `/orders?page=&size=` | List orders, newest first |
| `GET` | `/orders/{id}` | Get one order |
| `POST` | `/orders/{id}/fulfill` | Ship a confirmed order |
| `POST` | `/orders/{id}/cancel` | Cancel a confirmed order |
| `GET` | `/channels` | Channels with connection status and sync counts |
| `PUT` | `/channels/{channel}` | Connect `SHOPIFY`, `AMAZON` or `EBAY` |
| `DELETE` | `/channels/{channel}` | Disconnect |
| `POST` | `/channels/{channel}/retry` | Retry failed pushes |

## Running locally

Needs Java 25, Node 24 and Docker.

```bash
docker compose up -d db
cd backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev   # API on :8080
cd frontend && npm install && npm run dev                             # UI on :5173
```

Or run the backend in Docker too: `docker compose --profile full up --build`.

The `dev` profile supplies a development JWT secret. Without it the app refuses to start, so a deployment can't run on a known key by accident.

### Configuration

| Variable | Default | Purpose |
|---|---|---|
| `JWT_SECRET` | none, required | HS256 signing key, at least 32 bytes |
| `DATABASE_URL` | `jdbc:postgresql://localhost:5434/stocksync` | JDBC URL |
| `DATABASE_USERNAME` | `stocksync` | Database user |
| `DATABASE_PASSWORD` | `stocksync` | Database password |
| `PORT` | `8080` | HTTP port |

## Tests

```bash
cd backend && ./mvnw test     # needs Docker for Testcontainers
```

43 tests, most of them against a real PostgreSQL in Testcontainers:

- **API:** auth, validation, error responses, ownership checks, idempotent replays, fulfill and cancel.
- **Concurrency:** 200 threads racing for 10 units, 50 identical orders at once, a fulfill and a cancel racing on the same order.
- **Channel sync:** a change landing during a push is sent again, many changes collapse into one push, retries give up after six attempts, parallel workers push each listing exactly once.
- **Schema:** the database constraints themselves.

CI also runs the Postman collection against the built jar, lints and builds the frontend, audits npm dependencies, and builds the Docker image. The [load test](loadtest/README.md) runs separately.

## Deploying

Free tiers that don't expire: the API on Render, Postgres on Neon, the UI on Netlify.

1. **Neon:** create a project and copy the connection details. The JDBC URL is `jdbc:postgresql://<host>/<database>?sslmode=require`; the user and password go in their own variables.
2. **Render:** create a Blueprint from this repo. `render.yaml` builds `backend/Dockerfile`, generates `JWT_SECRET`, and asks for the three database variables. Flyway creates the tables on first start.
3. **Netlify:** create a site with base directory `frontend` and set `BACKEND_URL` to the Render URL. The build writes a redirect that proxies `/api/*` to the backend, so the browser only talks to one origin and CORS isn't needed.

Render's free instance sleeps after 15 minutes without traffic, so the first request after that takes about a minute, and the sync worker pauses while it sleeps.

## Limits

- Channels are simulated. A real integration would need one client per marketplace API, plus OAuth.
- Each product has one stock count; there are no warehouses or locations.
- The JWT lives in `localStorage` and lasts an hour, with no refresh token. An httpOnly cookie would resist XSS better.
- Login has no rate limit.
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
  common/      error responses
backend/src/main/resources/db/migration/   Flyway migrations
frontend/src/  React dashboard (api.ts is the API client)
postman/       smoke tests run in CI
loadtest/      k6 oversell test and results
```
