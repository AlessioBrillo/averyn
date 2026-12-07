package dev.averyn.backend

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.metrics.micrometer.MicrometerMetrics
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.ContentTransformationException
import io.ktor.server.plugins.NotFoundException
import io.ktor.server.plugins.callid.CallId
import io.ktor.server.plugins.callid.callIdMdc
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

private const val UNHANDLED_FRAMES_LOGGED = 6

/** A share token opens an activity and a handle names a person: neither belongs in a log line. */
private val SECRET_SEGMENT = Regex("^(/v1/shared/|/v1/users/by-handle/)[^/]+")

internal fun redactedPath(path: String): String = SECRET_SEGMENT.replace(path) { it.groupValues[1] + "-" }

/**
 * ADR-0009: request ids in logs, Prometheus metrics, liveness and readiness probes.
 * `/health` = process is up. `/ready` = dependencies ([isReady]) are reachable.
 * `/metrics` must only be exposed on the internal network (see infrastructure/compose).
 */
fun Application.observability(isReady: () -> Boolean) {
    val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)

    install(CallId) {
        header("X-Request-Id")
        generate { UUID.randomUUID().toString() }
        replyToHeader("X-Request-Id")
    }
    install(CallLogging) {
        callIdMdc("request_id")
        format { call ->
            "${call.response.status()?.value} ${call.request.httpMethod.value} ${redactedPath(call.request.path())}"
        }
    }
    install(MicrometerMetrics) { this.registry = registry }

    // An exception nobody handled would reach the engine, which logs it with its message, and a message can carry
    // user content (a path, a parsed value). Here it is logged by class and call site only, and the client gets a
    // fixed body. The ones Ktor maps to a 4xx itself, and a cancelled call, pass through untouched.
    intercept(ApplicationCallPipeline.Monitoring) {
        try {
            proceed()
        } catch (e: Throwable) {
            if (e is CancellationException ||
                e is BadRequestException ||
                e is NotFoundException ||
                e is ContentTransformationException
            ) {
                throw e
            }
            call.application.log.error(
                "unhandled {} at {}",
                e::class.qualifiedName,
                e.stackTrace.take(UNHANDLED_FRAMES_LOGGED).joinToString(" < "),
            )
            call.respond(HttpStatusCode.InternalServerError, mapOf("error" to "internal error"))
        }
    }

    routing {
        get("/health") { call.respond(HttpStatusCode.OK, mapOf("status" to "ok")) }
        get("/ready") {
            if (isReady()) {
                call.respond(HttpStatusCode.OK, mapOf("status" to "ready"))
            } else {
                call.respond(HttpStatusCode.ServiceUnavailable, mapOf("status" to "unavailable"))
            }
        }
        get("/metrics") { call.respondText(registry.scrape()) }
    }
}
