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

it('pages through older orders with the API page parameter', async () => {
  const fetch = vi.fn(async (url: string) => new Response(JSON.stringify(
    url.includes('page=1') ? [order({ id: 30, externalOrderId: 'OLD-30' })] : []), { status: 200 }))
  vi.stubGlobal('fetch', fetch)
  render(<Orders data={data({
    orders: [order({ id: 50, externalOrderId: 'NEW-50' })],
    orderCounts: { CONFIRMED: 3, REJECTED: 0, FULFILLED: 20, CANCELLED: 2 },
  })} refresh={async () => {}} />)

  expect(screen.getByText('Page 1 of 2')).toBeTruthy()
  expect(screen.getByText('3 waiting to be fulfilled.', { exact: false })).toBeTruthy()
  fireEvent.click(screen.getByRole('button', { name: 'Older' }))

  expect(await screen.findByText('OLD-30')).toBeTruthy()
  expect(fetch).toHaveBeenCalledWith('/api/orders?page=1&size=20', expect.anything())
  expect(screen.getByText('Page 2 of 2')).toBeTruthy()
  expect((screen.getByRole('button', { name: 'Older' }) as HTMLButtonElement).disabled).toBe(true)

  fireEvent.click(screen.getByRole('button', { name: 'Newer' }))
  expect(screen.getByText('NEW-50')).toBeTruthy()
})
