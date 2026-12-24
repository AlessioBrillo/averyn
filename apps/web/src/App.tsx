import { Fragment, useCallback, useEffect, useState } from 'react'
import { Account } from './Account'
import { Feed } from './Feed'
import { ActivityDetail } from './ActivityDetail'
import { ActivityList } from './ActivityList'
import { ImportFile } from './ImportFile'
import { Join } from './Join'
import { LegalLinks } from './LegalLinks'
import { People } from './People'
import { Progress } from './Progress'
import { PublicProfile } from './PublicProfile'
import { Records } from './Records'
import { SharedPage, UserActivityPage } from './SharedPage'
import { UserPage } from './UserPage'
import { getFollowRequests, getProfile } from './api'
import type { UserProfile } from './api'
import { signIn, signInToDelete, signOut, start } from './auth'
import type { Session } from './auth'
import { identityDeletionOf } from './deletion'
import type { DeletionStatus } from './deletion'
import { setUnits } from './format'
import { SHARE_PATH } from './social'
import { LANGUAGES, getLang, setLang, t } from './i18n'
import type { Lang } from './i18n'
import type { Units } from './format'

type State = { status: 'loading' } | { status: 'error' } | { status: 'ready'; session: Session }

function deletionText(status: DeletionStatus): string {
  switch (status) {
    case 'done':
      return t('Your account, its data and your sign-in are deleted.')
    case 'other-account':
      return t('You signed in with another account: nothing was deleted.')
    case 'account-failed':
      return t('Could not delete your account. Try again.')
    case 'sign-in-failed':
      return t('Your data is deleted, but your sign-in is not. If you have just signed up, wait a minute and try again.')
  }
}

/** The end of a deletion, after the sign-in that confirmed it. */
function DeletionResult({ session }: { session: Session }) {
  const deletion = identityDeletionOf(session.config)
  if (!session.deletion) return null
  const { status, sub } = session.deletion
  return (
    <section role={status === 'done' ? 'status' : 'alert'}>
      <p>{deletionText(status)}</p>
      {status !== 'done' && deletion && (
        <button onClick={() => void signInToDelete(deletion, sub)}>{t('Try again')}</button>
      )}
    </section>
  )
}

