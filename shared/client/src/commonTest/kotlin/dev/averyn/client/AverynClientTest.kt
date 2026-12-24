package dev.averyn.client

import dev.averyn.api.UnitSystem
import dev.averyn.api.UserProfile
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
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The read path of the server: the answers, the repetitions and the states (TDD-0011). */
class AverynClientTest {
    private val summaryJson =
        """
        {"id":"s1","clientActivityId":"c1","sport":"RUN","startedAt":"2026-01-31T09:15:00Z",
        "finalState":"COMPLETED","distanceM":1000.0,"elapsedMs":600000,"movingMs":500000,"pausedMs":60000,
        "stationaryMs":40000,"averageSpeedMps":2.0,"paceSecPerKm":500.0,"qualityGrade":"GOOD","droppedRecords":0,
        "metricsAlgorithmVersion":"distance-v1,time-v1,speed-v1","qualityAlgorithmVersion":"quality-v2",
        "visibility":"private","avgHrBpm":0,"maxHrBpm":0,"hrSource":"none","hrAlgorithmVersion":"hr-v2"}
        """.trimIndent()

    private fun client(
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): Pair<AverynClient, MutableList<Long>> {
        val waits = mutableListOf<Long>()
        val engine =
            MockEngine { request ->
                handler(request)
            }
        val http = HttpClient(engine)
        return AverynClient(
            serverUrl = "https://server.example",
            http = http,
            sleeper = { waits.add(it) },
            nowMs = { 0L },
        ) to waits
    }

