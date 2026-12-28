import { currentToken } from './auth'

export interface ClientConfig {
  issuer: string
  clientId: string
  webClientId: string
  mapStyleUrl: string
  /** The version of the API contract the server speaks (TDD-0011). */
  apiVersion?: number
  /** The oldest app version the instance supports; null when there is no minimum. */
  minClientVersion?: string | null
  /** Where the operator publishes its privacy notice and its terms (http or https), when it does. */
  privacyPolicyUrl?: string | null
  termsUrl?: string | null
  /** How a person deletes their own sign-in at the identity provider (ADR-0038); null when it does not offer it. */
  identityDeletion?: { url: string; scope: string } | null
  /** Whether the instance has the social part (ADR-0036); a server that does not say has it. */
  social?: boolean
  /** The sensor consents a person can give here; a server that does not say has them all. */
  consentScopes?: string[] | null
}

export interface ActivitySummary {
  id: string
  clientActivityId: string
  sport: 'RUN' | 'RIDE' | 'WALK' | 'HIKE' | 'INDOOR'
  startedAt: string
  finalState: 'COMPLETED' | 'FAILED'
  distanceM: number
  elapsedMs: number
  movingMs: number
  pausedMs: number
  /** The time the activity was recording but the user was not moving. */
  stationaryMs: number
  averageSpeedMps: number
  paceSecPerKm: number | null
  /** `UNKNOWN` when the activity has no measured accuracy (an imported file, TDD-0008). */
  qualityGrade: 'GOOD' | 'FAIR' | 'POOR' | 'UNKNOWN'
  droppedRecords: number
  metricsAlgorithmVersion: string
  qualityAlgorithmVersion: string
  visibility: string
  avgHrBpm: number
  maxHrBpm: number
  hrSource: string
  /** The algorithm that computed the heart rate. */
  hrAlgorithmVersion: string
  /** `device` (recorded) or `gpx` (imported, TDD-0008). */
  source: string
  /** The token of a `link` activity: only the owner's own reads carry it (TDD-0018 F10). */
  shareToken?: string | null
  /** Written by the owner (TDD-0019). */
  title?: string | null
  description?: string | null
}

/** Which algorithm produced which number of the analysis (TDD-0009). */
export interface AnalysisVersions {
  splits: string
  elevation: string
  series: string
  heartRate: string
  /** The best efforts of the activity (`best-efforts-v1`, TDD-0010). */
  bestEfforts: string
}

export interface AnalysisTotals {
  distanceM: number
  elapsedMs: number
  movingMs: number
  pausedMs: number
  stationaryMs: number
}

/** The elevation of the activity; null when the activity has no altitude at all. */
export interface AnalysisElevation {
  source: string
  gainM: number
  lossM: number
  minM: number
  maxM: number
  avgM: number
  coveragePercent: number
}

/** The heart rate of the activity; null when there was no heart rate. */
export interface AnalysisHeartRate {
  minBpm: number
  avgBpm: number
  maxBpm: number
  coveragePercent: number
  dropouts: number
  artifacts: number
}

/** One best effort of an activity: the fastest window of the track of exactly this distance (TDD-0010). */
export interface BestEffort {
  distanceM: number
  /** The moving time of the effort: what a record is made of. */
  durationMs: number
  /** The wall time of the effort, the stops inside it included. */
  elapsedMs: number
  startDistanceM: number
  endDistanceM: number
  startElapsedMs: number
  endElapsedMs: number
  avgSpeedMps: number
  paceSecPerKm: number | null
}

/** One automatic split. */
export interface AnalysisSplit {
  index: number
  startDistanceM: number
  endDistanceM: number
  elapsedMs: number
  movingMs: number
  avgSpeedMps: number
  elevationGainM: number | null
  elevationLossM: number | null
  avgHrBpm: number | null
  partial: boolean
}

