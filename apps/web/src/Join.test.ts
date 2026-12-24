import { expect, test } from 'vitest'
import { invitationTo } from './Join'

test('the invitation carries the whole address', () => {
  const link = new URL(invitationTo('https://averyn.example.org:8443'))
  expect(link.protocol).toBe('averyn:')
  expect(link.host).toBe('connect')
  expect(link.searchParams.get('server')).toBe('https://averyn.example.org:8443')
})