    @Test
    fun `a consent revoked or no longer offered is not a grant`() =
        runTest {
            val (client, _) =
                client {
                    respond(
                        """[{"scope":"rr_recording","grantedAt":"2026-01-01T00:00:00Z","revokedAt":"2026-01-02T00:00:00Z"},
                        {"scope":"synapse_sidecar","grantedAt":"2026-01-01T00:00:00Z","revokedAt":null},
                        {"scope":"raw_signals","grantedAt":"2026-01-01T00:00:00Z","revokedAt":null,"offered":false}]""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val scopes = client.consents("token").value?.map { it.scope }
            assertEquals(listOf("synapse_sidecar"), scopes)
        }

    @Test
    fun `the list is read with the token`() =
        runTest {
            var seen: HttpRequestData? = null
            val (client, _) =
                client { request ->
                    seen = request
                    respond(
                        """{"items":[$summaryJson],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val result = client.listActivities("token", cursor = null, limit = 10)
            assertNotNull(result.value)
            assertEquals(1, result.value.items.size)
            assertEquals("Bearer token", seen?.headers?.get("Authorization"))
            assertEquals("/v1/activities", seen?.url?.encodedPath)
            assertEquals("limit=10", seen?.url?.encodedQuery)
        }

    @Test
    fun `a refused token is not repeated`() =
        runTest {
            var calls = 0
            val (client, _) =
                client {
                    calls++
                    respond("{}", HttpStatusCode.Unauthorized)
                }
            val result = client.activity("token", "s1")
            assertEquals(1, calls)
            assertEquals(ApiFailureKind.UNAUTHORIZED, result.failure?.kind)
        }

    @Test
    fun `an activity that does not exist is not repeated`() =
        runTest {
            var calls = 0
            val (client, _) =
                client {
                    calls++
                    respond("{}", HttpStatusCode.NotFound)
                }
            val result = client.activity("token", "s1")
            assertEquals(1, calls)
            assertEquals(ApiFailureKind.NOT_FOUND, result.failure?.kind)
        }

    @Test
    fun `a busy server is repeated and the wait is the one it asked for`() =
        runTest {
            var calls = 0
            val (client, waits) =
                client {
                    calls++
                    if (calls < 3) {
                        respond("{}", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "5"))
                    } else {
                        respond(summaryJson, HttpStatusCode.OK)
                    }
                }
            val result = client.activity("token", "s1")
            assertEquals(3, calls)
            assertNotNull(result.value)
            assertEquals(listOf(5_000L, 5_000L), waits)
        }

    @Test
    fun `the analysis in progress is a state and not a repetition`() =
        runTest {
            var calls = 0
            val (client, _) =
                client {
                    calls++
                    respond("{}", HttpStatusCode.ServiceUnavailable, headersOf(HttpHeaders.RetryAfter, "5"))
                }
            val result = client.analysis("token", "s1")
            assertEquals(1, calls)
            assertEquals(ApiFailureKind.BUSY, result.failure?.kind)
            assertEquals(5L, result.failure?.retryAfterSeconds)
        }

    @Test
    fun `a temporary failure is repeated at most twice`() =
        runTest {
            var calls = 0
            val (client, _) =
                client {
                    calls++
                    respond("{}", HttpStatusCode.BadGateway)
                }
            val result = client.activity("token", "s1")
            assertEquals(3, calls)
            assertEquals(ApiFailureKind.TRANSIENT, result.failure?.kind)
        }

    @Test
    fun `the configuration of the server carries the versions`() =
        runTest {
            val (client, _) =
                client {
                    respond(
                        """{"issuer":"https://idp","clientId":"app","webClientId":"web","mapStyleUrl":"https://style",
                        "apiVersion":2,"minClientVersion":"0.2.0"}""",
                        HttpStatusCode.OK,
                    )
                }
            val config = client.clientConfig()
            assertNotNull(config.value)
            assertEquals(2, config.value.apiVersion)
            assertEquals("0.2.0", config.value.minClientVersion)
        }

    @Test
    fun `an answer that is not the contract is a failure and not a crash`() =
        runTest {
            val (client, _) =
                client {
                    respond("not json at all", HttpStatusCode.OK)
                }
            val result = client.activity("token", "s1")
            assertEquals(ApiFailureKind.UNEXPECTED, result.failure?.kind)
        }

    @Test
    fun `the track is read as GeoJSON`() =
        runTest {
            val (client, _) =
                client {
                    respond(
                        """{"type":"Feature","properties":{},"geometry":{"type":"MultiLineString",
                        "coordinates":[[[7.1,46.9]]]}}""",
                        HttpStatusCode.OK,
                    )
                }
            val result = client.track("token", "s1")
            assertNotNull(result.value)
            assertEquals("MultiLineString", result.value.geometry?.type)
            assertTrue(
                result.value.geometry
                    ?.coordinates
                    ?.isNotEmpty() == true,
            )
        }

    @Test
    fun `the profile is read with the token`() =
        runTest {
            var seen: HttpRequestData? = null
            val (client, _) =
                client { request ->
                    seen = request
                    respond(
                        """{"units":"imperial","maxHrBpm":187}""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }

            val result = client.profile("token")

            assertEquals(UserProfile(UnitSystem.IMPERIAL, 187), result.value)
            assertEquals("/v1/profile", seen?.url?.encodedPath)
            assertEquals(HttpMethod.Get, seen?.method)
        }

    @Test
    fun `the profile is saved whole with a PUT`() =
        runTest {
            var seen: HttpRequestData? = null
            var sent = ""
            val (client, _) =
                client { request ->
                    seen = request
                    sent = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                    respond(
                        sent,
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }

            val result = client.saveProfile("token", UserProfile(UnitSystem.METRIC, null))

            assertEquals(HttpMethod.Put, seen?.method)
            assertEquals("Bearer token", seen?.headers?.get("Authorization"))
            // Defaults are sent too: the server replaces the document, an absent field would not be "none".
            assertEquals("""{"units":"metric","maxHrBpm":null}""", sent)
            assertEquals(UserProfile(UnitSystem.METRIC, null), result.value)
        }

    @Test
    fun `the account is deleted with a DELETE and a 204 is a success`() =
        runTest {
            var seen: HttpRequestData? = null
            val (client, _) =
                client { request ->
                    seen = request
                    respond("", HttpStatusCode.NoContent)
                }

            val result = client.deleteAccount("token")

            assertNull(result.failure)
            assertEquals(HttpMethod.Delete, seen?.method)
            assertEquals("/v1/me", seen?.url?.encodedPath)
            assertEquals("Bearer token", seen?.headers?.get("Authorization"))
        }

    @Test
    fun `a failed deletion is repeated because the server answers 204 again`() =
        runTest {
            var calls = 0
            val (client, waits) =
                client {
                    calls++
                    if (calls ==
                        1
                    ) {
                        respond("", HttpStatusCode.ServiceUnavailable)
                    } else {
                        respond("", HttpStatusCode.NoContent)
                    }
                }

            val result = client.deleteAccount("token")

            assertNull(result.failure)
            assertEquals(2, calls)
            assertEquals(1, waits.size)
        }

    @Test
    fun `a profile the server refuses is reported with its status and not repeated`() =
        runTest {
            var calls = 0
            val (client, _) =
                client {
                    calls++
                    respond("""{"error":"maxHrBpm must be between 100 and 230"}""", HttpStatusCode.UnprocessableEntity)
                }

            val result = client.saveProfile("token", UserProfile(UnitSystem.METRIC, 99))

            assertEquals(ApiFailureKind.UNEXPECTED, result.failure?.kind)
            assertEquals(422, result.failure?.status)
            assertEquals(1, calls)
        }
}
