import { useState, type FormEvent } from 'react'
import { api, ApiError, type Listing, type Product } from './api'
import type { Data } from './App'

interface Props {
  data: Data
  refresh: () => Promise<void>
}

export default function Products({ data, refresh }: Props) {
  const anyChannel = data.channels.some(c => c.connected)

  return (
    <>
      <AddProduct refresh={refresh} />
      {data.products.length === 0 ? (
        <p className="muted">No products yet. Add one above.</p>
      ) : (
        <div className="table-wrap">
          <table>
            <thead>
              <tr>
                <th>SKU</th>
                <th>Name</th>
                <th className="num">On hand</th>
                <th className="num">Reserved</th>
                <th className="num">Available</th>
                <th>Channels</th>
              </tr>
            </thead>
            <tbody>
              {data.products.map(p => (
                <tr key={p.id}>
                  <td className="mono">{p.sku}</td>
                  <td>{p.name}</td>
                  <td className="num"><StockCell product={p} refresh={refresh} /></td>
                  <td className="num">{p.reserved}</td>
                  <td className="num strong">{p.available}</td>
                  <td>
                    {p.listings.length === 0
                      ? <span className="muted">{anyChannel ? '—' : 'No channels connected'}</span>
                      : <div className="badges">{p.listings.map(l => <ListingBadge key={l.channel} listing={l} />)}</div>}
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

function ListingBadge({ listing }: { listing: Listing }) {
  const label = { SYNCED: `${listing.syncedQuantity}`, PENDING: 'syncing', FAILED: 'failed' }[listing.status]
  const title = listing.status === 'FAILED'
    ? `Gave up: ${listing.lastError}`
    : listing.lastError
      ? `Retrying after: ${listing.lastError}`
      : listing.status === 'SYNCED' ? `Shows ${listing.syncedQuantity}` : 'Waiting for the sync worker'
  return (
    <span className={`badge ${listing.status.toLowerCase()}`} title={title}>
      {listing.channel.toLowerCase()} · {label}
    </span>
  )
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

function AddProduct({ refresh }: { refresh: () => Promise<void> }) {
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
      await refresh()
    } catch (err) {
      const fields = err instanceof ApiError && err.fieldErrors
      setError(fields ? Object.values(fields).join('. ') : (err as Error).message)
    }
  }

  return (
    <form className="card row" onSubmit={submit}>
      <label>SKU<input required maxLength={64} value={sku} onChange={e => setSku(e.target.value)} /></label>
      <label className="grow">Name<input required maxLength={200} value={name} onChange={e => setName(e.target.value)} /></label>
      <label>On hand<input type="number" min={0} required value={onHand} onChange={e => setOnHand(e.target.value)} /></label>
      <button className="primary">Add product</button>
      {error && <p className="error full" role="alert">{error}</p>}
    </form>
  )
}
