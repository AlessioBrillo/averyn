import { useCallback, useEffect, useState } from 'react'
import { ApiError, getFeed, getFollowing, getPublicProfile } from './api'
import type { FeedItem } from './api'
import { Avatar } from './Avatar'
import { FindByHandle } from './FindByHandle'
import { ReportForm } from './ReportForm'
import { defaultTitle, drawingPath } from './feedRules'
import { formatDateTime, formatActivityDistance, formatDuration, formatPace } from './format'
import { t } from './i18n'

/** The caller's activities and those of the people they follow, newest first (TDD-0019). */
export function Feed({ open, onUnauthorized }: { open: (to: string) => void; onUnauthorized: () => void }) {
  const [items, setItems] = useState<FeedItem[] | null>(null)
  const [next, setNext] = useState<string | null>(null)
  const [me, setMe] = useState<string | null>(null)
  const [alone, setAlone] = useState(false)
  const [failed, setFailed] = useState(false)
  const [reporting, setReporting] = useState<FeedItem | null>(null)

  const fail = useCallback(
    (e: unknown) => {
      if (e instanceof ApiError && e.status === 401) onUnauthorized()
      else setFailed(true)
    },
    [onUnauthorized],
  )

  useEffect(() => {
    getFeed().then((page) => {
      setItems(page.items)
      setNext(page.nextCursor)
    }, fail)
    getPublicProfile()
      .then(async (profile) => {
        if (!profile.id) return
        setMe(profile.id)
        setAlone((await getFollowing(profile.id)).length === 0)
      })
      .catch(fail)
  }, [fail])

  async function more() {
    if (!next) return
    setFailed(false)
    try {
      const page = await getFeed(next)
      setItems((all) => [...(all ?? []), ...page.items])
      setNext(page.nextCursor)
    } catch (e) {
      fail(e)
    }
  }

  const link = (to: string, text: string) => (
    <a
      href={to}
      onClick={(e) => {
        e.preventDefault()
        open(to)
      }}
    >
      {text}
    </a>
  )

  return (
    <section>
      <h2>{t('Feed')}</h2>
      {failed && <p role="alert">{t('Something went wrong. Try again.')}</p>}
      {items === null && !failed && <p>{t('Loading…')}</p>}
      {alone && (
        <>
          <p>{t('Follow someone to see their activities here.')}</p>
          <FindByHandle open={open} onUnauthorized={onUnauthorized} />
        </>
      )}
      {items?.length === 0 && <p className="small">{t('Nothing to show.')}</p>}
      {items?.map((item) => {
        const { activity: a, owner } = item
        const path = drawingPath(item.line ?? [], 120, 80)
        const title = a.title ?? defaultTitle(a.sport, a.startedAt)
        const own = owner.id === me
        return (
          <article key={a.id}>
            <p>
              <Avatar userId={owner.id} present={owner.hasAvatar} />{' '}
              {link(
                owner.handle ? `/u/${owner.handle}` : `/users/${owner.id}`,
                owner.displayName ?? (owner.handle ? `@${owner.handle}` : t('Someone')),
              )}{' '}
              · {formatDateTime(a.startedAt)}
            </p>
            <h3>{link(own ? `/activities/${a.id}` : `/users/${owner.id}/activities/${a.id}`, title)}</h3>
            {a.description && <p style={{ whiteSpace: 'pre-line' }}>{a.description}</p>}
            <p>
              {formatActivityDistance(a)} · {formatDuration(a.movingMs)} · {formatPace(a.paceSecPerKm)}
            </p>
            {path && (
              <svg width={120} height={80} viewBox="-2 -2 124 84" aria-hidden="true">
                <path d={path} fill="none" stroke="currentColor" strokeWidth={2} />
              </svg>
            )}
            {me && !own && <button onClick={() => setReporting(item)}>{t('Report')}</button>}
            {reporting?.activity.id === a.id && (
              <ReportForm
                userId={owner.id}
                activityId={a.id}
                onDone={() => setReporting(null)}
                onUnauthorized={onUnauthorized}
              />
            )}
          </article>
        )
      })}
      {next && <button onClick={() => void more()}>{t('Load more')}</button>}
    </section>
  )
}
