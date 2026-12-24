package dev.averyn.android

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class InvitationTest {
    @Test
    fun anInvitationNamesAServerOverTls() {
        assertEquals("https://averyn.example.org", invitedServer("https://averyn.example.org"))
        assertEquals("https://averyn.example.org", invitedServer(" https://Averyn.Example.org/ "))
        assertEquals("https://averyn.example.org:8443", invitedServer("https://averyn.example.org:8443"))
    }

    @Test
    fun anythingElseIsNotAnInvitation() {
        val refused =
            listOf(
                null,
                "",
                "averyn.example.org",
                "http://averyn.example.org",
                "javascript:alert(1)",
                "https://",
                "https://known.example@other.example",
                "https://averyn.example.org/path",
                "https://averyn.example.org?x=1",
                "https://averyn.example.org#x",
                "https://not a host",
            )
        for (server in refused) assertNull(invitedServer(server), "$server")
    }
}
