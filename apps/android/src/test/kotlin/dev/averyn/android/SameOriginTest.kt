package dev.averyn.android

import dev.averyn.android.auth.sameOrigin
import kotlin.test.Test
import kotlin.test.assertEquals

class SameOriginTest {
    @Test
    fun aTokenGoesOnlyToTheOriginOfTheIssuer() {
        val issuer = "https://auth.example.org"
        assertEquals(true, sameOrigin(issuer, "https://auth.example.org/auth/v1/users/me"))
        for (elsewhere in listOf(
            "http://auth.example.org/x",
            "https://auth.example.org:8443/x",
            "https://auth.example.org.evil.test/x",
            "https://auth.example.org@evil.test/x",
            "",
            "not a url",
        )) {
            assertEquals(false, sameOrigin(issuer, elsewhere), elsewhere)
        }
    }
}
