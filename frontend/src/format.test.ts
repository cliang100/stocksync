import { describe, expect, it } from 'vitest'
import { ago, itemsText } from './format'

const now = Date.parse('2026-12-01T12:00:00Z')
const before = (seconds: number) => new Date(now - seconds * 1000).toISOString()

describe('ago', () => {
  it('counts seconds for the first minute', () => {
    expect(ago(before(0), now)).toBe('now')
    expect(ago(before(12), now)).toBe('12 seconds ago')
    expect(ago(before(59), now)).toBe('59 seconds ago')
  })

  it('rounds before choosing the unit, so it never says 60 minutes or 24 hours', () => {
    expect(ago(before(60), now)).toBe('1 minute ago')
    expect(ago(before(3569), now)).toBe('59 minutes ago')
    expect(ago(before(3599), now)).toBe('1 hour ago')
    expect(ago(before(3600), now)).toBe('1 hour ago')
    expect(ago(before(86399), now)).toBe('yesterday')
    expect(ago(before(86400), now)).toBe('yesterday')
    expect(ago(before(3 * 86400), now)).toBe('3 days ago')
  })
})

describe('itemsText', () => {
  it('names items by SKU, and says when a product is gone', () => {
    const skuById = new Map([[1, 'MUG-BLK']])

    expect(itemsText([{ productId: 1, quantity: 2 }, { productId: 9, quantity: 1 }, { productId: null, quantity: 3 }], skuById))
      .toBe('2 × MUG-BLK, 1 × #9, 3 × deleted product')
  })
})
