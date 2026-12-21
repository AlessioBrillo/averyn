// The rules of a privacy zone as the form checks them. The server checks them again (TDD-0016).

import type { PrivacyZone } from './api'

export const MAX_ZONES = 10
export const MIN_RADIUS_M = 50
export const MAX_RADIUS_M = 2000
export const MAX_LABEL_LENGTH = 40
export const DEFAULT_RADIUS_M = 200

/** Why [zone] cannot be added to [zones], or null when it can. */
export function zoneProblem(zones: PrivacyZone[], zone: PrivacyZone): 'full' | 'radius' | 'label' | 'place' | null {
  if (zones.length >= MAX_ZONES) return 'full'
  if (!Number.isInteger(zone.radiusM) || zone.radiusM < MIN_RADIUS_M || zone.radiusM > MAX_RADIUS_M) return 'radius'
  if ((zone.label?.length ?? 0) > MAX_LABEL_LENGTH) return 'label'
  if (!(Math.abs(zone.latitude) <= 90) || !(Math.abs(zone.longitude) <= 180)) return 'place'
  return null
}

/** The first valid `[longitude, latitude]` point of a track: where "hide the start" centres a zone. */
export function trackStart(lines: [number, number][][] | undefined | null): { latitude: number; longitude: number } | null {
  for (const line of lines ?? []) {
    for (const [longitude, latitude] of line) {
      if (Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180) return { latitude, longitude }
    }
  }
  return null
}
