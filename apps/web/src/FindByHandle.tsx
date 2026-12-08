import { useState } from 'react'
import { ApiError, getUserByHandle } from './api'
import { t } from './i18n'
import { cleanHandle, handleProblem } from './social'

/** Opens the page of a person by exact handle. No suggestions: nothing is profiled (ADR-0036). */
export function FindByHandle({ open, onUnauthorized }: { open: (to: string) => void; onUnauthorized: () => void }) {
  const [query, setQuery] = useState('')
  const [message, setMessage] = useState<string | null>(null)

  async function find() {
    const h = cleanHandle(query)
    if (handleProblem(h) !== null || h === '') return setMessage(t('Type a full handle, like @name.'))
    setMessage(null)
    try {
      open(`/u/${(await getUserByHandle(h)).handle ?? h}`)
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) onUnauthorized()
      else if (e instanceof ApiError && e.status === 404) setMessage(t('No one with that handle.'))
      else setMessage(t('Something went wrong. Try again.'))
    }
  }

  return (
    <>
      <p>
        <label>
          {t('Find by handle')} <input value={query} onChange={(e) => setQuery(e.target.value)} placeholder="@name" />
        </label>{' '}
        <button onClick={() => void find()}>{t('Open')}</button>
      </p>
      {message && <p role="status">{message}</p>}
    </>
  )
}