/** The display series: a bounded, decimated view of the track, the elevation and the heart rate. */
export interface AnalysisSeries {
  distanceM: number[]
  elevationM: (number | null)[]
  elapsedMs: number[]
  /** The recording interval of each point: a change of number is a pause. */
  segment: number[]
  heartRate: {
    elapsedMs: number[]
    bpm: number[]
    /** The stretch of samples of each point: a change of number is a dropout of the sensor. */
    segment: number[]
    /** The time at each bpm (`series-v2`): timeMs[i] is the time at fromBpm + i bpm. */
    timeAtBpm?: { fromBpm: number; timeMs: number[] }
  }
}

/** The time in each of five heart-rate zones for the maximum heart rate of the profile (`hr-zones-v1`). */
export interface HeartRateZones {
  algorithmVersion: string
  maxHrBpm: number
  zones: { zone: number; fromBpm: number; toBpm: number | null; timeMs: number }[]
}

/** Everything the analysis of one activity holds (TDD-0009). */
export interface ActivityAnalysis {
  schemaVersion: number
  algorithmVersions: AnalysisVersions
  splitLengthM: number
  totals: AnalysisTotals
  elevation: AnalysisElevation | null
  heartRate: AnalysisHeartRate | null
  splits: AnalysisSplit[]
  /** The fastest window of each target distance of the sport (TDD-0010). */
  bestEfforts: BestEffort[]
  series: AnalysisSeries
  /** Absent without a heart rate or without a maximum heart rate in the profile. */
  heartRateZones?: HeartRateZones | null
}

export interface ActivityPage {
  items: ActivitySummary[]
  nextCursor: string | null
}

/** A GeoJSON Feature; the geometry is null when the activity has no usable track (W6). */
export interface Track {
  type: 'Feature'
  properties: Record<string, unknown> | null
  /** One line per continuous recording interval: a pause ends a line instead of being bridged. */
  geometry: { type: 'MultiLineString'; coordinates: [number, number][][] } | null
}

/** What the importer read out of the file (TDD-0008). */
export interface ImportReport {
  source: string
  duplicate: boolean
  segments: number | null
  points: number | null
  ignoredExtensions: Record<string, number>
  parserVersion: string
  /** The heart-rate readings imported; null for a duplicate. */
  heartRateReadings?: number | null
}

export interface ImportResponse {
  activity: ActivitySummary
  import: ImportReport
}

export class ApiError extends Error {
  status: number
  /** The stable code the server sent (`invalid_time`, `invalid_sport`, …), when there is one. */
  code: string | null
  /** The server's message, when there is one. */
  detail: string | null
  constructor(status: number, code: string | null = null, detail: string | null = null) {
    super(detail ?? `HTTP ${status}`)
    this.status = status
    this.code = code
    this.detail = detail
  }
}

/** An authenticated request. A missing or expired token is a 401 like the server's: the UI offers sign-in again. */
async function request(
  path: string,
  method = 'GET',
  body?: BodyInit,
  contentType?: string,
): Promise<Response> {
  const token = await currentToken()
  if (!token) throw new ApiError(401)
  const headers: Record<string, string> = { Authorization: `Bearer ${token}` }
  if (contentType) headers['Content-Type'] = contentType
  const response = await fetch(path, { method, headers, body })
  if (!response.ok) throw await toApiError(response)
  return response
}

/** The error the server sent, with its code: the UI shows a different message for each. */
async function toApiError(response: Response): Promise<ApiError> {
  try {
    const body = (await response.json()) as { error?: string; message?: string }
    return new ApiError(response.status, body.error ?? null, body.message ?? null)
  } catch {
    return new ApiError(response.status)
  }
}

async function get<T>(path: string): Promise<T> {
  return (await (await request(path)).json()) as T
}

/** Removes the activity and its raw file for good (ADR-0017). */
export const deleteActivity = async (id: string) => {
  await request(`/v1/activities/${encodeURIComponent(id)}`, 'DELETE')
}

