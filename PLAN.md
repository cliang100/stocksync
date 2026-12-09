# Overnight plan: StockSync, from demo to real integration

StockSync is an inventory and order hub for sellers on several marketplaces (Java 25, Spring Boot 4, Postgres, React 19 + TypeScript). The core is done and audited: no-oversell reservations, idempotent orders, a sync worker that pushes stock to channels, multi-tenant auth, 55 backend tests, CI green. Channels are simulated (`sync/MockChannelClient.java` behind `sync/ChannelClient.java`).

Goal: close the gaps a reviewer would spot, in order of value: a real Shopify integration that only needs credentials to go live, frontend tests, and the missing product and order features listed under "Limits" in the README.

## How to work (read this first)

You're running unattended overnight in a cloud session. Nobody will answer questions, so make reasonable calls, write them down in `PROGRESS.md`, and keep going.

- **Branch:** work on `overnight/stocksync-shopify`, branched off `main`. Never push to `main`. Open a draft PR to `main` after the first step and keep pushing to it.
- **Commits:** one logical change per commit, tests passing at every commit. Push after every commit so nothing is lost if the session stops on a usage limit. If you're resuming, read `PROGRESS.md` and `git log` first and continue where it stopped.
- **Git identity** (set before the first commit): `git config user.name "Christopher Liang"` and `git config user.email "98251425+cliang100@users.noreply.github.com"`. No `Co-Authored-By` or "Generated with" lines in commits or PRs.
- **Code style:** it must read as hand-written by a careful engineer. No comments that narrate the code, no banner comments, no emoji, no speculative abstractions, options or "for later" code. Comment only the non-obvious why. Prefer the standard library and existing code; never add a dependency for a few lines. Known shortcuts get `// shortcut: <limit>, <when to upgrade>`.
- **Tests:** every non-trivial piece of logic gets a test. Run the full test suite and linters before each commit.
- **`PROGRESS.md`** at the repo root: for each step, done / skipped (and why) / questions for the owner, plus how to run what exists so far. Update it in the same commit as the step.
- **Off limits:** secrets, deploys, paid services, creating accounts, force-pushing, touching other repos. If a step needs one of these, stub it, document what the owner must do, and move on.
- **Stuck** on one thing for long? Write down what you tried in `PROGRESS.md` and go to the next step.
- **Done** when every step is finished or written up, the README is accurate, and the PR description summarizes what was built, how it was tested, and what's left.
- Delete the `overnight/stocksync-shopify` branch only after the owner merges; don't delete branches yourself.

## Setup

- Read `README.md` (Run locally, Limits, Project structure) and `docs/`.
- Backend tests use Testcontainers, so they need Docker. Check whether Docker works in this environment first. If it doesn't, run what you can (unit tests, compile, frontend), say so at the top of `PROGRESS.md` and the PR, and lean on CI (`.github/workflows/ci.yml` runs on the PR) to prove the backend.
- Frontend: `cd frontend && npm ci && npm run lint && npm run build`.

## Steps

1. **Shopify channel client.** Add `ShopifyChannelClient` implementing `ChannelClient`. Push available quantity with the Admin GraphQL API (`inventorySetQuantities` against the shop's location, idempotent per push, API version pinned in config). Handle 429 throttling (respect `Retry-After` / the cost-based throttle) and map errors to `ChannelPushException` so the existing retry and backoff in `SyncWorker` apply. Credentials (`SHOPIFY_SHOP`, `SHOPIFY_ACCESS_TOKEN`, `SHOPIFY_API_SECRET`) come from environment variables; without them the Shopify channel stays on the mock client. Contract tests against a fake HTTP server (WireMock or OkHttp `MockWebServer`, test scope only) with recorded request and response bodies taken from Shopify's docs.
2. **Shopify order webhook.** `POST /webhooks/shopify/orders-create`: verify `X-Shopify-Hmac-Sha256` (HMAC-SHA256 of the raw body with the API secret, constant-time compare) before parsing; map the order to the existing idempotent place-order path using Shopify's order id as `externalOrderId`, so webhook retries return the original order. Unknown SKUs are recorded and skipped, not a 500. Tests: valid signature, bad signature (401), replay (same order once), unknown SKU.
3. **`docs/shopify.md`.** Exact steps for the owner: free Partner account → development store → custom app with `read_inventory`, `write_inventory`, `read_orders`, `read_locations` → token → env vars → webhook URL (Render URL, or a `cloudflared` tunnel locally). Update the README so "channels are simulated" says Shopify is real and Amazon/eBay are simulated.
4. **Frontend tests.** Vitest + React Testing Library: `format.ts`, the `api.ts` error paths (401 → session expired, 429 message), the stock bar in `Products.tsx` (reserved vs available widths), and the place-order button disabling while busy (the double-order bug fixed in PR #4). Add `npm test` to CI.
5. **Product rename and delete.** Backend: `PATCH /products/{id}` (name, SKU with the duplicate check) and `DELETE /products/{id}`, which returns 409 if the product has open reservations and otherwise removes the product, its inventory and listings in one transaction. Owner-scoped like everything else (another user's id → 404). MockMvc tests for each case. Frontend: edit and delete in the existing drawer, with a confirm step.
6. **Order pagination and real counts.** Backend: an endpoint for open-order counts per status, so the dashboard stops counting from the 50 newest orders. Frontend: paged order list using the API's `page` parameter. Update the README "Limits" section.
7. **Shared rate limits (stretch).** Rate-limit counters currently live in memory, so they reset on restart and don't work across instances. Move them to Postgres (one upsert per hit with a fixed window), behind the same interface, with a test. Skip it if anything above is unfinished.
8. **Wrap up.** README accurate (features, limits, how to test the Shopify path without an account), `PROGRESS.md` complete, and a PR description listing what's real now vs still simulated.

## Out of scope

Amazon SP-API (paid account), eBay, deploys, the JWT storage change, UI redesign (done on 2026-12-06), rewriting git history.
