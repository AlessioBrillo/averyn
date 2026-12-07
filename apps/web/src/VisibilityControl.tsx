import { useState } from 'react'
import type { ActivitySummary, Visibility } from './api'
import { ApiError, hasPrivacyZone, setVisibility } from './api'
import { t } from './i18n'
import { shareUrl, visibilityWarning } from './social'

/**
 * Who can see this activity. Going `public` or `link` asks first, in plain words, what the other person sees
 * (TDD-0018 R11): the summary and the track with your privacy zones cut out, never heart rate.
 */
export function VisibilityControl({
  activity,
  onUnauthorized,
}: {
  activity: ActivitySummary
  onUnauthorized: () => void
}) {
  const [visibility, setVisibilityState] = useState(activity.visibility as Visibility)
  const [token, setToken] = useState(activity.shareToken ?? null)
  const [message, setMessage] = useState<string | null>(null)

  async function change(next: Visibility) {
    const warning = visibilityWarning(next)
    const question =
      warning === 'public'
        ? t(
            'Anyone signed in to this server will be able to see this activity: date, distance, time and pace, and the route with your privacy zones cut out. Never your heart rate. Continue?',
          )
        : warning === 'link'
          ? t(
              'Anyone who has the link will be able to see this activity without signing in: date, distance, time and pace, and the route with your privacy zones cut out. Never your heart rate. Changing the setting later stops the link. Continue?',
            )
          : null
    // Without a zone nothing is cut, so say it before the route goes to anyone else.
    const exposed =
      next !== 'private' && !(await hasPrivacyZone())
        ? t("You have no private zone: the start and the end of this route will be visible, which can show where you live.")
        : null
    const text = [exposed, question ?? (exposed ? t('Continue?') : null)].filter(Boolean).join('\n\n')
    if (text && !window.confirm(text)) return
    setMessage(null)
    try {
      const result = await setVisibility(activity.id, next)
      setVisibilityState(result.visibility)
      setToken(result.shareToken)
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) onUnauthorized()
      else if (e instanceof ApiError && e.status === 403) setMessage(t('Confirm in your public profile that you are 16 or older, then try again.'))
      else setMessage(t('Could not change who can see this activity. Try again.'))
    }
  }

  return (
    <section>
      <h3>{t('Who can see this')}</h3>
      <select value={visibility} onChange={(e) => void change(e.target.value as Visibility)}>
        <option value="private">{t('Only me')}</option>
        <option value="followers">{t('My followers')}</option>
        <option value="public">{t('Anyone signed in')}</option>
        <option value="link">{t('Anyone with the link')}</option>
      </select>
      {visibility === 'link' && token && (
        <p className="small">
          {t('Link:')} <code>{shareUrl(window.location.origin, token)}</code>{' '}
          <button onClick={() => void navigator.clipboard?.writeText(shareUrl(window.location.origin, token))}>
            {t('Copy')}
          </button>
        </p>
      )}
      {message && <p role="alert">{message}</p>}
    </section>
  )
}
