# Load test: no overselling under contention

`oversell.js` creates a demo account, creates one product with 500 units, and sends 2,000 orders for it from 200 concurrent buyers. Every tenth request repeats the previous order ID, like a channel resending a webhook. At the end it checks that exactly 500 units were reserved.

```bash
docker compose --profile full up -d --build
docker run --rm --network host -v "$PWD/loadtest:/scripts" grafana/k6:1.4.2 run /scripts/oversell.js
```

The compose file lifts the per-account write limit (120 a minute by default) for this. Set `BASE_URL` with `-e BASE_URL=https://...` to point it at a deployed backend, after setting `STOCKSYNC_RATELIMIT_WRITESPERMINUTE=100000` there too.

## Results

Laptop (WSL2, Docker), backend and Postgres 17 in containers, 2026-11-25:

| Run | Confirmed | Rejected | Replays | Oversold | Requests/s | p95 |
|---|---|---|---|---|---|---|
| Cold JVM | 500 | 1,300 | 200 | 0 | 727 | 827 ms |
| Warm | 500 | 1,300 | 200 | 0 | 1,392 | 305 ms |
| Warm | 500 | 1,300 | 200 | 0 | 1,308 | 350 ms |

Every run sold exactly the 500 units in stock and answered every replay with the original order.

All 200 buyers want the same inventory row, so their reservations queue on one row lock. That's the cost of the guarantee, and it's the worst case: orders for different products don't wait on each other.
