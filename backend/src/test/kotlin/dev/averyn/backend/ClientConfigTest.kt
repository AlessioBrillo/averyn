package dev.averyn.backend

import dev.averyn.api.Api
import dev.averyn.api.ClientConfig
import dev.averyn.api.IdentityDeletion
import dev.averyn.backend.auth.OidcConfig
import dev.averyn.backend.consent.ConsentScope
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** The public configuration of the server (TDD-0011): what an app learns before it signs in. */
class ClientConfigTest {
    private val oidc =
        OidcConfig(
            issuer = "https://idp.example",
            audience = "averyn",
            clientId = "app",
            webClientId = "web",
            internalUrl = null,
        )

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun theConfigurationCarriesTheVersions() =
        testApplication {
            application {
                content()
                clientConfig(oidc, "https://style.example/style.json", "0.2.0")
            }

            val response = client.get("/v1/client-config")
            assertEquals(HttpStatusCode.OK, response.status)
            val config = json.decodeFromString(ClientConfig.serializer(), response.bodyAsText())
            assertEquals("https://idp.example", config.issuer)
            assertEquals(Api.API_VERSION, config.apiVersion)
            assertEquals("0.2.0", config.minClientVersion)
        }

    @Test
    fun withoutAMinimumThereIsNone() =
        testApplication {
            application {
                content()
                clientConfig(oidc, "https://style.example/style.json")
            }

            val config = json.decodeFromString(ClientConfig.serializer(), client.get("/v1/client-config").bodyAsText())
            assertNull(config.minClientVersion)
            assertEquals(Api.API_VERSION, config.apiVersion)
        }

    @Test
    fun itSaysWhatTheInstanceOffers() =
        testApplication {
            application {
                content()
                clientConfig(oidc, "https://style.example", social = false, consentScopes = emptySet())
            }
            val config = json.decodeFromString(ClientConfig.serializer(), client.get("/v1/client-config").bodyAsText())
            assertEquals(false, config.social)
            assertEquals(emptyList(), config.consentScopes)
        }

    @Test
    fun theOfferedConsentsAreReadStrictly() {
        // The band no longer computes a stress class: it is never asked for, even by an instance that names it.
        val offerable = ConsentScope.ALL - ConsentScope.STRESS_MONITORING
        assertEquals(offerable, ConsentScope.offeredBy(null))
        assertEquals(offerable, ConsentScope.offeredBy(" "))
        assertEquals(setOf("raw_signals"), ConsentScope.offeredBy("stress_monitoring,raw_signals"))
        assertEquals(emptySet(), ConsentScope.offeredBy("none"))
        assertEquals(setOf("rr_recording", "raw_signals"), ConsentScope.offeredBy("rr_recording, raw_signals"))
        assertFailsWith<IllegalArgumentException> { ConsentScope.offeredBy("rr-recording") }
        assertFailsWith<IllegalArgumentException> { ConsentScope.offeredBy("none,raw_signals") }
    }

    @Test
    fun theDeletionOfTheSignInIsOfferedOnlyOnTheOriginOfTheIssuer() =
        testApplication {
            val own = IdentityDeletion("https://idp.example/auth/v1/users/me", "extra")
            application {
                content()
                clientConfig(oidc, "https://style.example/style.json", identityDeletion = own)
            }
            val config = json.decodeFromString(ClientConfig.serializer(), client.get("/v1/client-config").bodyAsText())
            assertEquals(own, config.identityDeletion)
        }

    @Test
    fun anAddressElsewhereWouldLeakATokenSoItIsIgnored() =
        testApplication {
            application {
                content()
                clientConfig(
                    oidc,
                    "https://style.example/style.json",
                    identityDeletion = IdentityDeletion("https://idp.example.evil.test/me", "extra"),
                )
            }
            val config = json.decodeFromString(ClientConfig.serializer(), client.get("/v1/client-config").bodyAsText())
            assertNull(config.identityDeletion)
        }

    @Test
    fun aMinimumThatIsNotAVersionIsIgnored() =
        testApplication {
            application {
                content()
                clientConfig(oidc, "https://style.example/style.json", "not-a-version")
            }

            val config = json.decodeFromString(ClientConfig.serializer(), client.get("/v1/client-config").bodyAsText())
            // A configuration mistake must not take the server down: the minimum is simply not there.
            assertNull(config.minClientVersion)
        }

    @Test
    fun theLinksToTheDocumentsOfTheOperatorAreCarried() =
        testApplication {
            application {
                content()
                clientConfig(
                    oidc,
                    "https://style.example/style.json",
                    null,
                    "https://example.org/privacy",
                    " http://example.org/terms ",
                )
            }

            val config = json.decodeFromString(ClientConfig.serializer(), client.get("/v1/client-config").bodyAsText())
            assertEquals("https://example.org/privacy", config.privacyPolicyUrl)
            // Surrounding spaces of a value in an environment file are not part of the link.
            assertEquals("http://example.org/terms", config.termsUrl)
        }

    @Test
    fun withoutLinksThereAreNone() =
        testApplication {
            application {
                content()
                clientConfig(oidc, "https://style.example/style.json")
            }

            val config = json.decodeFromString(ClientConfig.serializer(), client.get("/v1/client-config").bodyAsText())
            assertNull(config.privacyPolicyUrl)
            assertNull(config.termsUrl)
        }

    @Test
    fun aLinkThatIsNotAnHttpUrlIsIgnoredBecauseTheWebAndTheAppsOpenIt() =
        testApplication {
            application {
                content()
                clientConfig(oidc, "https://style.example/style.json", null, "javascript:alert(1)", "/terms")
            }

            val config = json.decodeFromString(ClientConfig.serializer(), client.get("/v1/client-config").bodyAsText())
            assertNull(config.privacyPolicyUrl)
            assertNull(config.termsUrl)
        }

    @Test
    fun aLinkWithoutAHostOrWithAnotherSchemeIsIgnored() =
        testApplication {
            application {
                content()
                clientConfig(
                    oidc,
                    "https://style.example/style.json",
                    null,
                    "https:///privacy",
                    "ftp://example.org/terms",
                )
            }

            val config = json.decodeFromString(ClientConfig.serializer(), client.get("/v1/client-config").bodyAsText())
            assertNull(config.privacyPolicyUrl)
            assertNull(config.termsUrl)
        }
}
