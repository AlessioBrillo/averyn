package dev.averyn.client

import dev.averyn.api.ConsentGrant
import kotlin.test.Test
import kotlin.test.assertEquals

/** One test per row of the table of ADR-0043, and the cases between them. */
class PhoneConsentsTest {
    private val raw = "raw_signals"

    private fun active(scope: String) = ConsentGrant(scope, grantedAt = "2026-12-27T10:00:00Z", revokedAt = null)

    private fun revoked(scope: String) = active(scope).copy(revokedAt = "2026-12-27T11:00:00Z")

    @Test
    fun aGrantOnThePhoneAloneRecordsAndDoesNotUpload() {
        val phone = PhoneConsents().grant(raw)
        assertEquals(setOf(raw), phone.granted)
        assertEquals(emptySet(), phone.uploadable)

        // Signing in to a server that never had it: nothing is deleted and nothing goes up.
        val read = phone.afterRead(emptyList())
        assertEquals(emptySet(), read.withdrawn)
        assertEquals(setOf(raw), read.consents.granted)
        assertEquals(emptySet(), read.consents.uploadable)
    }

    @Test
    fun aGrantOnBothSidesUploads() {
        val phone = PhoneConsents().grant(raw).afterRead(listOf(active(raw))).consents
        assertEquals(setOf(raw), phone.uploadable)
    }

    @Test
    fun aGrantGivenOnTheWebIsValidOnThePhone() {
        assertEquals(setOf(raw), PhoneConsents().afterRead(listOf(active(raw))).consents.granted)
    }

    @Test
    fun aRevocationOnThePhoneIsNotUndoneByAReadUntilItIsSent() {
        val phone = PhoneConsents(granted = setOf(raw), confirmed = setOf(raw), account = "me").revoke(raw)
        assertEquals(emptySet(), phone.granted)
        assertEquals(setOf(raw), phone.toRevoke)

        val stillThere = phone.afterRead(listOf(active(raw)))
        assertEquals(emptySet(), stillThere.consents.granted)
        assertEquals(setOf(raw), stillThere.consents.toRevoke)

        val sent = stillThere.consents.revocationSent(raw)
        assertEquals(PhoneConsents(account = "me"), sent)
        // Given again on the web later: valid again.
        assertEquals(setOf(raw), sent.afterRead(listOf(active(raw))).consents.granted)
    }

    @Test
    fun withNoAccountARevocationHasNothingToSend() {
        assertEquals(PhoneConsents(), PhoneConsents().grant(raw).revoke(raw))
    }

    @Test
    fun aRevocationOnTheServerDeletesOnThePhoneOnce() {
        val read = PhoneConsents(granted = setOf(raw), confirmed = setOf(raw)).afterRead(listOf(revoked(raw)))
        assertEquals(setOf(raw), read.withdrawn)
        assertEquals(PhoneConsents(), read.consents)
        // Allowed on the phone again: the old revocation, still in the server's list, does not take it away.
        val again = read.consents.grant(raw).afterRead(listOf(revoked(raw)))
        assertEquals(emptySet(), again.withdrawn)
        assertEquals(setOf(raw), again.consents.granted)
    }

    @Test
    fun aServerThatStopsOfferingAScopeDeletesNothing() {
        val notOffered = active(raw).copy(offered = false)
        val read = PhoneConsents(granted = setOf(raw), confirmed = setOf(raw)).afterRead(listOf(notOffered))
        assertEquals(emptySet(), read.withdrawn)
        assertEquals(setOf(raw), read.consents.granted)
        assertEquals(emptySet(), read.consents.uploadable)
    }

    @Test
    fun aRevocationMadeOfflineSurvivesASignOutOfTheSamePerson() {
        val mine = PhoneConsents(granted = setOf(raw), confirmed = setOf(raw), account = "me")
        val waiting = mine.revoke(raw).signedOut()
        val back = waiting.signedIn("me")
        assertEquals(setOf(raw), back.toRevoke)
        assertEquals(emptySet(), back.afterRead(listOf(active(raw))).consents.granted)
        assertEquals(PhoneConsents(account = "you"), waiting.signedIn("you"), "nothing of mine is sent for you")
    }

    @Test
    fun signingOutKeepsWhatThePhoneRecordsAndUploadsNothing() {
        val out = PhoneConsents(granted = setOf(raw), confirmed = setOf(raw)).signedOut()
        assertEquals(setOf(raw), out.granted)
        assertEquals(emptySet(), out.uploadable)
    }
}
