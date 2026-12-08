// The pure parts of the feed (TDD-0019).
import { formatSport } from './format'
import { t } from './i18n'

export function dayPart(hour: number): string {
  if (hour >= 5 && hour < 12) return t('Morning')
  if (hour >= 12 && hour < 18) return t('Afternoon')
  if (hour >= 18 && hour < 22) return t('Evening')
  return t('Night')
}

/** The title shown when the owner wrote none (F6): built in the viewer's language and time zone, never stored. */
export function defaultTitle(sport: string, startedAt: string): string {
  const name = formatSport(sport)
  return `${name.charAt(0).toUpperCase()}${name.slice(1)} · ${dayPart(new Date(startedAt).getHours())}`
}

/** SVG path of the route drawing inside `width` x `height`, one `M` per line so a hidden stretch stays a gap. */
export function drawingPath(lines: number[][][], width: number, height: number): string {
  const points = lines.flat()
  if (points.length < 2) return ''
  // A degree of longitude shrinks with the latitude.
  const k = Math.cos((points[0][1] * Math.PI) / 180)
  const xs = points.map((p) => p[0] * k)
  const ys = points.map((p) => p[1])
  const minX = Math.min(...xs)
  const maxY = Math.max(...ys)
  const w = Math.max(...xs) - minX
  const h = maxY - Math.min(...ys)
  const scale = Math.min(w > 0 ? width / w : Infinity, h > 0 ? height / h : Infinity)
  if (!Number.isFinite(scale)) return ''
  const left = (width - w * scale) / 2
  const top = (height - h * scale) / 2
  const at = ([lon, lat]: number[]) =>
    `${(left + (lon * k - minX) * scale).toFixed(1)} ${(top + (maxY - lat) * scale).toFixed(1)}`
  return lines.map((line) => `M${line.map(at).join('L')}`).join('')
}
