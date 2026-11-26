// Many buyers race for limited stock. Run: see loadtest/README.md
import http from 'k6/http'
import { check } from 'k6'
import { Counter } from 'k6/metrics'
import exec from 'k6/execution'

const BASE = __ENV.BASE_URL || 'http://localhost:8080'
const STOCK = 500
const json = { 'Content-Type': 'application/json' }

const confirmed = new Counter('orders_confirmed')
const rejected = new Counter('orders_rejected')
const replayed = new Counter('orders_replayed')

export const options = {
  scenarios: {
    buyers: { executor: 'shared-iterations', vus: 200, iterations: 2000, maxDuration: '2m' },
  },
  thresholds: {
    http_req_failed: [{ threshold: 'rate<0.01' }],
    'http_req_duration{name:order}': ['p(95)<500'],
    checks: ['rate==1'],
  },
}

export function setup() {
  const email = `load-${Date.now()}@example.com`
  http.post(`${BASE}/auth/signup`, JSON.stringify({ email, password: 'password123' }), { headers: json })
  const token = http.post(`${BASE}/auth/login`, JSON.stringify({ email, password: 'password123' }), { headers: json }).json('token')
  const auth = { ...json, Authorization: `Bearer ${token}` }
  http.put(`${BASE}/channels/SHOPIFY`, null, { headers: auth })
  const productId = http.post(`${BASE}/products`, JSON.stringify({ sku: 'LOAD-1', name: 'Hot item', onHand: STOCK }), { headers: auth }).json('id')
  return { auth, productId }
}

export default function ({ auth, productId }) {
  // Every tenth buyer retries the previous order, like a channel resending a webhook.
  const n = exec.scenario.iterationInTest
  const id = n % 10 === 9 ? n - 1 : n
  const res = http.post(`${BASE}/orders`, JSON.stringify({
    channel: 'shopify',
    externalOrderId: `LOAD-${id}`,
    items: [{ productId, quantity: 1 }],
  }), { headers: auth, tags: { name: 'order' }, responseCallback: http.expectedStatuses(200, 201, 409) })

  if (res.status === 201) confirmed.add(1)
  else if (res.status === 409) rejected.add(1)
  else if (res.status === 200) replayed.add(1)
  check(res, { 'order answered': r => [200, 201, 409].includes(r.status) })
}

export function teardown({ auth, productId }) {
  const product = http.get(`${BASE}/products/${productId}`, { headers: auth }).json()
  check(product, {
    'never oversold': p => p.reserved <= p.onHand,
    'all stock sold': p => p.reserved === STOCK && p.available === 0,
  })
  console.log(`reserved ${product.reserved} of ${product.onHand}`)
}
