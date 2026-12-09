# Connecting a real Shopify store

StockSync pushes available stock to one Shopify store and takes that store's orders from a
webhook. Everything below is free: a development store costs nothing and never takes real
payments. Amazon and eBay stay simulated.

Only one StockSync account is connected to the store: the one whose email you put in
`SHOPIFY_OWNER_EMAIL`. Every other account, demo accounts included, keeps a simulated Shopify
channel, so visitors can't write to your store.

## 1. Create a developer account and a development store

1. Sign up for a free account at https://dev.shopify.com/dashboard/ (Shopify's Dev Dashboard; an
   existing Partner account works too).
2. In the Dev Dashboard, open **Stores** in the left sidebar, click **Create store**, choose
   **Dev** as the store type, give it a name (this becomes `your-store.myshopify.com` and can't be
   changed) and click **Create store**.
3. In the new store's admin, add a product or two and give each variant a **SKU**. StockSync
   matches products by SKU, so use the same SKUs as your StockSync products.

## 2. Create the app

Since January 2026 Shopify no longer lets you create custom apps in the store admin
(**Settings → Apps → Develop apps**); new apps are made in the Dev Dashboard. Their access tokens
last 24 hours, so StockSync asks for its own tokens with the app's client ID and secret rather
than taking a fixed token.

1. In the Dev Dashboard, open **Apps**, click **Create app**, choose **Start from Dev Dashboard**,
   name it (for example `StockSync`) and click **Create**.
2. On the app's **Versions** page, create a version:
   - **App URL**: keep the default Shopify offers.
   - **Allowed redirection URL(s)**: leave empty.
   - **Webhooks API version**: `2026-10`, the version StockSync is pinned to.
   - **Scopes**: `read_inventory`, `write_inventory`, `read_orders`, `read_locations`.
   - Click **Release**.
3. Orders are protected customer data, so `read_orders` also needs a request: open the app's
   **Settings → Access requests → Protected customer data → Manage**, select the order data and
   save.
4. Install the app: open the app, click **Install app**, pick your development store and click
   **Install**. The store must belong to the same Dev Dashboard organization as the app.
5. On the app's **Settings** page, copy the **Client ID** and **Client secret**.

## 3. Set the environment variables

| Variable | Value |
|---|---|
| `SHOPIFY_SHOP` | `your-store.myshopify.com` |
| `SHOPIFY_CLIENT_ID` | The app's client ID |
| `SHOPIFY_API_SECRET` | The app's client secret. It also verifies webhook signatures |
| `SHOPIFY_OWNER_EMAIL` | The email of the StockSync account that owns the store |

Set all four or none: with some missing, the backend refuses to start and names the missing ones.

- **Render:** add them under the service's **Environment** tab (they're listed in `render.yaml`
  without values), then redeploy.
- **Locally:** export them before `./mvnw spring-boot:run -Dspring-boot.run.profiles=dev`.

Check that the credentials work before going further (replace the placeholders):

```bash
curl -s -X POST "https://your-store.myshopify.com/admin/oauth/access_token" \
  -H "Content-Type: application/x-www-form-urlencoded" \
  -d "grant_type=client_credentials&client_id=$SHOPIFY_CLIENT_ID&client_secret=$SHOPIFY_API_SECRET"
```

The answer holds an `access_token` and `"expires_in": 86399`. A `shop_not_permitted` error means
the store and the app are in different organizations.

## 4. Push stock

1. Sign up in StockSync with `SHOPIFY_OWNER_EMAIL` and verify the email.
2. Create products with the same SKUs as in Shopify, then connect **Shopify** on the Channels page.
3. Within a few seconds each product's Shopify status turns **synced**, and the store admin shows
   the new quantity at the store's first location, with the reason "Inventory correction".

A failed push shows its reason when you hover over the product's Shopify status, for example "No
Shopify variant has SKU MUG-RED", and is retried with backoff like any other channel.

## 5. Receive orders

The backend must be reachable from the internet:

- **Render:** `https://<your-service>.onrender.com`.
- **Locally:** start a free Cloudflare tunnel with `cloudflared tunnel --url http://localhost:8080`
  and use the `https://….trycloudflare.com` address it prints. It changes on every start.

Subscribe the app to `orders/create` with that address. With a token from the `curl` in step 3:

```bash
curl -s -X POST "https://your-store.myshopify.com/admin/api/2026-10/graphql.json" \
  -H "Content-Type: application/json" \
  -H "X-Shopify-Access-Token: <access_token>" \
  -d '{"query":"mutation { webhookSubscriptionCreate(topic: ORDERS_CREATE, webhookSubscription: {uri: \"https://<your-backend>/webhooks/shopify/orders-create\"}) { webhookSubscription { id } userErrors { field message } } }"}'
```

If you use the Shopify CLI instead, the same subscription goes in `shopify.app.toml`:

```toml
[webhooks]
api_version = "2026-10"

[[webhooks.subscriptions]]
topics = ["orders/create"]
uri = "https://<your-backend>/webhooks/shopify/orders-create"
```

Webhooks the app subscribes to are signed with its client secret, which is why
`SHOPIFY_API_SECRET` verifies them. Don't create the webhook under the store's **Settings →
Notifications**: those may be signed with a different key and would be refused with a 401.

Place a test order in the store (the development store's Bogus Gateway takes card number `1`). It
appears on StockSync's Orders page with channel `SHOPIFY`, and its units are reserved. Shopify
retries deliveries that fail; a retry returns the original order instead of reserving twice. Line
items whose SKU matches no product are skipped, logged, and stored in the `unmatched_order_items`
table.

## Trying it without a Shopify account

The contract tests run the client and webhook against recorded Shopify responses:

```bash
cd backend && ./mvnw test -Dtest='Shopify*'
```

To send a signed webhook to a local backend by hand, start it with made-up credentials. Stock
pushes to the fake store fail and retry, but the webhook works:

```bash
export SHOPIFY_SHOP=example.myshopify.com SHOPIFY_CLIENT_ID=local SHOPIFY_API_SECRET=local-secret SHOPIFY_OWNER_EMAIL=you@example.com
cd backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
```

Sign up as `you@example.com`, create products with SKUs `IPOD2008RED` and `IPOD2008BLACK`, then:

```bash
BODY=$(cat backend/src/test/resources/shopify/orders-create.json)
SIG=$(printf '%s' "$BODY" | openssl dgst -sha256 -hmac local-secret -binary | base64)
curl -i -X POST http://localhost:8080/webhooks/shopify/orders-create \
  -H "Content-Type: application/json" -H "X-Shopify-Hmac-Sha256: $SIG" --data-binary "$BODY"
```

Send it twice: the second answer has `"replay": true` and the same `orderId`.