/** Removes everything Averyn holds for the user; the sign-in goes separately, see `deletion.ts`. */
export const deleteAccount = async () => {
  await request('/v1/me', 'DELETE')
}

/** Everything the user has stored, as a ZIP (TDD-0004). A plain link cannot carry the bearer token, hence a fetch. */
export const downloadExport = async () => (await request('/v1/me/export')).blob()

export function listActivities(cursor?: string): Promise<ActivityPage> {
  const query = cursor ? `?cursor=${encodeURIComponent(cursor)}` : ''
  return get<ActivityPage>(`/v1/activities${query}`)
}

export const getActivity = (id: string) => get<ActivitySummary>(`/v1/activities/${encodeURIComponent(id)}`)

export const getTrack = (id: string) => get<Track>(`/v1/activities/${encodeURIComponent(id)}/track`)

/**
 * The analysis of the activity: the automatic splits, the elevation and the series (TDD-0009). The server
 * computes it when it is missing, so the first read of an old activity can take a moment.
 */
export const getAnalysis = (id: string) =>
  get<ActivityAnalysis>(`/v1/activities/${encodeURIComponent(id)}/analysis`)

/**
 * Imports a GPX file as an activity (TDD-0008). The file is sent as it is; the server parses it, keeps it and
 * computes the numbers. The same file imported twice answers with the activity that already exists.
 */
/** What a file the user picks is: a track, an activity file of a watch, or an archive of them (TDD-0013). */
export type ImportKind = 'gpx' | 'fit' | 'zip'

const IMPORT_TYPES: Record<ImportKind, string> = {
  gpx: 'application/gpx+xml',
  fit: 'application/vnd.ant.fit',
  zip: 'application/zip',
}

/** Uploads a GPX or a FIT file. The sport is required for GPX; a FIT file declares its own, so it is optional. */
export const importFile = async (file: File, kind: 'gpx' | 'fit', sport: string | null): Promise<ImportResponse> => {
  const query = sport ? `?sport=${encodeURIComponent(sport)}` : ''
  const response = await request(`/v1/imports/${kind}${query}`, 'POST', file, IMPORT_TYPES[kind])
  return (await response.json()) as ImportResponse
}

/** What happened to one file of an archive. */
export interface ArchiveEntry {
  name: string
  status: 'created' | 'duplicate' | 'refused' | 'skipped'
  activityId: string | null
  code: string | null
  message: string | null
}

export interface ArchiveReport {
  created: number
  duplicates: number
  refused: number
  skipped: number
  ignoredFiles: number
  entries: ArchiveEntry[]
}

/** Uploads a ZIP archive; `sport` is only for the files that do not say one. */
export const importArchive = async (file: File, sport: string | null): Promise<ArchiveReport> => {
  const query = sport ? `?sport=${encodeURIComponent(sport)}` : ''
  const response = await request(`/v1/imports/archive${query}`, 'POST', file, IMPORT_TYPES.zip)
  return (await response.json()) as ArchiveReport
}

export interface ConsentGrant {
  scope: string
  grantedAt: string
  revokedAt: string | null
}

/** The user's consent grants (ADR-0021). */
export const getConsents = () => get<ConsentGrant[]>('/v1/consents')

/** Revoke a consent scope (ADR-0021). */
export const revokeConsent = (scope: string) =>
  request(`/v1/consents/${encodeURIComponent(scope)}`, 'DELETE')

/** Grant a consent scope (ADR-0021): without it the device never records the data it covers. */
export const grantConsent = (scope: string) =>
  request(`/v1/consents/${encodeURIComponent(scope)}`, 'POST')

/** The settings every client of the account shares (TDD-0012). */
export interface UserProfile {
  units: 'metric' | 'imperial'
  maxHrBpm: number | null
}

export const getProfile = () => get<UserProfile>('/v1/profile')

/** Replaces the profile; the server answers with the stored one. A 422 means it was not valid. */
export const putProfile = async (profile: UserProfile): Promise<UserProfile> =>
  (await (await request('/v1/profile', 'PUT', JSON.stringify(profile), 'application/json')).json()) as UserProfile

