import { useState } from 'react'
import type { ReportReason } from './api'
import { ApiError, REPORT_REASONS, report } from './api'
import { t } from './i18n'

const MAX_NOTE = 500

function reasonLabel(r: ReportReason): string {
  switch (r) {
    case 'spam':
      return t('Spam')
    case 'abuse':
      return t('Abuse or harassment')
    case 'impersonation':
      return t('Impersonation')
    case 'privacy':
      return t('Shows private information')
    case 'minor':
      return t('A child or someone under 16')
    case 'illegal':
      return t('Illegal content')
    default:
      return t('Other')
  }
}

/** Report a person, or one of their activities (TDD-0018 F12): a reason from a closed list and an optional note. */
export function ReportForm({
  userId,
  activityId,
  onDone,
  onUnauthorized,
}: {
  userId: string
  activityId?: string
  onDone: () => void
  onUnauthorized: () => void
}) {
  const [reason, setReason] = useState<ReportReason>('spam')
  const [note, setNote] = useState('')
  const [message, setMessage] = useState<string | null>(null)
  const [sent, setSent] = useState(false)

  async function send() {
    setMessage(null)
    try {
      await report(userId, reason, note, activityId)
      setSent(true)
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) onUnauthorized()
      else if (e instanceof ApiError && e.status === 403) setMessage(t('Confirm in your public profile that you are 16 or older, then try again.'))
      else if (e instanceof ApiError && e.status === 429) setMessage(t('You have too many open reports. Try again later.'))
      else setMessage(t('Could not send the report. Try again.'))
    }
  }

  if (sent)
    return (
      <p role="status">
        {t('Report sent. Thank you.')} <button onClick={onDone}>{t('Close')}</button>
      </p>
    )
  return (
    <fieldset>
      <legend>{activityId ? t('Report this activity') : t('Report this person')}</legend>
      <p>
        <select value={reason} onChange={(e) => setReason(e.target.value as ReportReason)}>
          {REPORT_REASONS.map((r) => (
            <option key={r} value={r}>
              {reasonLabel(r)}
            </option>
          ))}
        </select>
      </p>
      <p>
        <label>
          {t('Note (optional)')}{' '}
          <textarea value={note} maxLength={MAX_NOTE} onChange={(e) => setNote(e.target.value)} />
        </label>
      </p>
      {message && <p role="alert">{message}</p>}
      <button onClick={() => void send()}>{t('Send report')}</button> <button onClick={onDone}>{t('Cancel')}</button>
    </fieldset>
  )
}
