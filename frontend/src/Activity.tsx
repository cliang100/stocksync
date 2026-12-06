import { CHANNEL_NAMES } from './api'
import type { Data } from './App'
import { ago } from './format'

type Kind = 'synced' | 'reserved' | 'rejected' | 'shipped' | 'cancelled'

const ICONS: Record<Kind, string> = {
  synced: 'M5 12l4 4 10-10',
  reserved: 'M7 11V8a5 5 0 0 1 10 0v3M5 11h14v9H5z',
  rejected: 'M6 6l12 12M18 6L6 18',
  shipped: 'M3 7h11v9H3zM14 10h4l3 3v3h-7M7 19a2 2 0 1 0 0-.1M17 19a2 2 0 1 0 0-.1',
  cancelled: 'M9 14L4 9l5-5M4 9h11a5 5 0 0 1 0 10h-3',
}

interface Event {
  at: string
  kind: Kind
  text: string
}

// There's no event log table: this rebuilds recent activity from each listing's last push and each order's timestamps.
export default function Activity({ data }: { data: Data }) {
  const skuById = new Map(data.products.map(p => [p.id, p.sku]))
  const events: Event[] = []

  for (const p of data.products) {
    for (const l of p.listings) {
      if (l.syncedAt) events.push({ at: l.syncedAt, kind: 'synced', text: `${p.name} is now ${l.syncedQuantity} on ${CHANNEL_NAMES[l.channel]}` })
    }
  }
  for (const o of data.orders) {
    const items = o.items.map(i => `${i.quantity} × ${skuById.get(i.productId) ?? `#${i.productId}`}`).join(', ')
    events.push(o.status === 'REJECTED'
      ? { at: o.createdAt, kind: 'rejected', text: `${o.externalOrderId} rejected: not enough stock` }
      : { at: o.createdAt, kind: 'reserved', text: `${o.externalOrderId} reserved ${items}` })
    if (o.updatedAt && o.status === 'FULFILLED') events.push({ at: o.updatedAt, kind: 'shipped', text: `${o.externalOrderId} shipped, stock taken off the shelf` })
    if (o.updatedAt && o.status === 'CANCELLED') events.push({ at: o.updatedAt, kind: 'cancelled', text: `${o.externalOrderId} cancelled, units released` })
  }
  const recent = events.sort((a, b) => b.at.localeCompare(a.at)).slice(0, 6)

  return (
    <aside className="activity card" aria-label="Recent activity">
      <h2>What just happened</h2>
      {recent.length === 0 ? (
        <p className="muted small">Nothing yet. Add a product or connect a channel and pushes show up here.</p>
      ) : (
        <ul>
          {recent.map(e => (
            <li key={`${e.kind}-${e.at}-${e.text}`}>
              <span className={`event-icon ${e.kind}`} aria-hidden="true">
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.4" strokeLinecap="round" strokeLinejoin="round"><path d={ICONS[e.kind]} /></svg>
              </span>
              <div>
                {e.text}
                <div className="muted small">{ago(e.at)}</div>
              </div>
            </li>
          ))}
        </ul>
      )}
    </aside>
  )
}
