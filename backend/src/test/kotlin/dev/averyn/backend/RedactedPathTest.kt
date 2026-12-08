package dev.averyn.backend

import kotlin.test.Test
import kotlin.test.assertEquals

class RedactedPathTest {
    @Test
    fun theRequestLineCarriesNoShareTokenAndNoHandle() {
        assertEquals("/v1/shared/-", redactedPath("/v1/shared/abcDEF123_-xyz"))
        assertEquals("/v1/shared/-/track", redactedPath("/v1/shared/abcDEF123_-xyz/track"))
        assertEquals("/v1/users/by-handle/-", redactedPath("/v1/users/by-handle/alice.runs"))
        assertEquals("/v1/activities/1/track", redactedPath("/v1/activities/1/track"))
    }
}
