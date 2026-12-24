import { t } from './i18n'

/** The link that proposes this instance to the app, which asks before it changes anything. */
export const invitationTo = (origin: string) => `averyn://connect?server=${encodeURIComponent(origin)}`

/** What an invited person opens on the phone: it needs no sign-in. */
export function Join() {
  return (
    <section>
      <h2>{t('Use this server in the app')}</h2>
      <p>{t('Open this page on the phone where the app is installed, then tap the link. The app asks before it changes anything.')}</p>
      <p>
        <a href={invitationTo(window.location.origin)}>{t('Open the app')}</a>
      </p>
      <p>{t('If nothing happens, write this address in the app, under Settings › Advanced: {origin}', { origin: window.location.origin })}</p>
    </section>
  )
}
