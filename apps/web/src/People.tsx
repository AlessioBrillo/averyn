import { useCallback, useEffect, useState } from 'react'
import type { ReactNode } from 'react'
import type { UserRef } from './api'
import {
  ApiError,
  answerFollowRequest,
  getBlocks,
  getFollowRequests,
  getFollowers,
  getFollowing,
  getPublicProfile,
  removeFollower,
  unblockUser,
} from './api'
import { Avatar } from './Avatar'
import { FindByHandle } from './FindByHandle'
import { t } from './i18n'

function Row({ u, open, children }: { u: UserRef; open: (u: UserRef) => void; children?: ReactNode }) {
  return (
    <li>
      <Avatar userId={u.id} present={u.hasAvatar} />{' '}
      <a
        href={u.handle ? `/u/${u.handle}` : `/users/${u.id}`}
        onClick={(e) => {
          e.preventDefault()
          open(u)
        }}
      >
        {u.displayName ?? (u.handle ? `@${u.handle}` : t('Someone'))}
      </a>
      {u.displayName && u.handle ? ` @${u.handle}` : ''} {children}
    </li>
  )
}

/** Find a person by exact handle, answer follow requests, and see followers, following and blocked people. */
export function People({
  onUnauthorized,
  open,
  onRequests,
}: {
  onUnauthorized: () => void
  open: (to: string) => void
  /** Tells the header how many requests are waiting (the badge). */
  onRequests: (count: number) => void
}) {
  const [message, setMessage] = useState<string | null>(null)
  const [requests, setRequests] = useState<UserRef[]>([])
  const [followers, setFollowers] = useState<UserRef[]>([])
  const [following, setFollowing] = useState<UserRef[]>([])
  const [blocked, setBlocked] = useState<UserRef[]>([])

  const fail = useCallback(
    (e: unknown) => {
      if (e instanceof ApiError && e.status === 401) onUnauthorized()
      else setMessage(t('Something went wrong. Try again.'))
    },
    [onUnauthorized],
  )

  const load = useCallback(async () => {
    try {
      const me = (await getPublicProfile()).id
      const [r, b, f1, f2] = await Promise.all([
        getFollowRequests(),
        getBlocks(),
        me ? getFollowers(me) : Promise.resolve([]),
        me ? getFollowing(me) : Promise.resolve([]),
      ])
      setRequests(r.items)
      onRequests(r.count)
      setBlocked(b)
      setFollowers(f1)
      setFollowing(f2)
    } catch (e) {
      fail(e)
    }
  }, [fail, onRequests])

  useEffect(() => {
    void load()
  }, [load])

  const go = (u: UserRef) => open(u.handle ? `/u/${u.handle}` : `/users/${u.id}`)

  const act = (fn: () => Promise<void>) => async () => {
    try {
      await fn()
      await load()
    } catch (e) {
      fail(e)
    }
  }

  return (
    <section>
      <h2>{t('People')}</h2>
      <FindByHandle open={open} onUnauthorized={onUnauthorized} />
      {message && <p role="status">{message}</p>}
      <h3>{t('Follow requests')}</h3>
      {requests.length === 0 ? <p className="small">{t('None.')}</p> : null}
      <ul>
        {requests.map((u) => (
          <Row key={u.id} u={u} open={go}>
            <button onClick={act(() => answerFollowRequest(u.id, true))}>{t('Accept')}</button>{' '}
            <button onClick={act(() => answerFollowRequest(u.id, false))}>{t('Decline')}</button>
          </Row>
        ))}
      </ul>
      <h3>{t('Followers')}</h3>
      <ul>
        {followers.map((u) => (
          <Row key={u.id} u={u} open={go}>
            <button onClick={act(() => removeFollower(u.id))}>{t('Remove')}</button>
          </Row>
        ))}
      </ul>
      <h3>{t('Following')}</h3>
      <ul>
        {following.map((u) => (
          <Row key={u.id} u={u} open={go} />
        ))}
      </ul>
      <h3>{t('Blocked')}</h3>
      <ul>
        {blocked.map((u) => (
          <Row key={u.id} u={u} open={go}>
            <button onClick={act(() => unblockUser(u.id))}>{t('Unblock')}</button>
          </Row>
        ))}
      </ul>
    </section>
  )
}
