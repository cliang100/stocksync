import { useState, type FormEvent } from 'react'
import { api, ApiError, CHANNEL_NAMES, type Listing, type Product } from './api'
import type { Data } from './App'
import Drawer from './Drawer'

interface Props {
  data: Data
  refresh: () => Promise<void>
}

export default function Products({ data, refresh }: Props) {
  const connected = data.channels.filter(c => c.connected)
  const [adding, setAdding] = useState(false)
  const units = data.products.reduce((n, p) => n + p.available, 0)
  const soldOut = data.products.filter(p => p.available === 0).length

  return (
    <>
      <header className="page-head">
        <div>
          <h1>Products</h1>
          <p className="muted">
            {data.products.length} products, {units} units available{soldOut > 0 && `, ${soldOut} out of stock`}
          </p>
        </div>
        <button className="primary" onClick={() => setAdding(true)}>Add product</button>
      </header>
      <Drawer open={adding} title="Add product" onClose={() => setAdding(false)}>
        <AddProduct refresh={refresh} onAdded={() => setAdding(false)} />
      </Drawer>
      {data.products.length === 0 ? (
        <p className="empty muted">No products yet. Add one to start tracking its stock.</p>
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
              {data.products.map(p => (
                <tr key={p.id}>
                  <td>
                    <div className="strong">{p.name}</div>
                    <div className="mono muted">{p.sku}</div>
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
    </>
  )
}

// The bar is on-hand stock: the amber part is held by open orders, the green part can still be sold.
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

  async function save(e: FormEvent) {
    e.preventDefault()
    try {
      await api.setStock(product.id, Number(value))
      setEditing(false)
      setError('')
      await refresh()
    } catch (err) {
      setError((err as Error).message)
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
      <button className="small">Save</button>
      {error && <span className="error">{error}</span>}
    </form>
  )
}

function AddProduct({ refresh, onAdded }: { refresh: () => Promise<void>; onAdded: () => void }) {
  const [sku, setSku] = useState('')
  const [name, setName] = useState('')
  const [onHand, setOnHand] = useState('')
  const [error, setError] = useState('')

  async function submit(e: FormEvent) {
    e.preventDefault()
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
    }
  }

  return (
    <form className="stack" onSubmit={submit}>
      <label>SKU<input required maxLength={64} value={sku} onChange={e => setSku(e.target.value)} /></label>
      <label>Name<input required maxLength={200} value={name} onChange={e => setName(e.target.value)} /></label>
      <label>On hand<input type="number" min={0} required value={onHand} onChange={e => setOnHand(e.target.value)} /></label>
      {error && <p className="error" role="alert">{error}</p>}
      <button className="primary">Add product</button>
    </form>
  )
}
