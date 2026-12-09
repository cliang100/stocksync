import { useState, type FormEvent } from 'react'
import { api, ApiError, CHANNEL_NAMES, type Listing, type Product } from './api'
import type { Data } from './App'
import Drawer from './Drawer'
import Activity from './Activity'
import { ago } from './format'

// shortcut: one fixed threshold for every product; per-product reorder points would replace it.
const LOW_STOCK = 5
const TONES = ['sky', 'lilac', 'mint', 'peach']

interface Props {
  data: Data
  refresh: () => Promise<void>
}

export default function Products({ data, refresh }: Props) {
  const connected = data.channels.filter(c => c.connected)
  const [adding, setAdding] = useState(false)
  const [editing, setEditing] = useState<Product | null>(null)
  const [query, setQuery] = useState('')
  const q = query.trim().toLowerCase()
  const shown = data.products.filter(p => p.name.toLowerCase().includes(q) || p.sku.toLowerCase().includes(q))

  return (
    <>
      <header className="page-head">
        <div>
          <h1>Products</h1>
          <p className="muted">One stock count, pushed to every connected channel.</p>
        </div>
        <div className="head-actions">
          <input type="search" aria-label="Search products" placeholder="Search by name or SKU" value={query} onChange={e => setQuery(e.target.value)} />
          <button className="primary" onClick={() => setAdding(true)}>Add product</button>
        </div>
      </header>
      <Totals data={data} />
      <Drawer open={adding} title="Add product" onClose={() => setAdding(false)}>
        <AddProduct refresh={refresh} onAdded={() => setAdding(false)} />
      </Drawer>
      <Drawer open={editing !== null} title="Edit product" onClose={() => setEditing(null)}>
        {editing && <EditProduct key={editing.id} product={editing} refresh={refresh} onDone={() => setEditing(null)} />}
      </Drawer>
      <div className="split">
        <div className="split-main">
          {data.products.length === 0 ? (
            <p className="empty muted">No products yet. Add one to start tracking its stock.</p>
          ) : shown.length === 0 ? (
            <p className="empty muted">No products match “{query.trim()}”.</p>
          ) : (
            <div className="table-wrap">
              <table>
                <thead>
                  <tr>
                    <th>Product</th>
                    <th>Available</th>
                    {connected.length === 0
                      ? <th>Channels</th>
                      : connected.map(c => (
                        <th key={c.channel} className="num">
                          <span className={`ch ch-${c.channel.toLowerCase()}`}>{CHANNEL_NAMES[c.channel]}</span>
                        </th>
                      ))}
                  </tr>
                </thead>
                <tbody>
                  {shown.map(p => (
                    <tr key={p.id}>
                      <td>
                        <div className="product">
                          <span className={`thumb ${tone(p.sku)}`} aria-hidden="true">{initials(p.name)}</span>
                          <div>
                            <button className="link strong" title="Edit or delete" onClick={() => setEditing(p)}>{p.name}</button>
                            <div className="mono muted">{p.sku}</div>
                          </div>
                        </div>
                      </td>
                      <td><Stock product={p} refresh={refresh} /></td>
                      {connected.length === 0
                        ? <td className="muted">No channels connected</td>
                        : connected.map(c => (
                          <td key={c.channel} className="num"><ListingCell listing={p.listings.find(l => l.channel === c.channel)} /></td>
                        ))}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>
        <Activity data={data} />
      </div>
    </>
  )
}

function Totals({ data }: { data: Data }) {
  const units = data.products.reduce((n, p) => n + p.available, 0)
  const held = data.products.reduce((n, p) => n + p.reserved, 0)
  const open = data.orders.filter(o => o.status === 'CONFIRMED').length
  const low = data.products.filter(p => p.available < LOW_STOCK)
  const connected = data.channels.filter(c => c.connected)
  const inSync = connected.filter(c => c.pending === 0 && c.failed === 0).length
  const lastPush = data.products.flatMap(p => p.listings).map(l => l.syncedAt).filter(t => t !== null).sort().at(-1)

  return (
    <dl className="kpis">
      <div className="kpi mint">
        <dt>Units available</dt><dd>{units}</dd>
        <dd className="note">across {data.products.length} products</dd>
      </div>
      <div className="kpi peach">
        <dt>Held for open orders</dt><dd>{held}</dd>
        <dd className="note">{open} {open === 1 ? 'order' : 'orders'} waiting</dd>
      </div>
      <div className="kpi lilac">
        <dt>Running low</dt><dd>{low.length}</dd>
        <dd className="note">{low.length ? low.map(p => p.name).join(', ') : `Everything has ${LOW_STOCK}+ left`}</dd>
      </div>
      <div className="kpi sky">
        <dt>Channels in sync</dt><dd>{inSync}/{connected.length}</dd>
        <dd className="note">{connected.length === 0 ? 'None connected yet' : lastPush ? `Last push ${ago(lastPush)}` : 'Waiting for the first push'}</dd>
      </div>
    </dl>
  )
}

function initials(name: string) {
  return name.split(/\s+/).slice(0, 2).map(w => w[0]?.toUpperCase()).join('')
}

// Same SKU, same color, so a product keeps its tile color between visits.
function tone(sku: string) {
  return TONES[[...sku].reduce((n, c) => n + c.charCodeAt(0), 0) % TONES.length]
}

// The bar is on-hand stock: the orange part is held by open orders, the green part can still be sold.
function Stock({ product: p, refresh }: { product: Product; refresh: () => Promise<void> }) {
  return (
    <div className="stock">
      <div className="stock-top">
        <div className={p.onHand ? 'bar' : 'bar empty'} aria-hidden="true">
          <span style={{ width: `${p.onHand ? (p.reserved / p.onHand) * 100 : 0}%` }} />
        </div>
        <span className={p.available ? 'available' : 'available out'}>{p.available}</span>
      </div>
      <div className="stock-sub muted">
        <span className="swatch">{p.reserved} reserved</span> of <StockCell product={p} refresh={refresh} /> on hand
        {p.available === 0
          ? <span className="pill bad">Out of stock</span>
          : p.available < LOW_STOCK && <span className="pill warn">Running low</span>}
      </div>
    </div>
  )
}

function ListingCell({ listing }: { listing?: Listing }) {
  if (!listing) return <span className="muted">—</span>
  const label = { SYNCED: `${listing.syncedQuantity}`, PENDING: 'syncing', FAILED: 'failed' }[listing.status]
  const title = listing.status === 'FAILED'
    ? `Gave up: ${listing.lastError}`
    : listing.lastError
      ? `Retrying after: ${listing.lastError}`
      : listing.status === 'SYNCED' ? `Shows ${listing.syncedQuantity}` : 'Waiting for the sync worker'
  return <span className={`sync ${listing.status.toLowerCase()}`} title={title}>{label}</span>
}

function StockCell({ product, refresh }: { product: Product; refresh: () => Promise<void> }) {
  const [editing, setEditing] = useState(false)
  const [value, setValue] = useState(String(product.onHand))
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  async function save(e: FormEvent) {
    e.preventDefault()
    setBusy(true)
    try {
      await api.setStock(product.id, Number(value))
      setEditing(false)
      setError('')
      await refresh()
    } catch (err) {
      setError((err as Error).message)
    } finally {
      setBusy(false)
    }
  }

  if (!editing) {
    return (
      <button className="link" title="Set on-hand stock" onClick={() => { setValue(String(product.onHand)); setEditing(true) }}>
        {product.onHand}
      </button>
    )
  }
  return (
    <form className="inline" onSubmit={save}>
      <input
        type="number"
        min={product.reserved}
        required
        aria-label={`On-hand stock for ${product.sku}`}
        value={value}
        autoFocus
        onChange={e => setValue(e.target.value)}
        onKeyDown={e => e.key === 'Escape' && setEditing(false)}
      />
      <button className="small" disabled={busy}>Save</button>
      {error && <span className="error">{error}</span>}
    </form>
  )
}

function EditProduct({ product, refresh, onDone }: { product: Product; refresh: () => Promise<void>; onDone: () => void }) {
  const [sku, setSku] = useState(product.sku)
  const [name, setName] = useState(product.name)
  const [confirming, setConfirming] = useState(false)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  async function run(action: () => Promise<unknown>) {
    setBusy(true)
    try {
      await action()
      onDone()
      await refresh()
    } catch (err) {
      const fields = err instanceof ApiError && err.fieldErrors
      setError(fields ? Object.values(fields).join('. ') : (err as Error).message)
      setConfirming(false)
    } finally {
      setBusy(false)
    }
  }

  function save(e: FormEvent) {
    e.preventDefault()
    run(() => api.updateProduct(product.id, sku.trim(), name.trim()))
  }

  return (
    <form className="stack" onSubmit={save}>
      <label>SKU<input required maxLength={64} value={sku} onChange={e => setSku(e.target.value)} /></label>
      <label>Name<input required maxLength={200} value={name} onChange={e => setName(e.target.value)} /></label>
      {error && <p className="error" role="alert">{error}</p>}
      <button className="primary" disabled={busy}>Save</button>
      {confirming ? (
        <div className="confirm" role="group" aria-label="Confirm delete">
          <p>Delete {product.sku}? Its stock count and channel listings go with it. Past orders keep their quantities.</p>
          <div className="confirm-actions">
            <button type="button" className="danger" disabled={busy} onClick={() => run(() => api.deleteProduct(product.id))}>Delete product</button>
            <button type="button" disabled={busy} onClick={() => setConfirming(false)}>Keep it</button>
          </div>
        </div>
      ) : (
        <button type="button" className="subtle" disabled={busy} onClick={() => { setError(''); setConfirming(true) }}>Delete…</button>
      )}
    </form>
  )
}

function AddProduct({ refresh, onAdded }: { refresh: () => Promise<void>; onAdded: () => void }) {
  const [sku, setSku] = useState('')
  const [name, setName] = useState('')
  const [onHand, setOnHand] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  async function submit(e: FormEvent) {
    e.preventDefault()
    setBusy(true)
    try {
      await api.createProduct(sku.trim(), name.trim(), Number(onHand))
      setSku('')
      setName('')
      setOnHand('')
      setError('')
      onAdded()
      await refresh()
    } catch (err) {
      const fields = err instanceof ApiError && err.fieldErrors
      setError(fields ? Object.values(fields).join('. ') : (err as Error).message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <form className="stack" onSubmit={submit}>
      <label>SKU<input required maxLength={64} value={sku} onChange={e => setSku(e.target.value)} /></label>
      <label>Name<input required maxLength={200} value={name} onChange={e => setName(e.target.value)} /></label>
      <label>On hand<input type="number" min={0} required value={onHand} onChange={e => setOnHand(e.target.value)} /></label>
      {error && <p className="error" role="alert">{error}</p>}
      <button className="primary" disabled={busy}>Add product</button>
    </form>
  )
}
