package dev.averyn.android

import dev.averyn.android.auth.digestOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class DigestTest {
    @Test
    fun anotherServerIssuerOrPersonIsAnotherAccount() {
        val account = digestOf("https://a.test", "https://idp.test", "1")

        assertEquals(account, digestOf("https://a.test", "https://idp.test", "1"))
        assertEquals(64, account.length)
        assertNotEquals(account, digestOf("https://b.test", "https://idp.test", "1"))
        assertNotEquals(account, digestOf("https://a.test", "https://other.test", "1"))
        assertNotEquals(account, digestOf("https://a.test", "https://idp.test", "12"))
    }
}
