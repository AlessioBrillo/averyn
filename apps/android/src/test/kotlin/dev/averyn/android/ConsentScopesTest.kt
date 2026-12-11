package dev.averyn.android

import dev.averyn.api.ConsentGrant
import dev.averyn.client.ApiFailure
import dev.averyn.client.ApiFailureKind
import dev.averyn.client.ApiResult
import kotlin.test.Test
import kotlin.test.assertEquals

class ConsentScopesTest {
    private val cached = setOf("signal_quality", "raw_signals")

    private fun failure(kind: ApiFailureKind) = ApiResult<List<ConsentGrant>>(failure = ApiFailure(kind))

    @Test
    fun theServersAnswerReplacesTheCache() {
        val grants = listOf(ConsentGrant(scope = "rr_recording", grantedAt = "2026-12-11T10:00:00Z", revokedAt = null))
        assertEquals(setOf("rr_recording"), consentScopesAfterRead(ApiResult(value = grants), cached))
        assertEquals(emptySet(), consentScopesAfterRead(ApiResult(value = emptyList()), cached))
    }

    @Test
    fun offlineTheLastConfirmedConsentsHold() {
        assertEquals(cached, consentScopesAfterRead(null, cached))
        assertEquals(cached, consentScopesAfterRead(failure(ApiFailureKind.TRANSIENT), cached))
    }

    @Test
    fun aRefusalFailsClosed() {
        for (kind in listOf(ApiFailureKind.UNAUTHORIZED, ApiFailureKind.FORBIDDEN, ApiFailureKind.UNEXPECTED)) {
            assertEquals(emptySet(), consentScopesAfterRead(failure(kind), cached), kind.name)
        }
    }
}
