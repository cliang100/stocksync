import { useState, type FormEvent } from 'react'
import { api, ApiError, startDemo, token } from './api'
import type { Notice } from './App'

export default function Login({ notice, onSignedIn }: { notice: Notice | null; onSignedIn: () => void }) {
  const [mode, setMode] = useState<'login' | 'signup'>('login')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)

  async function submit(e: FormEvent) {
    e.preventDefault()
    setBusy(true)
    setError('')
    try {
      if (mode === 'signup') await api.signup(email, password)
      token.set((await api.login(email, password)).token)
      onSignedIn()
    } catch (err) {
      const fields = err instanceof ApiError && err.fieldErrors
      setError(fields ? Object.values(fields).join('. ') : (err as Error).message)
    } finally {
      setBusy(false)
    }
  }

  async function demo() {
    setBusy(true)
    setError('')
    try {
      await startDemo()
      onSignedIn()
    } catch (err) {
      token.clear()
      setError((err as Error).message)
      setBusy(false)
    }
  }

  return (
    <main className="auth">
      <h1 className="brand">StockSync</h1>
      <p className="muted">One stock count for every channel you sell on. Orders reserve units atomically, so nothing oversells.</p>

      {notice && (
        <p className={notice.ok ? 'banner ok' : 'banner error'} role="status">
          {notice.text}{notice.ok && ' Sign in to continue.'}
        </p>
      )}

      <form className="card" onSubmit={submit}>
        <h2>{mode === 'login' ? 'Sign in' : 'Create an account'}</h2>
        <label>
          Email
          <input type="email" autoComplete="email" required value={email} onChange={e => setEmail(e.target.value)} />
        </label>
        <label>
          Password
          <input
            type="password"
            autoComplete={mode === 'login' ? 'current-password' : 'new-password'}
            required
            minLength={mode === 'signup' ? 8 : undefined}
            value={password}
            onChange={e => setPassword(e.target.value)}
          />
        </label>
        {error && <p className="error" role="alert">{error}</p>}
        <button className="primary" disabled={busy}>
          {busy ? 'Please wait…' : mode === 'login' ? 'Sign in' : 'Sign up'}
        </button>
        <button type="button" className="link" onClick={() => { setMode(mode === 'login' ? 'signup' : 'login'); setError('') }}>
          {mode === 'login' ? 'New here? Create an account' : 'Have an account? Sign in'}
        </button>
      </form>

      <button className="demo" onClick={demo} disabled={busy}>Try the demo, no sign-up needed</button>
      <p className="muted small">Creates a private sample account with products, connected channels and a few orders.</p>
    </main>
  )
}
