const relative = new Intl.RelativeTimeFormat(undefined, { numeric: 'auto' })

// "now", "12 seconds ago", "3 minutes ago"... Each unit is checked after rounding, so 59.9 minutes reads "1 hour ago", not "60 minutes ago".
export function ago(iso: string, now = Date.now()) {
  const seconds = Math.round((new Date(iso).getTime() - now) / 1000)
  if (seconds > -60) return relative.format(seconds, 'second')
  const minutes = Math.round(seconds / 60)
  if (minutes > -60) return relative.format(minutes, 'minute')
  const hours = Math.round(seconds / 3600)
  if (hours > -24) return relative.format(hours, 'hour')
  return relative.format(Math.round(seconds / 86400), 'day')
}

// "2 × MUG-BLK, 1 × TEE-M". Items of a deleted product have no productId left.
export function itemsText(items: { productId: number | null; quantity: number }[], skuById: Map<number, string>) {
  return items
    .map(i => `${i.quantity} × ${i.productId === null ? 'deleted product' : skuById.get(i.productId) ?? `#${i.productId}`}`)
    .join(', ')
}
