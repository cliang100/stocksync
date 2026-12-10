import { useCallback, useEffect, useRef, useState } from 'react'
import { api, CHANNEL_NAMES, setUnauthorizedHandler, token, type Account, type ChannelSummary, type Order, type OrderStatus, type Product } from './api'
import Login from './Login'
import Products from './Products'
import Orders from './Orders'
import Channels from './Channels'
import { currentTheme, setTheme } from './theme'

type Tab = 'products' | 'orders' | 'channels'
const POLL_MS = 3000
const TOAST_MS = 4000
const ICONS: Record<Tab, string> = {
  products: 'M3 7l9-4 9 4-9 4-9-4zM3 7v10l9 4 9-4V7M12 11v10',
  orders: 'M6 3h12v18l-3-2-3 2-3-2-3 2V3zM9 8h6M9 12h6',
  channels: 'M9 3v5M15 3v5M7 8h10v3a5 5 0 0 1-10 0V8zM12 16v5',
}

export interface Notice {
  ok: boolean
  text: string
}

export interface Data {
  account: Account
  products: Product[]
  // The newest page, for the activity feed and the first page of the order list
  orders: Order[]
  orderCounts: Record<OrderStatus, number>
  channels: ChannelSummary[]
}

function App() {
  const [signedIn, setSignedIn] = useState(() => token.get() !== null)
  const [tab, setTab] = useState<Tab>('products')
  const [data, setData] = useState<Data | null>(null)
  const [loadError, setLoadError] = useState('')
  const [notice, setNotice] = useState<Notice | null>(null)
  const [toast, setToast] = useState<string | null>(null)
  const lastPushes = useRef<Map<string, string> | null>(null)

  const signOut = useCallback(() => {
    token.clear()
    lastPushes.current = null
    setSignedIn(false)
    setData(null)
  }, [])

  // Tokens last an hour; say why the app went back to the sign-in page.
  useEffect(() => setUnauthorizedHandler(() => {
    signOut()
    setNotice({ ok: false, text: 'Your session expired. Sign in again.' })
  }), [signOut])

  const refresh = useCallback(async () => {
    try {
      const [account, products, orders, orderCounts, channels] = await Promise.all(
        [api.account(), api.products(), api.orders(), api.orderCounts(), api.channels()])
      setData({ account, products, orders, orderCounts, channels })
      const pushes = new Map(products.flatMap(p => p.listings.filter(l => l.syncedAt).map(l => [`${p.id}:${l.channel}`, l.syncedAt!])))
      if (lastPushes.current) {
        const text = describePushes(products, lastPushes.current)
        if (text) setToast(text)
      }
      lastPushes.current = pushes
      setLoadError('')
    } catch (e) {
      setLoadError((e as Error).message)
    }
  }, [])

  // The link in the verification email opens the app with ?verify=<token>.
  useEffect(() => {
    const verifyToken = new URLSearchParams(window.location.search).get('verify')
    if (!verifyToken) return
    window.history.replaceState(null, '', window.location.pathname)
    api.verifyEmail(verifyToken)
      .then(() => {
        setNotice({ ok: true, text: 'Your email is verified.' })
        if (token.get()) refresh()
      })
      .catch(e => setNotice({ ok: false, text: (e as Error).message }))
  }, [refresh])

  // Poll so sync status and stock levels update while the worker runs.
  useEffect(() => {
    if (!signedIn) return
    let timer: number | undefined
    const tick = async () => {
      if (document.visibilityState === 'visible') await refresh()
      timer = window.setTimeout(tick, POLL_MS)
    }
    tick()
    return () => window.clearTimeout(timer)
  }, [signedIn, refresh])

  useEffect(() => {
    if (!toast) return
    const timer = window.setTimeout(() => setToast(null), TOAST_MS)
    return () => window.clearTimeout(timer)
  }, [toast])

  if (!signedIn) return <Login notice={notice} onSignedIn={() => { setNotice(null); setSignedIn(true) }} />

  const open = data?.orderCounts.CONFIRMED ?? 0
  const connected = data?.channels.filter(c => c.connected) ?? []
  const failing = connected.reduce((n, c) => n + c.failed, 0)
  const tabs: { id: Tab; label: string; count: string | null; tone?: 'warn' | 'bad' }[] = [
    { id: 'products', label: 'Products', count: data && `${data.products.length}` },
    { id: 'orders', label: 'Orders', count: data && `${open} open`, tone: open > 0 ? 'warn' : undefined },
    { id: 'channels', label: 'Channels', count: data && (failing ? `${failing} failed` : `${connected.length} of ${data.channels.length}`), tone: failing > 0 ? 'bad' : undefined },
  ]

  return (
    <div className="shell">
      <aside className="sidebar">
        <span className="brand">
          <span className="logo"><Icon d="M3 7l9-4 9 4-9 4-9-4zM3 7v10l9 4 9-4V7" /></span>
          StockSync
        </span>
        <nav className="tabs" aria-label="Sections">
          {tabs.map(t => (
            <button
              key={t.id}
              className={tab === t.id ? 'tab active' : 'tab'}
              aria-current={tab === t.id ? 'page' : undefined}
              onClick={() => setTab(t.id)}
            >
              <Icon d={ICONS[t.id]} />
              <span className="label">{t.label}</span>
              {t.count && <span className={t.tone ? `count ${t.tone}` : 'count'}>{t.count}</span>}
            </button>
          ))}
        </nav>
        <div className="account">
          <ThemeToggle />
          {data && <span className="email" title={data.account.email}>{data.account.email}</span>}
          <button className="link" onClick={signOut}>Sign out</button>
        </div>
      </aside>

      <main className="content">
        {loadError && <p className="banner error" role="alert">{loadError}</p>}
        {notice && <p className={notice.ok ? 'banner ok' : 'banner error'} role="status">{notice.text}</p>}
        {data && !data.account.verified && <VerifyBanner email={data.account.email} />}
        {!data ? (
          <p className="muted">Loading…</p>
        ) : tab === 'products' ? (
          <Products data={data} refresh={refresh} />
        ) : tab === 'orders' ? (
          <Orders data={data} refresh={refresh} />
        ) : (
          <Channels data={data} refresh={refresh} />
        )}
      </main>

      {toast && (
        <div className="toast" role="status">
          <span className="event-icon synced" aria-hidden="true"><Icon d="M5 12l4 4 10-10" /></span>
          <div><div className="strong">Stock updated</div><div className="muted small">{toast}</div></div>
        </div>
      )}
    </div>
  )
}

