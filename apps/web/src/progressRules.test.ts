import { createElement } from 'react'
import { renderToString } from 'react-dom/server'
import { describe, expect, test } from 'vitest'
import type { ActivitySummary } from './api'
import { ProgressView } from './Progress'
import { activeDays, allActivities, monthWeeks, recentPeriods, storedCounts } from './progressRules'

// Local times on purpose: the boundaries are those of the reader, whatever zone the tests run in.
const at = (y: number, m: number, d: number, h = 12, min = 0) =>
  ({
    startedAt: new Date(y, m - 1, d, h, min).toISOString(),
    distanceM: 5000,
    movingMs: 1_500_000,
  }) as ActivitySummary

const day = (d: Date) => [d.getFullYear(), d.getMonth() + 1, d.getDate()]

describe('progress', () => {
  test('a week starts on Monday and the late Sunday run belongs to it', () => {
    const items = [at(2026, 10, 26, 6), at(2026, 11, 1, 23, 30), at(2026, 11, 2, 0, 10)]
    const weeks = recentPeriods(items, 'week', new Date(2026, 10, 4), 2)
    expect(weeks.map((w) => day(w.start))).toEqual([
      [2026, 10, 26],
      [2026, 11, 2],
    ])
    expect(weeks.map((w) => w.activities)).toEqual([2, 1])
    expect(weeks[0].distanceM).toBe(10_000)
    expect(weeks[0].movingMs).toBe(3_000_000)
  })

  test('the empty periods stay, and what is older is not counted', () => {
    const items = [at(2026, 1, 6), at(2025, 12, 23), at(2024, 1, 1)]
    const weeks = recentPeriods(items, 'week', new Date(2026, 0, 8), 3)
    expect(weeks.map((w) => day(w.start))).toEqual([
      [2025, 12, 22],
      [2025, 12, 29],
      [2026, 1, 5],
    ])
    expect(weeks.map((w) => w.activities)).toEqual([1, 0, 1])
    const months = recentPeriods(items, 'month', new Date(2026, 0, 31))
    expect(months).toHaveLength(8)
    expect(day(months[0].start)).toEqual([2025, 6, 1])
    expect(day(months[7].start)).toEqual([2026, 1, 1])
  })

  test('the calendar marks the local days of one month', () => {
    const items = [at(2026, 10, 31, 23, 30), at(2026, 11, 1, 0, 10), at(2025, 11, 9)]
    expect([...activeDays(items, new Date(2026, 10, 1))]).toEqual([1])
  })

  test('a month starts under its weekday and every row has seven days', () => {
    // November 2026 starts on a Sunday and has 30 days: six rows.
    const weeks = monthWeeks(new Date(2026, 10, 1))
    expect(weeks).toHaveLength(6)
    expect(weeks.every((w) => w.length === 7)).toBe(true)
    expect(weeks[0]).toEqual([null, null, null, null, null, null, 1])
    expect(weeks.flat().filter((d) => d !== null)).toHaveLength(30)
  })

  test('what is stored counts the imports apart', () => {
    expect(
      storedCounts([
        { source: 'device', avgHrBpm: 140 },
        { source: 'fit', avgHrBpm: 0 },
        { source: 'gpx', avgHrBpm: 120 },
      ]),
    ).toEqual({ recorded: 1, imported: 2, heartRate: 2 })
  })

  test('every page is read', async () => {
    const cursors: (string | undefined)[] = []
    const { items, complete } = await allActivities((cursor) => {
      cursors.push(cursor)
      return Promise.resolve({ items: [at(2026, 1, 1)], nextCursor: cursor ? null : 'next' })
    })
    expect(cursors).toEqual([undefined, 'next'])
    expect(items).toHaveLength(2)
    expect(complete).toBe(true)
  })

  test('the page shows the numbers as text, also with no activity', () => {
    const view = (items: ActivitySummary[]) =>
      renderToString(createElement(ProgressView, { items, complete: true, now: new Date(2026, 0, 8) }))
    expect(view([at(2026, 1, 6)])).toContain('5.00 km')
    expect(view([at(2026, 1, 6)])).toContain('class="bar"')
    expect(view([])).not.toContain('class="bar"')
  })
})
