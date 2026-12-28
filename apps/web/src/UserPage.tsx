import { useCallback, useEffect, useState } from 'react'
import type { PublicActivity, UserCard } from './api'
import {
  ApiError,
  blockUser,
  follow,
  getUserActivities,
  getUserByHandle,
  getUserCard,
  unblockUser,
  unfollow,
} from './api'
import { Avatar } from './Avatar'
import { ReportForm } from './ReportForm'
import { formatActivityDistance, formatDate, formatDuration, formatPace, formatSport } from './format'
import { t } from './i18n'
import { followAction } from './social'

/** Someone else's page: the card as the server lets this viewer see it, and the activities they may see. */
export function UserPage({
  handle,
  id,
  open,
  onUnauthorized,
}: {
  handle?: string
  id?: string
  open: (path: string) => void
  onUnauthorized: () => void
}) {
  const [card, setCard] = useState<UserCard | null>(null)
  const [items, setItems] = useState<PublicActivity[]>([])
  const [next, setNext] = useState<string | null>(null)
  const [message, setMessage] = useState<string | null>(null)
  const [reporting, setReporting] = useState<{ activityId?: string } | null>(null)

  const fail = useCallback(
    (e: unknown) => {
      if (e instanceof ApiError && e.status === 401) return onUnauthorized()
      if (e instanceof ApiError && e.status === 403) return setMessage(t('Confirm in your public profile that you are 16 or older, then try again.'))
      // Hidden and missing look the same on purpose (TDD-0018 F3): one message for both.
      setMessage(e instanceof ApiError && e.status === 404 ? t('This page does not exist.') : t('Something went wrong. Try again.'))
    },
    [onUnauthorized],
  )

  const load = useCallback(async () => {
    try {
      const c = handle ? await getUserByHandle(handle) : await getUserCard(id ?? '')
      setCard(c)
      if (c.relation !== 'blocked') {
        const page = await getUserActivities(c.id)
        setItems(page.items)
        setNext(page.nextCursor)
      } else {
        setItems([])
        setNext(null)
      }
    } catch (e) {
      fail(e)
    }
  }, [handle, id, fail])

  useEffect(() => {
    void load()
  }, [load])

  async function more() {
    if (!card || !next) return
    try {
      const page = await getUserActivities(card.id, next)
      setItems([...items, ...page.items])
      setNext(page.nextCursor)
    } catch (e) {
      fail(e)
    }
  }

  const act = (fn: () => Promise<unknown>) => async () => {
    try {
      await fn()
      await load()
    } catch (e) {
      fail(e)
    }
  }

  if (!card) return <p>{message ?? t('Loading…')}</p>
  const action = followAction(card.relation)
  return (
    <section>
      <h2>
        <Avatar userId={card.id} present={card.hasAvatar} /> {card.displayName ?? (card.handle ? `@${card.handle}` : t('Someone'))}
      </h2>
      {card.displayName && card.handle && <p className="small">@{card.handle}</p>}
      {card.sport && <p>{card.sport}</p>}
      {card.bio && <p>{card.bio}</p>}
      {message && <p role="status">{message}</p>}
      {action && (
        <button onClick={act(() => (action === 'follow' ? follow(card.id) : unfollow(card.id)))}>
          {action === 'follow' ? t('Follow') : action === 'cancel' ? t('Cancel request') : t('Unfollow')}
        </button>
      )}{' '}
      {card.relation === 'blocked' && <button onClick={act(() => unblockUser(card.id))}>{t('Unblock')}</button>}
      {card.relation !== 'self' && card.relation !== 'blocked' && (
        <button onClick={act(() => blockUser(card.id))}>{t('Block')}</button>
      )}
      {card.relation !== 'self' && <button onClick={() => setReporting({})}>{t('Report')}</button>}
      {reporting && (
        <ReportForm
          key={reporting.activityId ?? 'person'}
          userId={card.id}
          activityId={reporting.activityId}
          onDone={() => setReporting(null)}
          onUnauthorized={onUnauthorized}
        />
      )}
      {card.restricted && <p className="small">{t('This profile is private. Follow to see more, once approved.')}</p>}
      {card.relation !== 'blocked' && (
        <>
          <h3>{t('Activities')}</h3>
          {items.length === 0 && <p className="small">{t('Nothing to show.')}</p>}
          <ul>
            {items.map((a) => (
              <li key={a.id}>
                <a
                  href={`/users/${card.id}/activities/${a.id}`}
                  onClick={(e) => {
                    e.preventDefault()
                    open(`/users/${card.id}/activities/${a.id}`)
                  }}
                >
                  {formatDate(a.startedAt)} · {formatSport(a.sport)}
                </a>{' '}
                · {formatActivityDistance(a)} ·{' '}
                {formatDuration(a.movingMs)} · {formatPace(a.paceSecPerKm)}{a.title ? ` · ${a.title}` : ''}{' '}
                {card.relation !== 'self' && <button onClick={() => setReporting({ activityId: a.id })}>{t('Report')}</button>}
              </li>
            ))}
          </ul>
          {next && <button onClick={() => void more()}>{t('Load more')}</button>}
        </>
      )}
    </section>
  )
}
