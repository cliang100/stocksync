import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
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

describe('editing a product', () => {
  function stubFetch(status: number, body?: unknown) {
    const fetch = vi.fn(async () => new Response(body === undefined ? null : JSON.stringify(body), { status }))
    vi.stubGlobal('fetch', fetch)
    return fetch
  }

  function openEditor() {
    const refresh = vi.fn(async () => {})
    render(<Products data={data({ products: [product({ id: 3, sku: 'MUG-BLK', name: 'Black mug' })] })} refresh={refresh} />)
    fireEvent.click(screen.getByRole('button', { name: 'Black mug' }))
    return { refresh, drawer: within(screen.getByRole('dialog', { name: 'Edit product' })) }
  }

  it('saves a new name and SKU', async () => {
    const fetch = stubFetch(200, product({ id: 3 }))
    const { refresh, drawer } = openEditor()

    fireEvent.change(drawer.getByLabelText('Name'), { target: { value: ' Matte mug ' } })
    fireEvent.change(drawer.getByLabelText('SKU'), { target: { value: 'MUG-MATTE' } })
    fireEvent.click(drawer.getByRole('button', { name: 'Save' }))

    await waitFor(() => expect(refresh).toHaveBeenCalledOnce())
    expect(fetch).toHaveBeenCalledWith('/api/products/3', expect.objectContaining({
      method: 'PATCH',
      body: JSON.stringify({ sku: 'MUG-MATTE', name: 'Matte mug' }),
    }))
  })

  it('asks before deleting', async () => {
    const fetch = stubFetch(204)
    const { refresh, drawer } = openEditor()

    fireEvent.click(drawer.getByRole('button', { name: 'Delete…' }))
    expect(fetch).not.toHaveBeenCalled()
    fireEvent.click(drawer.getByRole('button', { name: 'Keep it' }))
    fireEvent.click(drawer.getByRole('button', { name: 'Delete…' }))
    fireEvent.click(drawer.getByRole('button', { name: 'Delete product' }))

    await waitFor(() => expect(refresh).toHaveBeenCalledOnce())
    expect(fetch).toHaveBeenCalledWith('/api/products/3', expect.objectContaining({ method: 'DELETE' }))
  })

  it('explains why a product with open orders stays', async () => {
    stubFetch(409, { status: 409, message: 'Product 3 has open orders; fulfill or cancel them before deleting it' })
    const { refresh, drawer } = openEditor()

    fireEvent.click(drawer.getByRole('button', { name: 'Delete…' }))
    fireEvent.click(drawer.getByRole('button', { name: 'Delete product' }))

    expect(await drawer.findByRole('alert')).toHaveProperty('textContent', 'Product 3 has open orders; fulfill or cancel them before deleting it')
    expect(refresh).not.toHaveBeenCalled()
  })
})
