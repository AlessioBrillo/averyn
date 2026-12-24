import { UserManager, WebStorageStateStore } from 'oidc-client-ts'
import type { ClientConfig } from './api'
import { deleteEverything, identityDeletionOf } from './deletion'
import type { DeletionStatus, IdentityDeletion } from './deletion'

// Authorization code + PKCE against the IdP named by /v1/client-config (TDD-0003 §5.3). The session lives in
// sessionStorage only (W5). ponytail: no silent renew, an expired token sends the user through sign-in again;
// add refresh tokens (offline_access) if that proves annoying.

let manager: UserManager | undefined

export interface Session {
  config: ClientConfig
  signedIn: boolean
  /** The end of a deletion this page load has just carried out, and whose it was, to try again. */
  deletion?: { status: DeletionStatus; sub: string }
}

let started: Promise<Session> | undefined

/** Idempotent (React StrictMode runs effects twice, and the code exchange must happen once). */
export function start(): Promise<Session> {
  started ??= begin()
  return started
}

async function begin(): Promise<Session> {
  const response = await fetch('/v1/client-config')
  if (!response.ok) throw new Error(`client-config: HTTP ${response.status}`)
  const config = (await response.json()) as ClientConfig
  const store = new WebStorageStateStore({ store: window.sessionStorage })
  manager = new UserManager({
    authority: config.issuer,
    client_id: config.webClientId,
    redirect_uri: `${window.location.origin}/callback`,
    post_logout_redirect_uri: `${window.location.origin}/`,
    response_type: 'code',
    scope: 'openid',
    userStore: store,
    stateStore: store,
  })
  if (window.location.pathname === '/callback') {
    const user = await manager.signinRedirectCallback()
    window.history.replaceState(null, '', '/')
    const sub = (user.state as { deleteAccountOf?: string } | undefined)?.deleteAccountOf
    if (sub) {
      // This token can also act on the sign-in: used here once, and never kept as the session.
      await manager.removeUser()
      const deletion = identityDeletionOf(config)
      const status =
        user.profile.sub !== sub
          ? 'other-account'
          : deletion
            ? await deleteEverything(user.access_token, deletion)
            : 'sign-in-failed'
      return { config, signedIn: false, deletion: { status, sub } }
    }
  }
  return { config, signedIn: (await currentToken()) !== null }
}

/** The access token, or null when signed out or expired. */
export async function currentToken(): Promise<string | null> {
  const user = await manager?.getUser()
  return user && !user.expired ? user.access_token : null
}

export async function signIn(): Promise<void> {
  await manager?.signinRedirect()
}

/**
 * Signs in again before a deletion: it proves who is at the keyboard, and gets the one token that can delete the
 * sign-in. The deletion goes on in `begin`, only if the same person ([sub], by default who is signed in) comes back.
 */
export async function signInToDelete(deletion: IdentityDeletion, sub?: string): Promise<void> {
  const deleteAccountOf = sub ?? (await manager?.getUser())?.profile.sub
  if (!deleteAccountOf) throw new Error('not signed in')
  await manager?.signinRedirect({ scope: `openid ${deletion.scope}`, prompt: 'login', state: { deleteAccountOf } })
}

/** Ends the session here and at the identity provider, or the next person at this browser would be let in. */
export async function signOut(): Promise<void> {
  try {
    await manager?.signoutRedirect()
  } catch {
    // The identity provider cannot be reached: the session of this page ends anyway.
    await manager?.removeUser()
    window.location.assign('/')
  }
}
