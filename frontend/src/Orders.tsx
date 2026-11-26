import { useState, type FormEvent } from 'react'
import { api, type Order } from './api'
import type { Data } from './App'

interface Props {
  data: Data
  refresh: () => Promise<void>
}

export default function Orders({ data, refresh }: Props) {
  const skuById = new Map(data.products.map(p => [p.id, p.sku]))
  const [error, setError] = useState('')

  async function act(action: (id: number) => Promise<Order>, id: number) {
    try {
      await action(id)
      setError('')
      await refresh()
    } catch (err) {
      setError((err as Error).message)
    }
  }

  return (
    <>
      <SimulateOrder data={data} refresh={refresh} />
      {error && <p className="banner error" role="alert">{error}</p>}
      {data.orders.length === 0 ? (
        <p className="muted">No orders yet. Simulate one above, the way a sales channel would send it.</p>
      ) : (
        <div className="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Order</th>
                <th>Channel</th>
                <th>Items</th>
                <th>Status</th>
                <th>Placed</th>
                <th><span className="sr-only">Actions</span></th>
              </tr>
            </thead>
            <tbody>
              {data.orders.map(o => (
                <tr key={o.id}>
                  <td className="mono">{o.externalOrderId}</td>
                  <td>{o.channel}</td>
                  <td>
                    {o.items.length === 0
                      ? <span className="muted">—</span>
                      : o.items.map(i => `${i.quantity} × ${skuById.get(i.productId) ?? `#${i.productId}`}`).join(', ')}
                  </td>
                  <td><span className={`status ${o.status.toLowerCase()}`}>{o.status.toLowerCase()}</span></td>
                  <td className="muted">{new Date(o.createdAt).toLocaleString()}</td>
                  <td className="actions">
                    {o.status === 'CONFIRMED' && (
                      <>
                        <button className="small" onClick={() => act(api.fulfill, o.id)}>Fulfill</button>
                        <button className="small subtle" onClick={() => act(api.cancel, o.id)}>Cancel</button>
                      </>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </>
  )
}

function SimulateOrder({ data, refresh }: Props) {
  const [channel, setChannel] = useState('shopify')
  const [productId, setProductId] = useState('')
  const [quantity, setQuantity] = useState('1')
  const [result, setResult] = useState<{ ok: boolean; text: string } | null>(null)

  async function submit(e: FormEvent) {
    e.preventDefault()
    const externalOrderId = `${channel.toUpperCase()}-${Date.now().toString(36).toUpperCase()}`
    try {
      const order = await api.placeOrder(channel, externalOrderId, [{ productId: Number(productId), quantity: Number(quantity) }])
      setResult(order.status === 'CONFIRMED'
        ? { ok: true, text: `${externalOrderId} confirmed, stock reserved.` }
        : { ok: false, text: `${externalOrderId} rejected: not enough stock.` })
      await refresh()
    } catch (err) {
      setResult({ ok: false, text: (err as Error).message })
    }
  }

  if (data.products.length === 0) return <p className="muted card">Add a product first, then simulate orders against it.</p>

  return (
    <form className="card row" onSubmit={submit}>
      <label>
        Channel
        <select value={channel} onChange={e => setChannel(e.target.value)}>
          <option value="shopify">Shopify</option>
          <option value="amazon">Amazon</option>
          <option value="ebay">eBay</option>
          <option value="pos">In store</option>
        </select>
      </label>
      <label className="grow">
        Product
        <select required value={productId} onChange={e => setProductId(e.target.value)}>
          <option value="" disabled>Choose…</option>
          {data.products.map(p => <option key={p.id} value={p.id}>{p.sku} · {p.name} ({p.available} available)</option>)}
        </select>
      </label>
      <label>Quantity<input type="number" min={1} max={10000} required value={quantity} onChange={e => setQuantity(e.target.value)} /></label>
      <button className="primary">Place order</button>
      {result && <p className={`full ${result.ok ? 'ok' : 'error'}`} role="status">{result.text}</p>}
    </form>
  )
}
