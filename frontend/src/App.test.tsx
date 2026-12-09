import { render, screen } from '@testing-library/react'
import { expect, it, vi } from 'vitest'
import App from './App'
import { token } from './api'

it('goes back to sign-in and says why when the session has expired', async () => {
  token.set('expired-jwt')
  vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ status: 401, message: 'Authentication required' }), { status: 401 })))

  render(<App />)

  expect(await screen.findByText('Your session expired. Sign in again.')).toBeTruthy()
  expect(token.get()).toBeNull()
})
