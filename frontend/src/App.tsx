import { useCallback, useEffect, useState } from 'react'
import { api, setUnauthorizedHandler, token, type Account, type ChannelSummary, type Order, type Product } from './api'
import Login from './Login'
import Products from './Products'
import Orders from './Orders'
import Channels from './Channels'

type Tab = 'products' | 'orders' | 'channels'
const POLL_MS = 3000

export interface Notice {
  ok: boolean
  text: string
}

export interface Data {
  account: Account
  products: Product[]
  orders: Order[]
  channels: ChannelSummary[]
}

function App() {
  const [signedIn, setSignedIn] = useState(() => token.get() !== null)
  const [tab, setTab] = useState<Tab>('products')
  const [data, setData] = useState<Data | null>(null)
  const [loadError, setLoadError] = useState('')
  const [notice, setNotice] = useState<Notice | null>(null)

  const signOut = useCallback(() => {
    token.clear()
    setSignedIn(false)
    setData(null)
  }, [])

  useEffect(() => setUnauthorizedHandler(signOut), [signOut])

  const refresh = useCallback(async () => {
    try {
      const [account, products, orders, channels] = await Promise.all([api.account(), api.products(), api.orders(), api.channels()])
      setData({ account, products, orders, channels })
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

  if (!signedIn) return <Login notice={notice} onSignedIn={() => { setNotice(null); setSignedIn(true) }} />

  const open = data?.orders.filter(o => o.status === 'CONFIRMED').length ?? 0
  const connected = data?.channels.filter(c => c.connected) ?? []
  const failing = connected.reduce((n, c) => n + c.failed, 0)
  const tabs: { id: Tab; label: string; count: string | null; alert?: boolean }[] = [
    { id: 'products', label: 'Products', count: data && `${data.products.length}` },
    { id: 'orders', label: 'Orders', count: data && `${open} open` },
    { id: 'channels', label: 'Channels', count: data && (failing ? `${failing} failed` : `${connected.length} connected`), alert: failing > 0 },
  ]

  return (
    <div className="shell">
      <aside className="sidebar">
        <span className="brand">StockSync</span>
        <nav className="tabs" aria-label="Sections">
          {tabs.map(t => (
            <button
              key={t.id}
              className={tab === t.id ? 'tab active' : 'tab'}
              aria-current={tab === t.id ? 'page' : undefined}
              onClick={() => setTab(t.id)}
            >
              {t.label}
              {t.count && <span className={t.alert ? 'count alert' : 'count'}>{t.count}</span>}
            </button>
          ))}
        </nav>
        <div className="account">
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
    </div>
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