const and = new Intl.ListFormat('en', { type: 'conjunction' })

// Compares each listing's last push with the previous poll, so the toast only reports pushes that just happened.
function describePushes(products: Product[], before: Map<string, string>) {
  const changed = products
    .map(p => ({ p, listings: p.listings.filter(l => l.syncedAt && l.syncedAt !== before.get(`${p.id}:${l.channel}`)) }))
    .filter(c => c.listings.length > 0)
  if (changed.length === 0) return null
  if (changed.length > 1) return `Pushed new stock for ${changed.length} products`
  const { p, listings } = changed[0]
  return `${p.name} is now ${listings[0].syncedQuantity} on ${and.format(listings.map(l => CHANNEL_NAMES[l.channel]))}`
}

function Icon({ d }: { d: string }) {
  return (
    <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d={d} />
    </svg>
  )
}

function ThemeToggle() {
  const [theme, set] = useState(currentTheme)
  function flip() {
    const next = theme === 'dark' ? 'light' : 'dark'
    setTheme(next)
    set(next)
  }
  return (
    <button className="theme-toggle" aria-pressed={theme === 'dark'} onClick={flip}>
      <Icon d="M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8z" />
      Dark mode
      <span className="switch" aria-hidden="true" />
    </button>
  )
}

function VerifyBanner({ email }: { email: string }) {
  const [state, setState] = useState<'idle' | 'sending' | 'sent'>('idle')
  const [error, setError] = useState('')

  async function resend() {
    setState('sending')
    setError('')
    try {
      await api.resendVerification()
      setState('sent')
    } catch (e) {
      setError((e as Error).message)
      setState('idle')
    }
  }

  return (
    <div className="banner notice" role="status">
      <span>Check <strong>{email}</strong> for a link to verify your address. Connecting channels unlocks once you do.</span>
      {state === 'sent'
        ? <span className="ok">Sent a new link.</span>
        : <button className="link" onClick={resend} disabled={state === 'sending'}>Resend email</button>}
      {error && <span className="error">{error}</span>}
    </div>
  )
}

export default App
