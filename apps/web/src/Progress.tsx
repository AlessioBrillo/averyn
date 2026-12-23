import { useEffect, useState } from 'react'
import { ApiError } from './api'
import type { ActivitySummary } from './api'
import { formatDistance, formatDuration } from './format'
import { getLang, t } from './i18n'
import { activeDays, allActivities, monthWeeks, recentPeriods } from './progressRules'
import type { Period, PeriodTotals } from './progressRules'

/** The Progress page (TDD-0015 U5): the totals by week or month and the active days, computed here from the list. */
export function Progress({ onUnauthorized }: { /** Must be stable (useCallback). */ onUnauthorized: () => void }) {
  const [history, setHistory] = useState<{ items: ActivitySummary[]; complete: boolean } | null>(null)
  const [failed, setFailed] = useState(false)
  const [now] = useState(() => new Date())

  useEffect(() => {
    let current = true
    allActivities().then(
      (value) => current && setHistory(value),
      (e: unknown) => {
        if (!current) return
        if (e instanceof ApiError && e.status === 401) onUnauthorized()
        else setFailed(true)
      },
    )
    return () => {
      current = false
    }
  }, [onUnauthorized])

  if (failed) return <p role="alert">{t('Could not load your activities.')}</p>
  if (!history) return <p>{t('Loading…')}</p>
  return <ProgressView items={history.items} complete={history.complete} now={now} />
}

/** The page itself, without the fetching. */
export function ProgressView({ items, complete, now }: { items: ActivitySummary[]; complete: boolean; now: Date }) {
  const [period, setPeriod] = useState<Period>('week')
  const periods = recentPeriods(items, period, now)
  const latest = periods[periods.length - 1]
  const label = (p: PeriodTotals) =>
    p.start.toLocaleDateString(
      getLang(),
      period === 'week' ? { day: 'numeric', month: 'short' } : { month: 'short', year: 'numeric' },
    )

  return (
    <>
      <h2>{t('Progress')}</h2>
      <p>
        <button aria-pressed={period === 'week'} onClick={() => setPeriod('week')}>
          {t('Weeks')}
        </button>{' '}
        <button aria-pressed={period === 'month'} onClick={() => setPeriod('month')}>
          {t('Months')}
        </button>
      </p>
      {!complete && <p role="status">{t('Only your most recent activities are counted here.')}</p>}
      <dl className="metrics">
        <div>
          <dt>{period === 'week' ? t('This week') : t('This month')}</dt>
          <dd>{formatDistance(latest.distanceM)}</dd>
        </div>
        <div>
          <dt>{t('Moving time')}</dt>
          <dd>{formatDuration(latest.movingMs)}</dd>
        </div>
        <div>
          <dt>{t('Activities')}</dt>
          <dd>{latest.activities}</dd>
        </div>
      </dl>
      <Bars periods={periods} label={label} />
      <div className="table-scroll">
        <table>
          <caption className="visually-hidden">{t('Totals by period')}</caption>
          <thead>
            <tr>
              <th scope="col">{period === 'week' ? t('Week from') : t('Month')}</th>
              <th scope="col">{t('Distance')}</th>
              <th scope="col">{t('Moving time')}</th>
              <th scope="col">{t('Activities')}</th>
            </tr>
          </thead>
          <tbody>
            {[...periods].reverse().map((p) => (
              <tr key={p.start.getTime()}>
                <th scope="row">{label(p)}</th>
                <td>{formatDistance(p.distanceM)}</td>
                <td>{formatDuration(p.movingMs)}</td>
                <td>{p.activities}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <ActiveDays items={items} now={now} />
    </>
  )
}

const BAR_AREA = 140
const SLOT = 80
const BAR = 24

/** One bar per period, from zero. Hidden from screen readers: the table under it holds every number. */
function Bars({ periods, label }: { periods: PeriodTotals[]; label: (p: PeriodTotals) => string }) {
  const highest = Math.max(...periods.map((p) => p.distanceM))
  const width = SLOT * periods.length
  return (
    <svg className="bars" viewBox={`0 0 ${width} ${BAR_AREA + 24}`} aria-hidden="true">
      {periods.map((p, i) => {
        const height = highest > 0 && p.distanceM > 0 ? Math.max((p.distanceM / highest) * BAR_AREA, 2) : 0
        const r = Math.min(4, height)
        const left = i * SLOT + (SLOT - BAR) / 2
        return (
          <g key={p.start.getTime()}>
            <title>{`${label(p)}: ${formatDistance(p.distanceM)}`}</title>
            {/* The whole column answers the pointer, not only the bar. */}
            <rect x={i * SLOT} y={0} width={SLOT} height={BAR_AREA} fill="transparent" />
            {height > 0 && (
              <path
                className="bar"
                d={`M${left},${BAR_AREA}v${r - height}q0,${-r} ${r},${-r}h${BAR - 2 * r}q${r},0 ${r},${r}v${height - r}z`}
              />
            )}
            <text x={i * SLOT + SLOT / 2} y={BAR_AREA + 18} textAnchor="middle">
              {label(p)}
            </text>
          </g>
        )
      })}
      <line x1={0} y1={BAR_AREA} x2={width} y2={BAR_AREA} />
    </svg>
  )
}

function ActiveDays({ items, now }: { items: ActivitySummary[]; now: Date }) {
  const [monthsBack, setMonthsBack] = useState(0)
  const month = new Date(now.getFullYear(), now.getMonth() - monthsBack, 1)
  const active = activeDays(items, month)
  const title = month.toLocaleDateString(getLang(), { month: 'long', year: 'numeric' })
  // 2024-01-01 was a Monday.
  const weekday = (day: number, style: 'long' | 'narrow') =>
    new Date(2024, 0, 1 + day).toLocaleDateString(getLang(), { weekday: style })
  return (
    <section>
      <h3>{t('Active days')}</h3>
      <p>
        <button aria-label={t('Previous month')} onClick={() => setMonthsBack((n) => n + 1)}>
          ‹
        </button>{' '}
        <span role="status">{title}</span>{' '}
        <button aria-label={t('Next month')} disabled={monthsBack === 0} onClick={() => setMonthsBack((n) => n - 1)}>
          ›
        </button>
      </p>
      <table className="calendar">
        <caption className="visually-hidden">{t('Active days')}</caption>
        <thead>
          <tr>
            {[0, 1, 2, 3, 4, 5, 6].map((day) => (
              <th key={day} scope="col" aria-label={weekday(day, 'long')}>
                {weekday(day, 'narrow')}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {monthWeeks(month).map((week, i) => (
            <tr key={i}>
              {week.map((day, j) => (
                <td key={j}>
                  {day !== null && active.has(day) ? (
                    <strong>
                      {day}
                      <span className="visually-hidden"> {t('active')}</span>
                    </strong>
                  ) : (
                    day
                  )}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </section>
  )
}
