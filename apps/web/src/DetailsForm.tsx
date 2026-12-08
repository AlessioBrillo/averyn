import { useState } from 'react'
import { ApiError, putDetails } from './api'
import type { ActivitySummary } from './api'
import { t } from './i18n'

/** Title and description of an own activity: plain text, they follow its visibility (TDD-0019 F5). */
export function DetailsForm({ activity, onUnauthorized }: { activity: ActivitySummary; onUnauthorized: () => void }) {
  const [title, setTitle] = useState(activity.title ?? '')
  const [description, setDescription] = useState(activity.description ?? '')
  const [message, setMessage] = useState<string | null>(null)

  async function save() {
    setMessage(null)
    try {
      const saved = await putDetails(activity.id, { title, description })
      setTitle(saved.title ?? '')
      setDescription(saved.description ?? '')
      setMessage(t('Saved.'))
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) onUnauthorized()
      else if (e instanceof ApiError && e.status === 403) setMessage(t('Confirm in your public profile that you are 16 or older, then try again.'))
      else setMessage(t('Could not save. Try again.'))
    }
  }

  return (
    <section>
      <h3>{t('Title and description')}</h3>
      <p>
        <label>
          {t('Title')} <input value={title} maxLength={80} onChange={(e) => setTitle(e.target.value)} />
        </label>
      </p>
      <p>
        <label>
          {t('Description')}{' '}
          <textarea value={description} maxLength={1000} rows={3} onChange={(e) => setDescription(e.target.value)} />
        </label>
      </p>
      <button onClick={() => void save()}>{t('Save')}</button>
      {message && <p role="status">{message}</p>}
    </section>
  )
}
