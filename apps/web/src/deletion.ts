import type { ClientConfig } from './api'

/** How the identity provider lets a person delete their own sign-in (ADR-0038); absent when it does not. */
export type IdentityDeletion = NonNullable<ClientConfig['identityDeletion']>

/** What became of a deletion: `other-account` deleted nothing, `sign-in-failed` has deleted the data of Averyn. */
export type DeletionStatus = 'done' | 'other-account' | 'account-failed' | 'sign-in-failed'

/**
 * The deletion this configuration allows. The token goes only to the identity provider that issued it, so an address
 * on any other origin is ignored.
 */
export function identityDeletionOf(config: ClientConfig): IdentityDeletion | null {
  const deletion = config.identityDeletion
  if (!deletion) return null
  try {
    return new URL(deletion.url).origin === new URL(config.issuer).origin ? deletion : null
  } catch {
    return null
  }
}

/**
 * Deletes the data of Averyn first, then the sign-in: the token dies with the sign-in, and a failure in between can be
 * tried again. Both calls can be repeated.
 */
export async function deleteEverything(
  token: string,
  deletion: IdentityDeletion,
  send: typeof fetch = fetch,
): Promise<DeletionStatus> {
  const remove = async (url: string) => {
    try {
      return (await send(url, { method: 'DELETE', headers: { Authorization: `Bearer ${token}` } })).ok
    } catch {
      return false
    }
  }
  if (!(await remove('/v1/me'))) return 'account-failed'
  return (await remove(deletion.url)) ? 'done' : 'sign-in-failed'
}
