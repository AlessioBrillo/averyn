package dev.averyn.client

import dev.averyn.api.ConsentGrant

/**
 * The consents for sensor data as one phone knows them (ADR-0043). [granted] is what the person allowed on this phone
 * and decides what is recorded; [confirmed] is what the server of the account last said it holds a grant for, and
 * decides what is uploaded. Immutable: every change gives a new value, and says what it withdrew.
 */
data class PhoneConsents(
    val granted: Set<String> = emptySet(),
    val confirmed: Set<String> = emptySet(),
    /** Withdrawn on this phone while the server still holds the grant: to be sent, and not brought back by a read. */
    val toRevoke: Set<String> = emptySet(),
    /** Whose [confirmed] and [toRevoke] are; it stays after a sign-out, for the same person coming back. */
    val account: String? = null,
) {
    /** What may leave the phone: allowed here and there. */
    val uploadable: Set<String> get() = granted intersect confirmed

    fun grant(scope: String) = copy(granted = granted + scope, toRevoke = toRevoke - scope)

    /**
     * The files of [scope] on the phone have to be deleted by the caller. With an account it is always sent: the phone
     * may not know yet what the server holds, and revoking what was never given does nothing there.
     */
    fun revoke(scope: String) =
        copy(granted = granted - scope, toRevoke = if (account != null) toRevoke + scope else toRevoke)

    /** The server took the revocation of [scope]. */
    fun revocationSent(scope: String) = copy(confirmed = confirmed - scope, toRevoke = toRevoke - scope)

    /** The session ended, or the server refused it: nothing goes up. What the phone records does not change. */
    fun signedOut() = copy(confirmed = emptySet())

    /** [account] is signed in: what was known of another one, or waited to be sent to it, is not of this one. */
    fun signedIn(account: String) = if (account == this.account) this else PhoneConsents(granted, account = account)

    /**
     * After an answer of the server, which lists every grant, the withdrawn ones too. A scope the person allowed on the
     * account (on the web) is allowed here as well. One that was confirmed and is now withdrawn is withdrawn here, and
     * its files go: it is in [ServerRead.withdrawn]. One the server never had, or stopped offering, changes nothing on
     * the phone.
     */
    fun afterRead(grants: List<ConsentGrant>): ServerRead {
        val active = grants.filter { it.revokedAt == null && it.offered }.map { it.scope }.toSet()
        val revoked = grants.filter { it.revokedAt != null }.map { it.scope }.toSet()
        val withdrawn = (confirmed intersect revoked) - active - toRevoke
        val new = active - confirmed - toRevoke
        return ServerRead(
            copy(
                granted = granted + new - withdrawn,
                confirmed = active,
                toRevoke = toRevoke intersect active,
            ),
            withdrawn,
        )
    }

    data class ServerRead(
        val consents: PhoneConsents,
        /** Scopes withdrawn elsewhere: the files they cover have to be deleted. */
        val withdrawn: Set<String>,
    )
}