export function App() {
  const [state, setState] = useState<State>({ status: 'loading' })
  const [path, setPath] = useState(() => (typeof window === 'undefined' ? '/' : window.location.pathname))
  // The unit system of the user (TDD-0012): the content is remounted when it changes, so every formatter reads it.
  const [units, setUnitsState] = useState<Units>('metric')
  // The language of the page (issue #69): changing it remounts the content, like a change of units.
  const [lang, setLangState] = useState<Lang>(getLang())
  function changeLanguage(next: Lang) {
    setLang(next)
    setLangState(next)
  }
  const signedIn = state.status === 'ready' && state.session.signedIn
  // An instance can have no social part (ADR-0036): its pages and links are not there, their paths open the list.
  const social = state.status === 'ready' && state.session.config.social !== false
  // The badge: follow requests waiting. Read when the page opens and when it comes back to the front (no push in S1).
  const [pending, setPending] = useState(0)
  useEffect(() => {
    if (!signedIn || !social) return
    const refresh = () => getFollowRequests().then((r) => setPending(r.count), () => undefined)
    void refresh()
    const onVisible = () => document.visibilityState === 'visible' && void refresh()
    document.addEventListener('visibilitychange', onVisible)
    return () => document.removeEventListener('visibilitychange', onVisible)
  }, [signedIn, social])

  useEffect(() => {
    start().then(
      (session) => {
        setState({ status: 'ready', session })
        setPath(window.location.pathname) // the sign-in callback rewrote it to /
      },
      () => setState({ status: 'error' }),
    )
    const onPop = () => setPath(window.location.pathname)
    window.addEventListener('popstate', onPop)
    return () => window.removeEventListener('popstate', onPop)
  }, [])

  const applyProfile = useCallback((profile: UserProfile) => {
    setUnits(profile.units)
    setUnitsState(profile.units)
  }, [])

  useEffect(() => {
    if (!signedIn) return
    // Without a profile the app stays metric: the units are a convenience, never a reason to block the page.
    getProfile().then(applyProfile, () => undefined)
  }, [signedIn, applyProfile])

  const navigate = useCallback((to: string) => {
    window.history.pushState(null, '', to)
    setPath(to)
  }, [])
  const expired = useCallback(
    () => setState((s) => (s.status === 'ready' ? { status: 'ready', session: { ...s.session, signedIn: false } } : s)),
    [],
  )

  const shared = SHARE_PATH.exec(path)
  const byHandle = /^\/u\/([a-z0-9_.]{3,30})$/.exec(path)
  const byId = /^\/users\/([0-9a-fA-F-]{36})$/.exec(path)
  const theirs = /^\/users\/([0-9a-fA-F-]{36})\/activities\/([0-9a-fA-F-]{36})$/.exec(path)
  const detail = /^\/activities\/([0-9a-fA-F-]{36})$/.exec(path)

  return (
    <main>
      <header>
        <h1>
          <a
            href="/"
            onClick={(e) => {
              e.preventDefault()
              navigate('/')
            }}
          >
            Averyn
          </a>
        </h1>
        {state.status === 'ready' && state.session.signedIn && (
          <nav>
            {social && (
              <>
                <a
                  href="/feed"
                  onClick={(e) => {
                    e.preventDefault()
                    navigate('/feed')
                  }}
                >
                  {t('Feed')}
                </a>{' '}
                <a
                  href="/people"
                  onClick={(e) => {
                    e.preventDefault()
                    navigate('/people')
                  }}
                >
                  {t('People')}{pending > 0 ? ` (${pending})` : ''}
                </a>{' '}
                <a
                  href="/profile"
                  onClick={(e) => {
                    e.preventDefault()
                    navigate('/profile')
                  }}
                >
                  {t('Profile')}
                </a>{' '}
              </>
            )}
            <a
              href="/import"
              onClick={(e) => {
                e.preventDefault()
                navigate('/import')
              }}
            >
              {t('Import')}
            </a>{' '}
            <a
              href="/progress"
              onClick={(e) => {
                e.preventDefault()
                navigate('/progress')
              }}
            >
              {t('Progress')}
            </a>{' '}
            <a
              href="/records"
              onClick={(e) => {
                e.preventDefault()
                navigate('/records')
              }}
            >
              {t('Records')}
            </a>{' '}
            <a
              href="/account"
              onClick={(e) => {
                e.preventDefault()
                navigate('/account')
              }}
            >
              {t('Account')}
            </a>{' '}
            <button onClick={() => void signOut()}>{t('Sign out')}</button>
          </nav>
        )}
        <label className="small">
          <span className="visually-hidden">{t('Language')}</span>
          <select value={lang} onChange={(e) => changeLanguage(e.target.value as Lang)}>
            {LANGUAGES.map((l) => (
              <option key={l.code} value={l.code}>
                {l.name}
              </option>
            ))}
          </select>
        </label>
      </header>
      {state.status === 'loading' && <p>{t('Loading…')}</p>}
      {state.status === 'error' && <p role="alert">{t('Could not reach the server or the identity provider.')}</p>}
      {state.status === 'ready' && (
        <Fragment key={`${units}-${lang}`}>
          {state.session.deletion && <DeletionResult session={state.session} />}
          {shared ? (
            // A shared link opens without a sign-in, before the gate (TDD-0018 F10).
            <SharedPage token={shared[1]} mapStyleUrl={state.session.config.mapStyleUrl} />
          ) : path === '/join' ? (
            <Join />
          ) : !state.session.signedIn ? (
            <p>
              <button onClick={() => void signIn()}>{t('Sign in')}</button>
            </p>
          ) : path === '/account' ? (
            <Account
              onUnauthorized={expired}
              onProfileSaved={applyProfile}
              identityDeletion={identityDeletionOf(state.session.config)}
              consentScopes={state.session.config.consentScopes}
            />
          ) : social && path === '/profile' ? (
            <PublicProfile onUnauthorized={expired} />
          ) : social && path === '/feed' ? (
            <Feed open={navigate} onUnauthorized={expired} />
          ) : social && path === '/people' ? (
            <People onUnauthorized={expired} open={navigate} onRequests={setPending} />
          ) : social && theirs ? (
            <UserActivityPage
              key={path}
              userId={theirs[1]}
              activityId={theirs[2]}
              mapStyleUrl={state.session.config.mapStyleUrl}
              onUnauthorized={expired}
            />
          ) : social && (byHandle || byId) ? (
            <UserPage key={path} handle={byHandle?.[1]} id={byId?.[1]} open={navigate} onUnauthorized={expired} />
          ) : path === '/import' ? (
            <ImportFile
              onUnauthorized={expired}
              onImported={(id) => navigate(`/activities/${id}`)}
            />
          ) : path === '/progress' ? (
            <Progress onUnauthorized={expired} />
          ) : path === '/records' ? (
            <Records
              onUnauthorized={expired}
              open={(id) => navigate(`/activities/${id}`)}
            />
          ) : detail ? (
            <ActivityDetail
              id={detail[1]}
              mapStyleUrl={state.session.config.mapStyleUrl}
              onUnauthorized={expired}
              onDeleted={() => navigate('/')}
              social={social}
            />
          ) : (
            <ActivityList
              open={(id) => navigate(`/activities/${id}`)}
              onUnauthorized={expired}
              onImport={() => navigate('/import')}
            />
          )}
        </Fragment>
      )}
      {state.status === 'ready' && <LegalLinks config={state.session.config} />}
    </main>
  )
}
