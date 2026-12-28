import { useEffect, useState } from 'react'
import { Analysis } from './Analysis'
import { DetailsForm } from './DetailsForm'
import { SynapseSignals } from './SynapseSignals'
import { TrackMap } from './TrackMap'
import { VisibilityControl } from './VisibilityControl'
import { AddZone } from './PrivateZones'
import { trackStart } from './zones'
import { ApiError, deleteActivity, getActivity, getAnalysis, getTrack } from './api'
import type { ActivityAnalysis, ActivitySummary, Track } from './api'
import { formatDateTime, formatDistance, formatDuration, formatQuality, formatRate, formatSport } from './format'
import { t } from './i18n'

type Loaded = { activity: ActivitySummary; track: Track }

/**
 * The analysis of the activity that is open. It carries the id of the activity it belongs to: the state of a
 * previous activity must never show up under the next one.
 */
type AnalysisState =
  | { id: string; value: ActivityAnalysis }
  | { id: string; error: 'busy' | 'unavailable' }

/** `onUnauthorized` must be stable (useCallback): it is an effect dependency. */
export function ActivityDetail({
  id,
  mapStyleUrl,
  onUnauthorized,
  onDeleted,
  social,
}: {
  id: string
  mapStyleUrl: string
  onUnauthorized: () => void
  onDeleted: () => void
  /** Whether the instance lets an activity be shown to someone else. */
  social: boolean
}) {
  const [loaded, setLoaded] = useState<Loaded | null>(null)
  const [error, setError] = useState<'notFound' | 'failed' | null>(null)
  const [deleteFailed, setDeleteFailed] = useState(false)
  const [hidingStart, setHidingStart] = useState(false)
  // The analysis is a separate call: an activity without an analysis is still an activity.
  const [analysisState, setAnalysisState] = useState<AnalysisState | null>(null)

  useEffect(() => {
    let current = true
    Promise.all([getActivity(id), getTrack(id)])
      .then(([activity, track]) => current && setLoaded({ activity, track }))
      .catch((e: unknown) => {
        if (!current) return
        if (e instanceof ApiError && e.status === 401) onUnauthorized()
        else setError(e instanceof ApiError && e.status === 404 ? 'notFound' : 'failed')
      })
    return () => {
      current = false
    }
  }, [id, onUnauthorized])

  useEffect(() => {
    let current = true
    // The analysis of an activity that was stored before the analysis existed is computed by the server when it
    // is read, and the server can be busy: a 503 means "come back", not "there is no analysis".
    const load = (attempt: number) => {
      getAnalysis(id).then(
        (value) => current && setAnalysisState({ id, value }),
        (e: unknown) => {
          if (!current) return
          if (e instanceof ApiError && e.status === 401) {
            onUnauthorized()
            return
          }
          if (e instanceof ApiError && e.status === 503 && attempt < 2) {
            window.setTimeout(() => current && load(attempt + 1), 2000)
            return
          }
          setAnalysisState({
            id,
            error: e instanceof ApiError && e.status === 503 ? 'busy' : 'unavailable',
          })
        },
      )
    }
    load(0)
    return () => {
      current = false
    }
  }, [id, onUnauthorized])

  const analysis = analysisState?.id === id && 'value' in analysisState ? analysisState.value : null
  const analysisError = analysisState?.id === id && 'error' in analysisState ? analysisState.error : null

  const line = loaded?.track.geometry
  const start = trackStart(line?.coordinates)

  function remove() {
    if (!window.confirm(t('Delete this activity and its recorded data for good? This cannot be undone.'))) return
    setDeleteFailed(false)
    deleteActivity(id).then(onDeleted, (e: unknown) => {
      if (e instanceof ApiError && e.status === 401) onUnauthorized()
      else setDeleteFailed(true)
    })
  }

  if (error === 'notFound') return <p role="alert">{t('Activity not found.')}</p>
  if (error) return <p role="alert">{t('Could not load this activity.')}</p>
  if (!loaded) return <p>{t('Loading…')}</p>

  const { activity } = loaded
  const rate = formatRate(activity.sport, activity)
  // Recorded with no location (ADR-0044): the numbers of a track are not zero there, they do not exist.
  const indoor = activity.sport === 'INDOOR'
  const trackMetrics: [string, string][] = [
    [t('Distance'), formatDistance(activity.distanceM)],
    [t('Stationary'), formatDuration(activity.stationaryMs)],
    [rate.label, rate.value],
    [t('GPS quality'), formatQuality(activity.qualityGrade)],
  ]
  const metrics: [string, string][] = [
    [indoor ? t('Recording time') : t('Moving time'), formatDuration(activity.movingMs)],
    [t('Elapsed time'), formatDuration(activity.elapsedMs)],
    [t('Paused'), formatDuration(activity.pausedMs)],
    ...(indoor ? [] : trackMetrics),
    [t('Unreadable records'), String(activity.droppedRecords)],
    ...(activity.avgHrBpm > 0
      ? [
          [
            t('Heart rate'),
            t('{avg} bpm avg · {max} bpm max', { avg: activity.avgHrBpm, max: activity.maxHrBpm }),
          ] as [string, string],
        ]
      : ([] as [string, string][])),
  ]

  return (
    <>
      <h2>
        {formatDateTime(activity.startedAt)} · {formatSport(activity.sport)}
      </h2>
      {activity.source !== 'device' && (
        <p role="status">
          {t('Imported from a {kind} file. The file is kept as it was uploaded.', {
            kind: activity.source.toUpperCase(),
          })}
        </p>
      )}
      {activity.finalState === 'FAILED' && (
        <p role="status">{t('Recording ended unexpectedly; this is what was captured before it stopped.')}</p>
      )}
      {line && <TrackMap track={loaded.track} mapStyleUrl={mapStyleUrl} />}
      {!line && !indoor && <p>{t('No track: fewer than two usable GPS points.')}</p>}
      {start &&
        (hidingStart ? (
          <AddZone {...start} onUnauthorized={onUnauthorized} onDone={() => setHidingStart(false)} />
        ) : (
          <button onClick={() => setHidingStart(true)}>{t('Hide the start of this activity')}</button>
        ))}
      <dl className="metrics">
        {metrics.map(([label, value]) => (
          <div key={label}>
            <dt>{label}</dt>
            <dd>{value}</dd>
          </div>
        ))}
      </dl>
      {analysis && <Analysis analysis={analysis} sport={activity.sport} />}
      <SynapseSignals activityId={activity.clientActivityId} />
      {analysisError === 'busy' && (
        <p role="status">
          {t('The server is busy: the analysis of this activity is being prepared. Reload in a moment.')}
        </p>
      )}
      {analysisError === 'unavailable' && (
        <p role="status">{t('The analysis of this activity is not available. The numbers above are still there.')}</p>
      )}
      <DetailsForm key={activity.id} activity={activity} onUnauthorized={onUnauthorized} />
      {social && <VisibilityControl activity={activity} onUnauthorized={onUnauthorized} />}
      <p className="small">
        {t('Algorithms: {versions}', {
          versions: `${activity.metricsAlgorithmVersion}, ${activity.qualityAlgorithmVersion}`,
        })}
      </p>
      {deleteFailed && <p role="alert">{t('Could not delete this activity. Try again.')}</p>}
      <p>
        <button onClick={remove}>{t('Delete activity')}</button>
      </p>
    </>
  )
}
