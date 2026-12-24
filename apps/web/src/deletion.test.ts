import { describe, expect, it, vi } from 'vitest'
import type { ClientConfig } from './api'
import { deleteEverything, identityDeletionOf } from './deletion'

const deletion = { url: 'https://auth.example.org/auth/v1/users/me', scope: 'extra' }
const config: ClientConfig = {
  issuer: 'https://auth.example.org',
  clientId: 'a',
  webClientId: 'b',
  mapStyleUrl: 'https://tiles.example.org/style.json',
  identityDeletion: deletion,
}

describe('the deletion of the sign-in', () => {
  it('is offered only on the origin of the issuer', () => {
    expect(identityDeletionOf(config)).toEqual(deletion)
    expect(identityDeletionOf({ ...config, identityDeletion: null })).toBeNull()
    for (const url of ['https://evil.example.org/x', 'http://auth.example.org/x', 'not a url']) {
      expect(identityDeletionOf({ ...config, identityDeletion: { ...deletion, url } })).toBeNull()
    }
  })

  it('deletes the data first, then the sign-in, with the same token', async () => {
    const send = vi.fn(async () => new Response(null, { status: 204 }))
    expect(await deleteEverything('tok', deletion, send)).toBe('done')
    expect(send.mock.calls.map((c) => (c as unknown[])[0])).toEqual(['/v1/me', deletion.url])
    expect((send.mock.calls[1] as unknown[])[1]).toMatchObject({ headers: { Authorization: 'Bearer tok' } })
  })

  it('does not touch the sign-in when the data is still there', async () => {
    const send = vi.fn(async () => new Response(null, { status: 503 }))
    expect(await deleteEverything('tok', deletion, send)).toBe('account-failed')
    expect(send).toHaveBeenCalledTimes(1)
  })

  it('says when only the sign-in is left', async () => {
    const send = vi.fn(async (url: unknown) => {
      if (url === deletion.url) throw new TypeError('network')
      return new Response(null, { status: 204 })
    })
    expect(await deleteEverything('tok', deletion, send as unknown as typeof fetch)).toBe('sign-in-failed')
  })
})
