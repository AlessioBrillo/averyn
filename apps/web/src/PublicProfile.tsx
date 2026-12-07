import { useEffect, useState } from 'react'
import type { SocialProfile } from './api'
import { ApiError, deleteAvatar, getPublicProfile, putPublicProfile, uploadAvatar } from './api'
import { Avatar } from './Avatar'
import { t } from './i18n'
import { MAX_AVATAR_BYTES, MAX_BIO, MAX_NAME, cleanHandle, handleProblem } from './social'

/** The public profile (TDD-0018): handle, name, bio, picture, and the visibility new activities start with. */
export function PublicProfile({ onUnauthorized }: { onUnauthorized: () => void }) {
  const [profile, setProfile] = useState<SocialProfile | null>(null)
  const [handle, setHandle] = useState('')
  const [message, setMessage] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  const [avatarVersion, setAvatarVersion] = useState(0)

  const fail = (e: unknown, fallback: string) => {
    if (e instanceof ApiError && e.status === 401) return onUnauthorized()
    if (e instanceof ApiError && e.status === 409) return setMessage(t('That handle is taken, or you changed it less than 30 days ago.'))
    if (e instanceof ApiError && e.status === 422) return setMessage(t('The server refused these values. Check the handle and the age box.'))
    setMessage(fallback)
  }

  useEffect(() => {
    getPublicProfile().then(
      (p) => {
        setProfile(p)
        setHandle(p.handle ?? '')
      },
      (e) => fail(e, t('Could not load your public profile. Try again.')),
    )
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  if (!profile) return <p>{message ?? t('Loading…')}</p>
  const set = (patch: Partial<SocialProfile>) => setProfile({ ...profile, ...patch })
  const cleaned = cleanHandle(handle)
  const problem = handleProblem(cleaned)
  const needsAge = (cleaned !== '' || profile.defaultVisibility !== 'private') && !profile.ageConfirmed

  async function save() {
    if (!profile) return
    setBusy(true)
    setMessage(null)
    try {
      const saved = await putPublicProfile({ ...profile, handle: cleaned }) // empty removes the handle
      setProfile(saved)
      setHandle(saved.handle ?? '')
      setMessage(t('Saved.'))
    } catch (e) {
      fail(e, t('Could not save your public profile. Try again.'))
    } finally {
      setBusy(false)
    }
  }

  async function pick(file: File | undefined) {
    if (!file) return
    if (file.size > MAX_AVATAR_BYTES) return setMessage(t('The picture is larger than 5 MB.'))
    setBusy(true)
    setMessage(null)
    try {
      setProfile(await uploadAvatar(file))
      setAvatarVersion((v) => v + 1)
    } catch (e) {
      fail(e, t('Could not upload the picture. Try again.'))
    } finally {
      setBusy(false)
    }
  }

  async function removeAvatar() {
    setBusy(true)
    try {
      await deleteAvatar()
      set({ hasAvatar: false })
    } catch (e) {
      fail(e, t('Could not remove the picture. Try again.'))
    } finally {
      setBusy(false)
    }
  }

  return (
    <section>
      <h2>{t('Public profile')}</h2>
      <p className="small">
        {t('Nothing is public until you choose it. A profile with a handle can be found by that exact handle and followed with your approval.')}
      </p>
      {profile.id && <Avatar key={`${avatarVersion}-${profile.hasAvatar}`} userId={profile.id} present={profile.hasAvatar} />}
      <p>
        <input type="file" accept="image/*" disabled={busy} onChange={(e) => void pick(e.target.files?.[0])} />{' '}
        {profile.hasAvatar && (
          <button disabled={busy} onClick={() => void removeAvatar()}>
            {t('Remove picture')}
          </button>
        )}
      </p>
      <p>
        <label>
          {t('Handle')} <input value={handle} maxLength={31} onChange={(e) => setHandle(e.target.value)} />
        </label>
      </p>
      {problem === 'format' && <p role="alert">{t('A handle is 3 to 30 characters: a-z, 0-9, _ and .')}</p>}
      {problem === 'reserved' && <p role="alert">{t('That handle is reserved.')}</p>}
      <p>
        <label>
          <input type="checkbox" checked={profile.ageConfirmed} onChange={(e) => set({ ageConfirmed: e.target.checked })} />{' '}
          {t('I am 16 or older')}
        </label>
      </p>
      {needsAge && <p className="small">{t('A handle and every social feature need the 16+ box. Without it the app works as before.')}</p>}
      <p>
        <label>
          {t('Name')}{' '}
          <input value={profile.displayName ?? ''} maxLength={MAX_NAME} onChange={(e) => set({ displayName: e.target.value })} />
        </label>
      </p>
      <p>
        <label>
          {t('Bio')}{' '}
          <input value={profile.bio ?? ''} maxLength={MAX_BIO} onChange={(e) => set({ bio: e.target.value })} />
        </label>
      </p>
      <p>
        <label>
          {t('Sport')} <input value={profile.sport ?? ''} maxLength={30} onChange={(e) => set({ sport: e.target.value })} />
        </label>
      </p>
      <p>
        <label>
          <input type="checkbox" checked={profile.profilePrivate} onChange={(e) => set({ profilePrivate: e.target.checked })} />{' '}
          {t('Private profile: people who do not follow you see only your name')}
        </label>
      </p>
      <p>
        <label>
          {t('New activities start as')}{' '}
          <select
            value={profile.defaultVisibility}
            onChange={(e) => set({ defaultVisibility: e.target.value as SocialProfile['defaultVisibility'] })}
          >
            <option value="private">{t('Private (only you)')}</option>
            <option value="followers">{t('Followers')}</option>
            <option value="public">{t('Public')}</option>
          </select>
        </label>
      </p>
      <p>
        <button disabled={busy || problem !== null || needsAge} onClick={() => void save()}>
          {t('Save public profile')}
        </button>{' '}
        {message && <span role="status">{message}</span>}
      </p>
      {profile.handle && (
        <p className="small">
          {t('Your page:')} {`${window.location.origin}/u/${profile.handle}`}
        </p>
      )}
    </section>
  )
}