/** The fastest effort of a distance, and the activity that holds it (TDD-0010). */
export interface PersonalRecord {
  activityId: string
  /** When it was made: the start of the activity. */
  achievedAt: string
  durationMs: number
  elapsedMs: number
  avgSpeedMps: number
  paceSecPerKm: number | null
  /** `device` (recorded) or `gpx` (imported). */
  source: string
  /** `UNKNOWN` when the accuracy of the activity was never measured. */
  qualityGrade: string
}

/** One target distance of a sport, with the record of it when there is one. */
export interface RecordTarget {
  distanceM: number
  record: PersonalRecord | null
}

/** The records of one sport. */
export interface SportRecords {
  sport: string
  targets: RecordTarget[]
}

/** The personal records of the account. */
export interface PersonalRecords {
  /** The version of the algorithm that produced the numbers. */
  algorithmVersion: string
  /** The activities that have no analysis yet: the records can be incomplete. */
  pendingActivities: number
  sports: SportRecords[]
}

/** The personal records of the account (TDD-0010). */
export const getRecords = () => get<PersonalRecords>('/v1/me/records')

/**
 * What a Synapse band recorded during an activity (ADR-0030). The contract of
 * `GET /v1/activities/{id}/synapse`; every number is imported data, shown as "via Synapse".
 */
export interface SynapseGap {
  tMs: number
  durMs: number
  reason: 'lost_frames' | 'device_dropped' | 'restart' | 'reconnect'
  count: number
}

export interface SynapseFeatures {
  frames: number
  lostFrames: number
  unknownVersionFrames: number
  statusRecords: number
  elapsedMs: number[]
  heartRateBpm: (number | null)[]
  ppgQuality: (number | null)[]
  motionArtifact: (number | null)[]
  motionLevel: (number | null)[]
  batteryPercent: (number | null)[]
  stress: (string | null)[]
  rrLastMs: (number | null)[]
  rmssdMs: (number | null)[]
  sdnnMs: (number | null)[]
  gaps: SynapseGap[]
}

export interface SynapseChannel {
  name: string
  unit: string
}

export interface SynapseRawStream {
  stream: string
  rateHz: number
  channels: SynapseChannel[]
  frames: number
  values: number
  lostFrames: number
  deviceDropped: number
  restarts: number
  outOfOrder: number
  startMs: number
  endMs: number
  gaps: SynapseGap[]
  modelPowerFrames: number
}

export interface SynapseSummary {
  clientActivityId: string
  source: string
  seriesVersion: string
  features: SynapseFeatures | null
  raw: { durationMs: number; streams: SynapseRawStream[]; invalidFrames: Record<string, number> } | null
}

/** A run of the stream with no hole in it: min and max of every bucket, `[channel][bucket]`, in the channel's unit. */
export interface SynapseSegment {
  t0Ms: number
  bucketMs: number
  bucketSamples: number
  min: (number | null)[][]
  max: (number | null)[][]
}

export interface SynapseWindow {
  stream: string
  fromMs: number
  toMs: number
  channels: SynapseChannel[]
  segments: SynapseSegment[]
  gaps: SynapseGap[]
}

/** What the band recorded, or null when nothing was stored (or the consent for it is not given). */
export const getSynapse = async (id: string): Promise<SynapseSummary | null> => {
  try {
    const summary = await get<SynapseSummary>(`/v1/activities/${encodeURIComponent(id)}/synapse`)
    return summary.features === null && summary.raw === null ? null : summary
  } catch (e) {
    if (e instanceof ApiError && e.status === 404) return null
    throw e
  }
}

/** A window of one raw signal, between two instants (milliseconds since the recording began). */
export const getSynapseWindow = (id: string, stream: string, fromMs: number, toMs: number, maxPoints: number) =>
  get<SynapseWindow>(
    `/v1/activities/${encodeURIComponent(id)}/synapse/raw/${encodeURIComponent(stream)}` +
      `?from=${Math.round(fromMs)}&to=${Math.round(toMs)}&maxPoints=${maxPoints}`,
  )

