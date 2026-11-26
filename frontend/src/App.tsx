import { useCallback, useEffect, useState } from 'react'
import { api, setUnauthorizedHandler, token, type ChannelSummary, type Order, type Product } from './api'
import Login from './Login'
import Products from './Products'
import Orders from './Orders'
import Channels from './Channels'

type Tab = 'products' | 'orders' | 'channels'
const POLL_MS = 3000

export interface Data {
  products: Product[]
  orders: Order[]
  channels: ChannelSummary[]
}

function App() {
  const [signedIn, setSignedIn] = useState(() => token.get() !== null)
  const [tab, setTab] = useState<Tab>('products')
  const [data, setData] = useState<Data | null>(null)
  const [loadError, setLoadError] = useState('')

  const signOut = useCallback(() => {
    token.clear()
    setSignedIn(false)
    setData(null)
  }, [])

  useEffect(() => setUnauthorizedHandler(signOut), [signOut])

  const refresh = useCallback(async () => {
    try {
      const [products, orders, channels] = await Promise.all([api.products(), api.orders(), api.channels()])
      setData({ products, orders, channels })
      setLoadError('')
    } catch (e) {
      setLoadError((e as Error).message)
    }
  }, [])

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

  if (!signedIn) return <Login onSignedIn={() => setSignedIn(true)} />

  const tabs: { id: Tab; label: string }[] = [
    { id: 'products', label: 'Products' },
    { id: 'orders', label: 'Orders' },
    { id: 'channels', label: 'Channels' },
  ]

  return (
    <div className="shell">
      <header className="topbar">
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
            </button>
          ))}
        </nav>
        <button className="link" onClick={signOut}>Sign out</button>
      </header>

      <main className="content">
        {loadError && <p className="banner error" role="alert">{loadError}</p>}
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

export default App
