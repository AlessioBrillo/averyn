// Progress (S45): the totals of the history by week and by month, and the active days. The same rules as `Progress.kt`
// on the phones: a week starts on Monday, and the boundaries are those of the user's time zone (the browser's).

import { listActivities } from './api'
import type { ActivityPage, ActivitySummary } from './api'

export type Period = 'week' | 'month'

export interface PeriodTotals {
  /** Local midnight of the Monday, or of the first day of the month. */
  start: Date
  activities: number
  distanceM: number
  movingMs: number
}

type Counted = Pick<ActivitySummary, 'startedAt' | 'distanceM' | 'movingMs'>

export function periodStart(at: Date, period: Period): Date {
  return period === 'month'
    ? new Date(at.getFullYear(), at.getMonth(), 1)
    : new Date(at.getFullYear(), at.getMonth(), at.getDate() - ((at.getDay() + 6) % 7))
}

/** The last `count` periods up to the one of `now`, the oldest first; a period with no activity is there with zeros. */
export function recentPeriods(items: Counted[], period: Period, now: Date, count = 8): PeriodTotals[] {
  const current = periodStart(now, period)
  const periods = Array.from({ length: count }, (_, i): PeriodTotals => {
    const back = count - 1 - i
    const start =
      period === 'month'
        ? new Date(current.getFullYear(), current.getMonth() - back, 1)
        : new Date(current.getFullYear(), current.getMonth(), current.getDate() - 7 * back)
    return { start, activities: 0, distanceM: 0, movingMs: 0 }
  })
  const byStart = new Map(periods.map((p) => [p.start.getTime(), p]))
  for (const item of items) {
    const totals = byStart.get(periodStart(new Date(item.startedAt), period).getTime())
    if (!totals) continue
    totals.activities += 1
    totals.distanceM += item.distanceM
    totals.movingMs += item.movingMs
  }
  return periods
}

/** The days of `month` with at least one activity, as days of the month. */
export function activeDays(items: Counted[], month: Date): Set<number> {
  return new Set(
    items
      .map((item) => new Date(item.startedAt))
      .filter((d) => d.getFullYear() === month.getFullYear() && d.getMonth() === month.getMonth())
      .map((d) => d.getDate()),
  )
}

/** The days of a month in rows of seven, Monday first; null where the row belongs to another month. */
export function monthWeeks(month: Date): (number | null)[][] {
  const before = (new Date(month.getFullYear(), month.getMonth(), 1).getDay() + 6) % 7
  const length = new Date(month.getFullYear(), month.getMonth() + 1, 0).getDate()
  return Array.from({ length: Math.ceil((before + length) / 7) }, (_, week) =>
    Array.from({ length: 7 }, (_, day) => {
      const n = week * 7 + day - before + 1
      return n >= 1 && n <= length ? n : null
    }),
  )
}

/** How many activities were recorded, imported, and hold a heart rate: the "what is stored" lines of the account. */
export function storedCounts(items: Pick<ActivitySummary, 'source' | 'avgHrBpm'>[]) {
  const recorded = items.filter((item) => item.source === 'device').length
  return {
    recorded,
    imported: items.length - recorded,
    heartRate: items.filter((item) => item.avgHrBpm > 0).length,
  }
}

/** 200 pages of 50, as on the phones: past it the caller says that there is more. */
const MAX_PAGES = 200

/** Every activity of the account: the first page alone would make the totals too small. */
export async function allActivities(
  read: (cursor?: string) => Promise<ActivityPage> = listActivities,
): Promise<{ items: ActivitySummary[]; complete: boolean }> {
  const items: ActivitySummary[] = []
  let cursor: string | undefined
  for (let page = 0; page < MAX_PAGES; page++) {
    const { items: more, nextCursor } = await read(cursor)
    items.push(...more)
    if (nextCursor === null) return { items, complete: true }
    cursor = nextCursor
  }
  return { items, complete: false }
}
