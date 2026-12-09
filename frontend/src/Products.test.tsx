import { render, screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import Products from './Products'
import { data, product } from './fixtures'

function barFor(sku: string) {
  const row = screen.getByText(sku).closest('tr')!
  return row.querySelector<HTMLElement>('.bar')!
}

describe('stock bar', () => {
  it('fills the reserved share of on-hand stock and leaves the rest as available', () => {
    render(<Products data={data({ products: [
      product({ id: 1, sku: 'MUG-BLK', onHand: 12, reserved: 3 }),
      product({ id: 2, sku: 'TEE-M', onHand: 8, reserved: 8 }),
      product({ id: 3, sku: 'CAP-NVY', onHand: 5, reserved: 0 }),
    ] })} refresh={async () => {}} />)

    expect(barFor('MUG-BLK').querySelector('span')!.style.width).toBe('25%')
    expect(barFor('TEE-M').querySelector('span')!.style.width).toBe('100%')
    expect(barFor('CAP-NVY').querySelector('span')!.style.width).toBe('0%')
  })

  it('shows an empty bar for a product with no stock instead of dividing by zero', () => {
    render(<Products data={data({ products: [product({ sku: 'TOTE-01', onHand: 0, reserved: 0 })] })} refresh={async () => {}} />)

    const bar = barFor('TOTE-01')
    expect(bar.classList).toContain('empty')
    expect(bar.querySelector('span')!.style.width).toBe('0%')
    expect(screen.getByText('Out of stock')).toBeTruthy()
  })
})