// ---- social (TDD-0018, slice S1) ----

export type Visibility = 'private' | 'followers' | 'public' | 'link'

/** The public side of the account: what the owner edits. `id` and `hasAvatar` are output only. */
export interface SocialProfile {
  handle: string | null
  displayName: string | null
  bio: string | null
  sport: string | null
  profilePrivate: boolean
  defaultVisibility: 'private' | 'followers' | 'public'
  ageConfirmed: boolean
  hasAvatar: boolean
  id: string | null
}

export type Relation = 'self' | 'none' | 'requested' | 'following' | 'blocked'

export interface UserRef {
  id: string
  handle: string | null
  displayName: string | null
  hasAvatar: boolean
}

export interface UserCard extends UserRef {
  bio: string | null
  sport: string | null
  relation: Relation
  /** The profile is private and the viewer sees only the name. */
  restricted: boolean
}

/** An activity as a non-owner sees it: no heart rate, no series. */
export interface PublicActivity {
  id: string
  ownerId: string
  sport: ActivitySummary['sport']
  startedAt: string
  distanceM: number
  elapsedMs: number
  movingMs: number
  averageSpeedMps: number
  paceSecPerKm: number | null
  title?: string | null
  description?: string | null
}

export interface FeedItem {
  activity: PublicActivity
  owner: UserRef
  /** The route drawing: `[longitude, latitude]` pairs line by line, privacy zones already cut out. */
  line?: number[][][]
}

export const getFeed = (cursor?: string) =>
  get<{ items: FeedItem[]; nextCursor: string | null }>(`/v1/feed?limit=20${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ''}`)

export interface ActivityDetails {
  title: string | null
  description: string | null
}

export const putDetails = async (id: string, details: ActivityDetails): Promise<ActivityDetails> =>
  (await (
    await request(`/v1/activities/${encodeURIComponent(id)}/details`, 'PUT', JSON.stringify(details), 'application/json')
  ).json()) as ActivityDetails

export const getPublicProfile = () => get<SocialProfile>('/v1/me/public-profile')

export const putPublicProfile = async (profile: SocialProfile): Promise<SocialProfile> =>
  (await (await request('/v1/me/public-profile', 'PUT', JSON.stringify(profile), 'application/json')).json()) as SocialProfile

/** A circle the user does not want to show (TDD-0016). The whole list is replaced on every save. */
export interface PrivacyZone {
  latitude: number
  longitude: number
  radiusM: number
  label?: string | null
}

export const getPrivacyZones = async (): Promise<PrivacyZone[]> =>
  (await get<{ zones: PrivacyZone[] }>('/v1/privacy-zones')).zones

/** Replaces the zones; the server answers with the stored list. A 422 means it was not valid. */
export const putPrivacyZones = async (zones: PrivacyZone[]): Promise<PrivacyZone[]> =>
  (
    (await (await request('/v1/privacy-zones', 'PUT', JSON.stringify({ zones }), 'application/json')).json()) as {
      zones: PrivacyZone[]
    }
  ).zones

/** False when the account has no zone, and also when that cannot be read: the warning is then the safe side. */
export const hasPrivacyZone = async (): Promise<boolean> => {
  try {
    return (await get<{ zones: unknown[] }>('/v1/privacy-zones')).zones.length > 0
  } catch {
    return false
  }
}

export const uploadAvatar = async (file: Blob): Promise<SocialProfile> =>
  (await (await request('/v1/me/avatar', 'PUT', file, 'application/octet-stream')).json()) as SocialProfile

export const deleteAvatar = async () => {
  await request('/v1/me/avatar', 'DELETE')
}

