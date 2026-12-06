import { describe, expect, it } from 'vitest'
import { SHARE_PATH, cleanHandle, followAction, handleProblem, shareUrl, visibilityWarning } from './social'

describe('handle', () => {
  it('is cleaned like the server does', () => expect(cleanHandle('  @Ann.B ')).toBe('ann.b'))
  it('accepts a good handle and an empty one', () => {
    expect(handleProblem('ann_b.1')).toBeNull()
    expect(handleProblem('')).toBeNull()
  })
  it('refuses a short, long or odd handle', () => {
    for (const h of ['ab', 'a'.repeat(31), 'Ann', 'a b', 'ann-b']) expect(handleProblem(h)).toBe('format')
  })
  it('refuses a reserved word', () => expect(handleProblem('admin')).toBe('reserved'))
})

describe('followAction', () => {
  it('offers one button per relation, none for self and blocked', () => {
    expect(followAction('none')).toBe('follow')
    expect(followAction('requested')).toBe('cancel')
    expect(followAction('following')).toBe('unfollow')
    expect(followAction('self')).toBeNull()
    expect(followAction('blocked')).toBeNull()
  })
})

describe('sharing', () => {
  it('asks before public and link only', () => {
    expect(visibilityWarning('public')).not.toBeNull()
    expect(visibilityWarning('link')).not.toBeNull()
    expect(visibilityWarning('followers')).toBeNull()
    expect(visibilityWarning('private')).toBeNull()
  })
  it('builds the link and reads the token back from a path', () => {
    const token = 'a'.repeat(32)
    expect(shareUrl('https://x.example', token)).toBe(`https://x.example/shared/${token}`)
    expect(SHARE_PATH.exec(`/shared/${token}`)?.[1]).toBe(token)
    expect(SHARE_PATH.test('/shared/short')).toBe(false)
  })
})
