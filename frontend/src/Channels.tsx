import { useState } from 'react'
import { api, type Channel } from './api'
import type { Data } from './App'

const NAMES: Record<Channel, string> = { SHOPIFY: 'Shopify', AMAZON: 'Amazon', EBAY: 'eBay' }

interface Props {
  data: Data
  refresh: () => Promise<void>
}

export default function Channels({ data, refresh }: Props) {
  const [error, setError] = useState('')
  const { verified } = data.account

  async function run(action: () => Promise<unknown>) {
    try {
      await action()
      setError('')
      await refresh()
    } catch (err) {
      setError((err as Error).message)
    }
  }

  return (
    <>
      <header className="page-head">
        <div>
          <h1>Channels</h1>
          <p className="muted">
            Connected channels get every product's available stock. When stock changes, a background worker pushes the
            new number and retries with backoff if the channel fails. These channels are simulated and fail 10% of pushes
            on purpose.
          </p>
        </div>
      </header>
      {error && <p className="banner error" role="alert">{error}</p>}
      <div className="cards">
        {data.channels.map(c => (
          <section key={c.channel} className="card channel">
            <header>
              <h2>{NAMES[c.channel]}</h2>
              <span className={c.connected ? 'status confirmed' : 'status'}>{c.connected ? 'connected' : 'off'}</span>
            </header>
            {c.connected && (
              <dl className="counts">
                <div><dt>Synced</dt><dd>{c.synced}</dd></div>
                <div><dt>Syncing</dt><dd>{c.pending}</dd></div>
                <div><dt>Failed</dt><dd className={c.failed ? 'error' : undefined}>{c.failed}</dd></div>
              </dl>
            )}
            <div className="actions">
              {c.connected ? (
                <>
                  {c.failed > 0 && <button className="small" onClick={() => run(() => api.retry(c.channel))}>Retry failed</button>}
                  <button className="small subtle" onClick={() => run(() => api.disconnect(c.channel))}>Disconnect</button>
                </>
              ) : (
                <button
                  className="small primary"
                  disabled={!verified}
                  title={verified ? undefined : 'Verify your email to connect channels'}
                  onClick={() => run(() => api.connect(c.channel))}
                >
                  Connect
                </button>
              )}
            </div>
          </section>
        ))}
      </div>
    </>
  )
}
