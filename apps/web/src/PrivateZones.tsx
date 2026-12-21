import { useEffect, useState } from 'react'
import type { PrivacyZone } from './api'
import { ApiError, getPrivacyZones, putPrivacyZones } from './api'
import { t } from './i18n'
import { DEFAULT_RADIUS_M, MAX_LABEL_LENGTH, MAX_RADIUS_M, MAX_ZONES, MIN_RADIUS_M, zoneProblem } from './zones'

/** A new zone centred on a place: a name and a radius. Saves by reading the list and sending it back with the new one. */
export function AddZone({
  latitude,
  longitude,
  onDone,
  onUnauthorized,
}: {
  latitude: number
  longitude: number
  onDone: (saved: boolean) => void
  onUnauthorized: () => void
}) {
  const [label, setLabel] = useState('')
  const [radius, setRadius] = useState(DEFAULT_RADIUS_M)
  const [failed, setFailed] = useState(false)

  async function save() {
    setFailed(false)
    try {
      const zones = await getPrivacyZones()
      const zone: PrivacyZone = { latitude, longitude, radiusM: radius, label: label.trim() || null }
      if (zoneProblem(zones, zone)) return setFailed(true)
      await putPrivacyZones([...zones, zone])
      onDone(true)
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) onUnauthorized()
      else setFailed(true)
    }
  }

  return (
    <div role="group" aria-label={t('New private zone')}>
      <label>
        {t('Name (only for you)')}{' '}
        <input value={label} maxLength={MAX_LABEL_LENGTH} onChange={(e) => setLabel(e.target.value)} />
      </label>{' '}
      <label>
        {t('Radius: {m} m', { m: radius })}{' '}
        <input
          type="range"
          min={MIN_RADIUS_M}
          max={MAX_RADIUS_M}
          step={10}
          value={radius}
          onChange={(e) => setRadius(Number(e.target.value))}
        />
      </label>{' '}
      <button onClick={save}>{t('Save')}</button> <button onClick={() => onDone(false)}>{t('Cancel')}</button>
      {failed && <p role="alert">{t('Could not save the zone.')}</p>}
    </div>
  )
}

/** The private zones of the account (TDD-0016): the list, a delete, and a new one where the browser says you are. */
export function Zones({ onUnauthorized }: { onUnauthorized: () => void }) {
  const [zones, setZones] = useState<PrivacyZone[] | null>(null)
  const [here, setHere] = useState<{ latitude: number; longitude: number } | null>(null)
  const [message, setMessage] = useState<string | null>(null)

  useEffect(() => {
    getPrivacyZones().then(setZones, (e: unknown) => {
      if (e instanceof ApiError && e.status === 401) onUnauthorized()
      else setMessage(t('Could not read your zones.'))
    })
  }, [onUnauthorized])

  async function remove(index: number) {
    if (!zones) return
    try {
      setZones(await putPrivacyZones(zones.filter((_, i) => i !== index)))
    } catch (e) {
      if (e instanceof ApiError && e.status === 401) onUnauthorized()
      else setMessage(t('Could not save the zone.'))
    }
  }

  function locate() {
    setMessage(null)
    navigator.geolocation?.getCurrentPosition(
      (p) => setHere({ latitude: p.coords.latitude, longitude: p.coords.longitude }),
      () => setMessage(t('The position is not available. Allow the location for this page and try again.')),
    )
  }

  return (
    <section>
      <h3>{t('Private zones')}</h3>
      <p>
        {t(
          'The part of a route inside a zone is hidden on every map and card you share. The recorded file and your export keep everything.',
        )}
      </p>
      {zones?.length === 0 && <p>{t('You have no zone yet.')}</p>}
      <ul>
        {zones?.map((zone, index) => (
          <li key={`${zone.latitude},${zone.longitude},${index}`}>
            {zone.label || t('Zone')} · {zone.radiusM} m <button onClick={() => remove(index)}>{t('Delete')}</button>
          </li>
        ))}
      </ul>
      {here ? (
        <AddZone
          {...here}
          onUnauthorized={onUnauthorized}
          onDone={(saved) => {
            setHere(null)
            if (saved) getPrivacyZones().then(setZones, () => undefined)
          }}
        />
      ) : (
        <button onClick={locate} disabled={zones === null || zones.length >= MAX_ZONES}>
          {t('Add a zone where I am')}
        </button>
      )}
      {message && <p role="alert">{message}</p>}
    </section>
  )
}
