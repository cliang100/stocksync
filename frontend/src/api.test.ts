import { describe, expect, it, vi } from 'vitest'
import { api, ApiError, setUnauthorizedHandler, token } from './api'

function respond(status: number, body?: unknown) {
  const fetch = vi.fn().mockResolvedValue(new Response(body === undefined ? null : JSON.stringify(body), { status }))
  vi.stubGlobal('fetch', fetch)
  return fetch
}

async function failure(call: Promise<unknown>) {
  const err = await call.then(() => null, e => e)
  expect(err).toBeInstanceOf(ApiError)
  return err as ApiError
}

describe('api', () => {
  it('sends the token and parses the body', async () => {
    token.set('jwt-1')
    const fetch = respond(200, [{ id: 1 }])

    expect(await api.products()).toEqual([{ id: 1 }])
    expect(fetch).toHaveBeenCalledWith('/api/products', expect.objectContaining({
      method: 'GET',
      headers: { Authorization: 'Bearer jwt-1' },
    }))
  })

  it('reports an expired session when a signed-in request gets a 401', async () => {
    token.set('expired')
    const onUnauthorized = vi.fn()
    setUnauthorizedHandler(onUnauthorized)
    respond(401, { status: 401, error: 'Unauthorized', message: 'Authentication required' })

    const err = await failure(api.products())

    expect(err.status).toBe(401)
    expect(onUnauthorized).toHaveBeenCalledOnce()
  })

  it('treats a 401 from sign-in as wrong credentials, not an expired session', async () => {
    token.set('stale')
    const onUnauthorized = vi.fn()
    setUnauthorizedHandler(onUnauthorized)
    const fetch = respond(401, { status: 401, message: 'Invalid email or password' })

    const err = await failure(api.login('a@example.com', 'nope'))

    expect(err.message).toBe('Invalid email or password')
    expect(onUnauthorized).not.toHaveBeenCalled()
    expect(fetch.mock.calls[0][1].headers).not.toHaveProperty('Authorization')
  })

  it('shows the server message for a 429', async () => {
    token.set('jwt-1')
    respond(429, { status: 429, error: 'Too Many Requests', message: 'Too many attempts. Try again in 42 seconds.' })

    const err = await failure(api.createProduct('SKU-1', 'Mug', 3))

    expect(err.status).toBe(429)
    expect(err.message).toBe('Too many attempts. Try again in 42 seconds.')
  })

  it('keeps field errors from a validation failure', async () => {
    respond(400, { status: 400, message: 'Validation failed', fieldErrors: { sku: 'sku is required' } })

    const err = await failure(api.createProduct('', 'Mug', 3))

    expect(err.fieldErrors).toEqual({ sku: 'sku is required' })
  })

  it('falls back to the status when the error body is not JSON', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('<html>Bad gateway</html>', { status: 502 })))

    expect((await failure(api.products())).message).toBe('Request failed (502)')
  })

  it('says the server is unreachable when fetch itself fails', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')))

    const err = await failure(api.products())

    expect(err.status).toBe(0)
    expect(err.message).toBe('Could not reach the server')
  })

  it('returns a rejected order as data rather than an error', async () => {
    respond(409, { id: 7, status: 'REJECTED' })

    expect(await api.placeOrder('shopify', 'X-1', [{ productId: 1, quantity: 9 }])).toEqual({ id: 7, status: 'REJECTED' })
  })
})