/** The avatar needs the bearer token, so it is fetched and shown through a `blob:` URL (the CSP allows it). */
export const getAvatarUrl = async (userId: string): Promise<string> =>
  URL.createObjectURL(await (await request(`/v1/users/${encodeURIComponent(userId)}/avatar`)).blob())

export const getUserCard = (id: string) => get<UserCard>(`/v1/users/${encodeURIComponent(id)}`)

export const getUserByHandle = (handle: string) => get<UserCard>(`/v1/users/by-handle/${encodeURIComponent(handle)}`)

export const getUserActivities = (id: string, cursor?: string) =>
  get<{ items: PublicActivity[]; nextCursor: string | null }>(
    `/v1/users/${encodeURIComponent(id)}/activities${cursor ? `?cursor=${encodeURIComponent(cursor)}` : ''}`,
  )

export const follow = async (id: string): Promise<Relation> =>
  ((await (await request(`/v1/users/${encodeURIComponent(id)}/follow`, 'POST')).json()) as { relation: Relation }).relation

export const unfollow = async (id: string) => {
  await request(`/v1/users/${encodeURIComponent(id)}/follow`, 'DELETE')
}

export const getFollowRequests = () => get<{ count: number; items: UserRef[] }>('/v1/me/follow-requests')

export const answerFollowRequest = async (id: string, accept: boolean) => {
  await request(`/v1/me/follow-requests/${encodeURIComponent(id)}/${accept ? 'accept' : 'decline'}`, 'POST')
}

export const removeFollower = async (id: string) => {
  await request(`/v1/me/followers/${encodeURIComponent(id)}`, 'DELETE')
}

export const getFollowers = (id: string) => get<UserRef[]>(`/v1/users/${encodeURIComponent(id)}/followers`)

export const getFollowing = (id: string) => get<UserRef[]>(`/v1/users/${encodeURIComponent(id)}/following`)

export const getBlocks = () => get<UserRef[]>('/v1/me/blocks')

export const blockUser = async (id: string) => {
  await request(`/v1/me/blocks/${encodeURIComponent(id)}`, 'PUT')
}

export const unblockUser = async (id: string) => {
  await request(`/v1/me/blocks/${encodeURIComponent(id)}`, 'DELETE')
}

export const setVisibility = async (id: string, visibility: Visibility): Promise<{ visibility: Visibility; shareToken: string | null }> =>
  (await (
    await request(`/v1/activities/${encodeURIComponent(id)}/visibility`, 'PUT', JSON.stringify({ visibility }), 'application/json')
  ).json()) as { visibility: Visibility; shareToken: string | null }

/** The page behind a share link: no sign-in, so a plain fetch (the server limits it per address). */
async function sharedGet(path: string): Promise<Response> {
  const response = await fetch(path)
  if (!response.ok) throw new ApiError(response.status)
  return response
}

export const getShared = async (token: string) =>
  (await (await sharedGet(`/v1/shared/${encodeURIComponent(token)}`)).json()) as PublicActivity

export const getSharedTrack = async (token: string) =>
  (await (await sharedGet(`/v1/shared/${encodeURIComponent(token)}/track`)).json()) as Track

export const REPORT_REASONS = ['spam', 'abuse', 'impersonation', 'privacy', 'minor', 'illegal', 'other'] as const
export type ReportReason = (typeof REPORT_REASONS)[number]

export const getUserActivity = (userId: string, activityId: string) =>
  get<PublicActivity>(`/v1/users/${encodeURIComponent(userId)}/activities/${encodeURIComponent(activityId)}`)

export const getUserTrack = (userId: string, activityId: string) =>
  get<Track>(`/v1/users/${encodeURIComponent(userId)}/activities/${encodeURIComponent(activityId)}/track`)

export const report = async (targetUserId: string, reason: ReportReason, note: string, targetActivityId?: string) => {
  await request(
    '/v1/reports',
    'POST',
    JSON.stringify({ targetUserId, targetActivityId: targetActivityId ?? null, reason, note: note.trim() === '' ? null : note.trim() }),
    'application/json',
  )
}
