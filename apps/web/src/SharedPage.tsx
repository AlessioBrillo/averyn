import { useEffect, useState } from 'react'
import type { PublicActivity, Track } from './api'
import { ApiError, getShared, getSharedTrack, getUserActivity, getUserTrack } from './api'
import { formatActivityDistance, formatDate, formatDuration, formatPace, formatSport } from './format'
import { t } from './i18n'
import { TrackMap } from './TrackMap'

/** An activity opened from a link, with no sign-in (TDD-0018 F10): the summary and the zone-cut track. Never indexed. */
export function SharedPage({ token, mapStyleUrl }: { token: string; mapStyleUrl: string }) {
  const [activity, setActivity] = useState<PublicActivity | null>(null)
  const [track, setTrack] = useState<Track | null>(null)
  const [failed, setFailed] = useState(false)

  useEffect(() => {
    // The server sends `X-Robots-Tag` too; the meta is for the crawlers that read the page instead of the headers.
    const meta = document.createElement('meta')
    meta.name = 'robots'
    meta.content = 'noindex, nofollow'
    document.head.appendChild(meta)
    return () => meta.remove()
  }, [])

  useEffect(() => {
    let current = true
    getShared(token).then(
      (a) => current && setActivity(a),
      () => current && setFailed(true),
    )
    // No track is not a failure of the page: the summary is still worth showing.
    getSharedTrack(token).then(
      (tr) => current && setTrack(tr),
      () => undefined,
    )
    return () => {
      current = false
    }
  }, [token])

  if (failed) return <p role="alert">{t('This link is not valid, or the owner stopped sharing it.')}</p>
  if (!activity) return <p>{t('Loading…')}</p>
  return <PublicActivityView activity={activity} track={track} mapStyleUrl={mapStyleUrl} />
}

/**
 * Someone else's activity, opened from the feed or their page: what the server lets this viewer see (TDD-0018 F3),
 * with the owner's zones already cut out of the track. Hidden and missing look the same.
 */
export function UserActivityPage({
  userId,
  activityId,
  mapStyleUrl,
  onUnauthorized,
}: {
  userId: string
  activityId: string
  mapStyleUrl: string
  onUnauthorized: () => void
}) {
  const [activity, setActivity] = useState<PublicActivity | null>(null)
  const [track, setTrack] = useState<Track | null>(null)
  const [message, setMessage] = useState<string | null>(null)

  useEffect(() => {
    let current = true
    getUserActivity(userId, activityId).then(
      (a) => current && setActivity(a),
      (e: unknown) => {
        if (!current) return
        if (e instanceof ApiError && e.status === 401) return onUnauthorized()
        setMessage(
          e instanceof ApiError && e.status === 404 ? t('This page does not exist.') : t('Something went wrong. Try again.'),
        )
      },
    )
    getUserTrack(userId, activityId).then(
      (tr) => current && setTrack(tr),
      () => undefined,
    )
    return () => {
      current = false
    }
  }, [userId, activityId, onUnauthorized])

  if (message) return <p role="alert">{message}</p>
  if (!activity) return <p>{t('Loading…')}</p>
  return <PublicActivityView activity={activity} track={track} mapStyleUrl={mapStyleUrl} />
}

/** The summary of an activity seen by someone other than its owner: no health field exists in it. */
function PublicActivityView({
  activity,
  track,
  mapStyleUrl,
}: {
  activity: PublicActivity
  track: Track | null
  mapStyleUrl: string
}) {
  return (
    <>
      <h2>
        {formatDate(activity.startedAt)} · {formatSport(activity.sport)}
      </h2>
      {activity.title && <h3>{activity.title}</h3>}
      {activity.description && <p style={{ whiteSpace: 'pre-line' }}>{activity.description}</p>}
      {track?.geometry && <TrackMap track={track} mapStyleUrl={mapStyleUrl} />}
      <dl className="metrics">
        <div>
          <dt>{t('Distance')}</dt>
          <dd>{formatActivityDistance(activity)}</dd>
        </div>
        <div>
          <dt>{t('Moving time')}</dt>
          <dd>{formatDuration(activity.movingMs)}</dd>
        </div>
        <div>
          <dt>{t('Pace')}</dt>
          <dd>{formatPace(activity.paceSecPerKm)}</dd>
        </div>
      </dl>
    </>
  )
}
