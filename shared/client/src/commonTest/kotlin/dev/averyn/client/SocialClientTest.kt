package dev.averyn.client

import dev.averyn.api.ActivityDetails
import dev.averyn.api.ReportRequest
import dev.averyn.api.SocialProfile
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The social calls of slice S1: the routes, the bodies and what is never sent (TDD-0018). */
class SocialClientTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): AverynClient =
        AverynClient(
            serverUrl = "https://server.example/",
            http = HttpClient(MockEngine { handler(it) }),
            sleeper = {},
            nowMs = { 0L },
        )

    @Test
    fun `the feed is paged and the details are a PUT of the whole pair`() =
        runTest {
            val seen = mutableListOf<HttpRequestData>()
            val c =
                client {
                    seen.add(it)
                    val body = if (it.method == HttpMethod.Get) """{"items":[],"nextCursor":null}""" else "{}"
                    respond(body, HttpStatusCode.OK, jsonHeaders)
                }
            assertEquals(emptyList(), c.feed("t", "c1").value?.items)
            assertNotNull(c.saveActivityDetails("t", "a1", ActivityDetails(title = "Hill")).value)
            assertEquals("https://server.example/v1/feed?limit=20&cursor=c1", seen[0].url.toString())
            assertEquals(HttpMethod.Put, seen[1].method)
            assertEquals("/v1/activities/a1/details", seen[1].url.encodedPath)
            assertEquals("""{"title":"Hill","description":null}""", (seen[1].body as TextContent).text)
        }

    @Test
    fun `the part of the day of a default title`() {
        assertEquals(
            listOf(DayPart.NIGHT, DayPart.MORNING, DayPart.AFTERNOON, DayPart.EVENING, DayPart.NIGHT),
            listOf(4, 5, 12, 18, 22).map(DayPart::of),
        )
    }

    @Test
    fun `a follow is a POST to the person and answers the relation`() =
        runTest {
            var seen: HttpRequestData? = null
            val c =
                client {
                    seen = it
                    respond("""{"relation":"requested"}""", HttpStatusCode.OK, jsonHeaders)
                }
            val result = c.follow("t", "u1")
            assertEquals("requested", result.value?.relation)
            assertEquals(HttpMethod.Post, seen?.method)
            assertEquals("https://server.example/v1/users/u1/follow", seen?.url.toString())
            assertEquals("Bearer t", seen?.headers?.get(HttpHeaders.Authorization))
        }

    @Test
    fun `a handle that cannot exist is not looked up and an at sign and capitals are dropped`() =
        runTest {
            val paths = mutableListOf<String>()
            val c =
                client {
                    paths.add(it.url.encodedPath)
                    respond(
                        """{"id":"u1","handle":"ann.b","displayName":null,"bio":null,"sport":null,
                        "hasAvatar":false,"relation":"none","restricted":false}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                }
            assertEquals(ApiFailureKind.NOT_FOUND, c.userByHandle("t", "../admin").failure?.kind)
            assertEquals(ApiFailureKind.NOT_FOUND, c.userByHandle("t", "ab").failure?.kind)
            assertTrue(paths.isEmpty(), "no request for an invalid handle")
            assertEquals("u1", c.userByHandle("t", "  @Ann.B ").value?.id)
            assertEquals(listOf("/v1/users/by-handle/ann.b"), paths)
        }

    @Test
    fun `an avatar comes back byte for byte and goes up as raw bytes`() =
        runTest {
            // Bytes that are not valid UTF-8: a text round trip would corrupt them.
            val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x80.toByte())
            var uploaded: HttpRequestData? = null
            val c =
                client {
                    if (it.method == HttpMethod.Put) {
                        uploaded = it
                        respond("""{"hasAvatar":true}""", HttpStatusCode.OK, jsonHeaders)
                    } else {
                        respond(jpeg, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/jpeg"))
                    }
                }
            assertContentEquals(jpeg, c.avatar("t", "u1").value)
            assertEquals(true, c.uploadAvatar("t", jpeg).value?.hasAvatar)
            assertContentEquals(jpeg, (uploaded?.body as OutgoingContent.ByteArrayContent).bytes())
        }

    @Test
    fun `the profile is saved whole and a refusal is not a success`() =
        runTest {
            var body: String? = null
            val c =
                client {
                    body = (it.body as TextContent).text
                    respond("""{"error":"that handle is taken"}""", HttpStatusCode.Conflict, jsonHeaders)
                }
            val result = c.savePublicProfile("t", SocialProfile(handle = "ann", ageConfirmed = true))
            assertEquals(ApiFailureKind.UNEXPECTED, result.failure?.kind)
            assertEquals(409, result.failure?.status)
            assertTrue(assertNotNull(body).contains(""""ageConfirmed":true"""))
        }

    @Test
    fun `visibility and report and the lists use the routes of the contract`() =
        runTest {
            val seen = mutableListOf<String>()
            val c =
                client {
                    seen.add("${it.method.value} ${it.url.encodedPath}")
                    when {
                        it.url.encodedPath == "/v1/activities/a1/visibility" ->
                            respond("""{"visibility":"link","shareToken":"tok"}""", HttpStatusCode.OK, jsonHeaders)
                        it.url.encodedPath == "/v1/me/blocks" ->
                            respond(
                                """[{"id":"u2","handle":"bob","displayName":null,"hasAvatar":false}]""",
                                HttpStatusCode.OK,
                                jsonHeaders,
                            )
                        it.url.encodedPath == "/v1/reports" -> respond("", HttpStatusCode.Created)
                        else -> respond("", HttpStatusCode.NoContent)
                    }
                }
            assertEquals("tok", c.setVisibility("t", "a1", "link").value?.shareToken)
            assertEquals(listOf("bob"), c.blocks("t").value?.map { it.handle })
            assertTrue(c.report("t", ReportRequest("u2", reason = "spam")).isSuccess)
            assertTrue(c.acceptFollower("t", "u2").isSuccess)
            assertTrue(c.declineFollower("t", "u2").isSuccess)
            assertTrue(c.removeFollower("t", "u2").isSuccess)
            assertTrue(c.unfollow("t", "u2").isSuccess)
            assertTrue(c.block("t", "u2").isSuccess)
            assertTrue(c.unblock("t", "u2").isSuccess)
            assertEquals(
                listOf(
                    "PUT /v1/activities/a1/visibility",
                    "GET /v1/me/blocks",
                    "POST /v1/reports",
                    "POST /v1/me/follow-requests/u2/accept",
                    "POST /v1/me/follow-requests/u2/decline",
                    "DELETE /v1/me/followers/u2",
                    "DELETE /v1/users/u2/follow",
                    "PUT /v1/me/blocks/u2",
                    "DELETE /v1/me/blocks/u2",
                ),
                seen,
            )
        }

    @Test
    fun aCapReachedIsNotRepeated() =
        runTest {
            var calls = 0
            val api =
                client {
                    calls++
                    respond("{}", HttpStatusCode.TooManyRequests)
                }
            val result = api.report("t", ReportRequest(targetUserId = "u", reason = "spam"))
            assertEquals(429, result.failure?.status)
            assertEquals(1, calls)
        }
}
