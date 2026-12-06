// The rules of the public profile as the form checks them. The server checks them again (`SocialProfile.problem()`).
import type { Relation } from './api'

export const HANDLE = /^[a-z0-9_.]{3,30}$/
export const MAX_NAME = 40
export const MAX_BIO = 160
export const MAX_AVATAR_BYTES = 5 * 1024 * 1024
export const RESERVED_HANDLES = new Set(
  'admin administrator averyn support help root system moderator mod me null undefined api www staff official security abuse privacy'.split(
    ' ',
  ),
)

/** What the user typed in the handle box, normalised the way the server does (trimmed, lower case, no leading @). */
export const cleanHandle = (text: string) => text.trim().replace(/^@/, '').toLowerCase()

export type HandleProblem = 'format' | 'reserved'

/** Null when the handle can be sent; empty means "no handle", which is allowed. */
export function handleProblem(handle: string): HandleProblem | null {
  if (handle === '') return null
  if (!HANDLE.test(handle)) return 'format'
  return RESERVED_HANDLES.has(handle) ? 'reserved' : null
}

export type FollowAction = 'follow' | 'cancel' | 'unfollow' | null

/** The one button a card offers for a relation: none for yourself and for a person you blocked. */
export function followAction(relation: Relation): FollowAction {
  switch (relation) {
    case 'none':
      return 'follow'
    case 'requested':
      return 'cancel'
    case 'following':
      return 'unfollow'
    default:
      return null
  }
}

/** Which confirmation an activity needs before it is shown beyond followers; null when none (the texts live in the view). */
export function visibilityWarning(next: 'private' | 'followers' | 'public' | 'link'): 'public' | 'link' | null {
  return next === 'public' || next === 'link' ? next : null
}

export const SHARE_PATH = /^\/shared\/([A-Za-z0-9_-]{20,64})$/

export const shareUrl = (origin: string, token: string) => `${origin}/shared/${token}`
