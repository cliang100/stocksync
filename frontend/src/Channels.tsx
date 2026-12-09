import { useState } from 'react'
import { api, CHANNEL_NAMES } from './api'
import type { Data } from './App'

interface Props {
  data: Data
  refresh: () => Promise<void>
}

export default function Channels({ data, refresh }: Props) {
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const { verified } = data.account

  async function run(action: () => Promise<unknown>) {
    setBusy(true)
    try {
      await action()
      setError('')
      await refresh()
    } catch (err) {
      setError((err as Error).message)
    } finally {
      setBusy(false)
    }
  }

  return (
    <>
      <header className="page-head">
        <div>
          <h1>Channels</h1>
          <p className="muted">
            Connected channels get every product's available stock. When stock changes, a background worker pushes the
            new number and retries with backoff if the channel fails. Amazon and eBay are simulated and fail 10% of pushes
            on purpose. Shopify is simulated the same way, except for the account that owns the server's connected store.
          </p>
        </div>
      </header>
      {error && <p className="banner error" role="alert">{error}</p>}
      <div className="table-wrap">
        <table>
          <thead>
            <tr>
              <th>Channel</th>
              <th>Sync</th>
              <th><span className="sr-only">Actions</span></th>
            </tr>
          </thead>
          <tbody>
            {data.channels.map(c => {
              const total = c.synced + c.pending + c.failed
              return (
                <tr key={c.channel}>
                  <td>
                    <div className={`ch ch-${c.channel.toLowerCase()} strong`}>{CHANNEL_NAMES[c.channel]}</div>
                    <div className="muted small">{c.connected ? 'Connected' : 'Not connected'}</div>
                  </td>
                  <td className="sync-col">
                    {c.connected ? (
                      <>
                        <div className="bar segments" aria-hidden="true">
                          {total > 0 && (['synced', 'pending', 'failed'] as const).map(k => (
                            <span key={k} className={k} style={{ width: `${(c[k] / total) * 100}%` }} />
                          ))}
                        </div>
                        <div className="muted small">
                          {c.synced} synced, {c.pending} syncing, <span className={c.failed ? 'error' : undefined}>{c.failed} failed</span>
                        </div>
                      </>
                    ) : (
                      <span className="muted small">Connect to start pushing stock to {CHANNEL_NAMES[c.channel]}.</span>
                    )}
                  </td>
                  <td className="actions">
                    {c.connected ? (
                      <>
                        {c.failed > 0 && <button className="small" disabled={busy} onClick={() => run(() => api.retry(c.channel))}>Retry failed</button>}
                        <button className="small subtle" disabled={busy} onClick={() => run(() => api.disconnect(c.channel))}>Disconnect</button>
                      </>
                    ) : (
                      <button
                        className="small primary"
                        disabled={!verified || busy}
                        title={verified ? undefined : 'Verify your email to connect channels'}
                        onClick={() => run(() => api.connect(c.channel))}
                      >
                        Connect
                      </button>
                    )}
                  </td>
                </tr>
              )
            })}
          </tbody>
        </table>
      </div>
    </>
  )
}
