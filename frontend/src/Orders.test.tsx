import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { expect, it, vi } from 'vitest'
import Orders from './Orders'
import { data, order, product } from './fixtures'

it('disables Place order while the order is being sent, so a double click places one order', async () => {
  let answer: (res: Response) => void = () => {}
  const fetch = vi.fn(() => new Promise<Response>(resolve => { answer = resolve }))
  vi.stubGlobal('fetch', fetch)
  const refresh = vi.fn(async () => {})
  render(<Orders data={data({ products: [product({ id: 4, sku: 'MUG-BLK' })] })} refresh={refresh} />)

  fireEvent.click(screen.getByRole('button', { name: 'Simulate order' }))
  fireEvent.change(screen.getByLabelText('Product'), { target: { value: '4' } })
  const place = screen.getByRole('button', { name: 'Place order' }) as HTMLButtonElement
  fireEvent.click(place)
  fireEvent.click(place)

  expect(place.disabled).toBe(true)
  expect(fetch).toHaveBeenCalledOnce()

  answer(new Response(JSON.stringify(order({ id: 9 })), { status: 201 }))
  await waitFor(() => expect(place.disabled).toBe(false))
  expect(refresh).toHaveBeenCalledOnce()
  expect(screen.getByText(/confirmed, stock reserved/)).toBeTruthy()
})
