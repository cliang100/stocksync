// In development Vite proxies /api to the backend; deployed builds call the backend's URL directly.
const BASE = import.meta.env.VITE_API_URL ?? '/api'
const TOKEN_KEY = 'stocksync_token'
export const ORDER_PAGE_SIZE = 20

export type Channel = 'SHOPIFY' | 'AMAZON' | 'EBAY'

// Orders can also come from the in-store till, which isn't a synced channel.
export const CHANNEL_NAMES: Record<string, string> = { SHOPIFY: 'Shopify', AMAZON: 'Amazon', EBAY: 'eBay', POS: 'In store' }

export interface Listing {
  channel: Channel
  status: 'PENDING' | 'SYNCED' | 'FAILED'
  syncedQuantity: number | null
  syncedAt: string | null
  lastError: string | null
}

export interface Product {
  id: number
  sku: string
  name: string
  onHand: number
  reserved: number
  available: number
  listings: Listing[]
}

export type OrderStatus = 'CONFIRMED' | 'REJECTED' | 'FULFILLED' | 'CANCELLED'

export interface Order {
  id: number
  channel: string
  externalOrderId: string
  status: OrderStatus
  createdAt: string
  updatedAt: string | null
  // productId is null once the product has been deleted
  items: { id: number; productId: number | null; quantity: number }[]
}

export interface Account {
  email: string
  verified: boolean
}

export interface ChannelSummary {
  channel: Channel
  connected: boolean
  synced: number
  pending: number
  failed: number
}

export class ApiError extends Error {
  status: number
  fieldErrors: Record<string, string> | null

  constructor(status: number, message: string, fieldErrors: Record<string, string> | null = null) {
    super(message)
    this.status = status
    this.fieldErrors = fieldErrors
  }
}

export const token = {
  get: () => localStorage.getItem(TOKEN_KEY),
  set: (value: string) => localStorage.setItem(TOKEN_KEY, value),
  clear: () => localStorage.removeItem(TOKEN_KEY),
}

let onUnauthorized = () => {}
export function setUnauthorizedHandler(handler: () => void) {
  onUnauthorized = handler
}

async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
  const headers: Record<string, string> = {}
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  // Auth endpoints are public, and a stale token would get them rejected.
  const current = path.startsWith('/auth/') ? null : token.get()
  if (current) headers.Authorization = `Bearer ${current}`

  let res: Response
  try {
    res = await fetch(BASE + path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) })
  } catch {
    throw new ApiError(0, 'Could not reach the server')
  }

  // Orders answer 409 with the rejected order as the body, so it is still data.
  if (res.status === 409 && path === '/orders') return res.json()

  if (!res.ok) {
    if (res.status === 401 && current) onUnauthorized()
    const err = await res.json().catch(() => null)
    throw new ApiError(res.status, err?.message ?? `Request failed (${res.status})`, err?.fieldErrors ?? null)
  }
  return res.status === 204 ? (undefined as T) : res.json()
}

export const api = {
  signup: (email: string, password: string) => request<{ id: number }>('POST', '/auth/signup', { email, password }),
  login: (email: string, password: string) => request<{ token: string }>('POST', '/auth/login', { email, password }),
  demo: () => request<{ token: string }>('POST', '/auth/demo'),
  verifyEmail: (verifyToken: string) => request<void>('POST', '/auth/verify', { token: verifyToken }),

  account: () => request<Account>('GET', '/account'),
  resendVerification: () => request<void>('POST', '/account/verification-email'),

  products: () => request<Product[]>('GET', '/products'),
  createProduct: (sku: string, name: string, onHand: number) => request<Product>('POST', '/products', { sku, name, onHand }),
  setStock: (id: number, onHand: number) => request<Product>('PUT', `/products/${id}/stock`, { onHand }),
  updateProduct: (id: number, sku: string, name: string) => request<Product>('PATCH', `/products/${id}`, { sku, name }),
  deleteProduct: (id: number) => request<void>('DELETE', `/products/${id}`),

  orders: (page = 0) => request<Order[]>('GET', `/orders?page=${page}&size=${ORDER_PAGE_SIZE}`),
  orderCounts: () => request<Record<OrderStatus, number>>('GET', '/orders/counts'),
  placeOrder: (channel: string, externalOrderId: string, items: { productId: number; quantity: number }[]) =>
    request<Order>('POST', '/orders', { channel, externalOrderId, items }),
  fulfill: (id: number) => request<Order>('POST', `/orders/${id}/fulfill`),
  cancel: (id: number) => request<Order>('POST', `/orders/${id}/cancel`),

  channels: () => request<ChannelSummary[]>('GET', '/channels'),
  connect: (channel: Channel) => request<void>('PUT', `/channels/${channel}`),
  disconnect: (channel: Channel) => request<void>('DELETE', `/channels/${channel}`),
  retry: (channel: Channel) => request<{ retried: number }>('POST', `/channels/${channel}/retry`),
}

const DEMO_PRODUCTS: [string, string, number][] = [
  ['MUG-BLK', 'Black ceramic mug', 40],
  ['TEE-M', 'Logo tee, medium', 25],
  ['TOTE-01', 'Canvas tote bag', 12],
  ['CAP-NVY', 'Navy cap', 3],
]

/** Signs in to a fresh throwaway account and fills it with sample data. */
export async function startDemo() {
  token.set((await api.demo()).token)

  await Promise.all([api.connect('SHOPIFY'), api.connect('AMAZON')])
  const products: Product[] = []
  for (const [sku, name, onHand] of DEMO_PRODUCTS) products.push(await api.createProduct(sku, name, onHand))
  const [mug, tee, , cap] = products
  await api.placeOrder('shopify', 'SHOPIFY-1001', [{ productId: mug.id, quantity: 2 }, { productId: tee.id, quantity: 1 }])
  await api.placeOrder('amazon', 'AMAZON-2001', [{ productId: cap.id, quantity: 2 }])
  await api.placeOrder('amazon', 'AMAZON-2002', [{ productId: cap.id, quantity: 5 }]) // more than is left: rejected
}
