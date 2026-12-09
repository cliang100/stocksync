import type { Data } from './App'
import type { Order, Product } from './api'

export function product(overrides: Partial<Product> = {}): Product {
  const onHand = overrides.onHand ?? 10
  const reserved = overrides.reserved ?? 0
  return { id: 1, sku: 'MUG-BLK', name: 'Black mug', onHand, reserved, available: onHand - reserved, listings: [], ...overrides }
}

export function order(overrides: Partial<Order> = {}): Order {
  return {
    id: 1,
    channel: 'shopify',
    externalOrderId: 'SHOPIFY-1',
    status: 'CONFIRMED',
    createdAt: '2026-12-01T12:00:00Z',
    updatedAt: null,
    items: [],
    ...overrides,
  }
}

export function data(overrides: Partial<Data> = {}): Data {
  return {
    account: { email: 'seller@example.com', verified: true },
    products: [],
    orders: [],
    orderCounts: { CONFIRMED: 0, REJECTED: 0, FULFILLED: 0, CANCELLED: 0 },
    channels: [],
    ...overrides,
  }
}
