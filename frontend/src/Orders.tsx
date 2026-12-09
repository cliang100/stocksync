import { useEffect, useState, type FormEvent } from 'react'
import { api, CHANNEL_NAMES, ORDER_PAGE_SIZE, type Order } from './api'
import type { Data } from './App'
import Drawer from './Drawer'
import { itemsText } from './format'

const placed = new Intl.DateTimeFormat(undefined, { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' })

interface Props {
  data: Data
  refresh: () => Promise<void>
}

export default function Orders({ data, refresh }: Props) {
  const skuById = new Map(data.products.map(p => [p.id, p.sku]))
  const [error, setError] = useState('')
  const [pending, setPending] = useState<number | null>(null)
  const [simulating, setSimulating] = useState(false)
  const [page, setPage] = useState(0)
  const [older, setOlder] = useState<Order[] | null>(null)
  const open = data.orderCounts.CONFIRMED
  const total = Object.values(data.orderCounts).reduce((n, c) => n + c, 0)
  const pages = Math.max(1, Math.ceil(total / ORDER_PAGE_SIZE))

  // The first page comes with every poll; older pages are fetched here, again after each poll so their statuses stay current.
  useEffect(() => {
    if (page === 0) return
    let current = true
    api.orders(page)
      .then(orders => current && setOlder(orders))
      .catch(err => current && setError((err as Error).message))
    return () => { current = false }
  }, [page, data])

  const orders = page === 0 ? data.orders : older

  function goTo(next: number) {
    setOlder(null)
    setPage(next)
  }

  async function act(action: (id: number) => Promise<Order>, id: number) {
    setPending(id)
    try {
      await action(id)
      setError('')
      await refresh()
    } catch (err) {
      setError((err as Error).message)
    } finally {
      setPending(null)
    }
  }

  return (
    <>
      <header className="page-head">
        <div>
          <h1>Orders</h1>
          <p className="muted">{open} waiting to be fulfilled. Confirmed orders hold their units until they ship or get cancelled.</p>
        </div>
        <button className="primary" onClick={() => setSimulating(true)}>Simulate order</button>
      </header>
      <Drawer open={simulating} title="Simulate an order" onClose={() => setSimulating(false)}>
        <SimulateOrder data={data} refresh={refresh} />
      </Drawer>
      {error && <p className="banner error" role="alert">{error}</p>}
      {total === 0 ? (
        <p className="empty muted">No orders yet. Simulate one the way a sales channel would send it.</p>
      ) : orders === null ? (
        <p className="muted">Loading…</p>
      ) : (
        <>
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
                {orders.map(o => (
                  <tr key={o.id}>
                    <td className="mono">{o.externalOrderId}</td>
                    <td><span className={`ch ch-${o.channel.toLowerCase()}`}>{CHANNEL_NAMES[o.channel.toUpperCase()] ?? o.channel}</span></td>
                    <td>
                      {o.items.length === 0
                        ? <span className="muted">—</span>
                        : itemsText(o.items, skuById)}
                    </td>
                    <td><span className={`status ${o.status.toLowerCase()}`}>{o.status[0] + o.status.slice(1).toLowerCase()}</span></td>
                    <td className="muted">{placed.format(new Date(o.createdAt))}</td>
                    <td className="actions">
                      {o.status === 'CONFIRMED' && (
                        <>
                          <button className="small" disabled={pending === o.id} onClick={() => act(api.fulfill, o.id)}>Fulfill</button>
                          <button className="small subtle" disabled={pending === o.id} onClick={() => act(api.cancel, o.id)}>Cancel</button>
                        </>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          {pages > 1 && (
            <nav className="pager" aria-label="Order pages">
              <button className="small" disabled={page === 0} onClick={() => goTo(page - 1)}>Newer</button>
              <span className="muted small">Page {page + 1} of {pages}</span>
              <button className="small" disabled={page >= pages - 1} onClick={() => goTo(page + 1)}>Older</button>
            </nav>
          )}
        </>
      )}
    </>
  )
}

function SimulateOrder({ data, refresh }: Props) {
  const [channel, setChannel] = useState('shopify')
  const [productId, setProductId] = useState('')
  const [quantity, setQuantity] = useState('1')
  const [result, setResult] = useState<{ ok: boolean; text: string } | null>(null)
  const [busy, setBusy] = useState(false)

  // Each submit makes a new order ID, so a double click would otherwise place two orders.
  async function submit(e: FormEvent) {
    e.preventDefault()
    setBusy(true)
    const externalOrderId = `${channel.toUpperCase()}-${Date.now().toString(36).toUpperCase()}`
    try {
      const order = await api.placeOrder(channel, externalOrderId, [{ productId: Number(productId), quantity: Number(quantity) }])
      setResult(order.status === 'CONFIRMED'
        ? { ok: true, text: `${externalOrderId} confirmed, stock reserved.` }
        : { ok: false, text: `${externalOrderId} rejected: not enough stock.` })
      await refresh()
    } catch (err) {
      setResult({ ok: false, text: (err as Error).message })
    } finally {
      setBusy(false)
    }
  }

  if (data.products.length === 0) return <p className="muted">Add a product first, then simulate orders against it.</p>

  return (
    <form className="stack" onSubmit={submit}>
      <p className="muted small">Sends an order the way a sales channel's webhook would. It reserves stock if there's enough, or gets rejected.</p>
      <label>
        Channel
        <select value={channel} onChange={e => setChannel(e.target.value)}>
          <option value="shopify">Shopify</option>
          <option value="amazon">Amazon</option>
          <option value="ebay">eBay</option>
          <option value="pos">In store</option>
        </select>
      </label>
      <label>
        Product
        <select required value={productId} onChange={e => setProductId(e.target.value)}>
          <option value="" disabled>Choose…</option>
          {data.products.map(p => <option key={p.id} value={p.id}>{p.sku} · {p.name} ({p.available} available)</option>)}
        </select>
      </label>
      <label>Quantity<input type="number" min={1} max={10000} required value={quantity} onChange={e => setQuantity(e.target.value)} /></label>
      {result && <p className={result.ok ? 'ok' : 'error'} role="status">{result.text}</p>}
      <button className="primary" disabled={busy}>Place order</button>
    </form>
  )
}
