package ch.teamorg

import ch.teamorg.infra.DatabaseFactory
import ch.teamorg.infra.startBillingJobs
import ch.teamorg.infra.startMaterialisationJob
import ch.teamorg.infra.startReminderSchedulerJob
import ch.teamorg.infra.startSwissVolleySyncJob
import ch.teamorg.plugins.*
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.plugins.statuspages.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.sentry.Sentry
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.UUID

fun main(args: Array<String>): Unit = io.ktor.server.netty.EngineMain.main(args)

private val logger = LoggerFactory.getLogger("Application")

// Ktor 3.3.3 throws a plain IOException when a multipart part exceeds the receiveMultipart(formFieldLimit)
// cap. The text differs by whether the part declares a Content-Length (MultipartKt) or not (ByteChannelScanner).
private val MULTIPART_LIMIT_MESSAGES = listOf(
    "Multipart content length exceeds limit",
    "bytes exceeded while searching for"
)

private suspend fun respondInternalServerError(call: ApplicationCall, cause: Throwable) {
    // Correlation id lets support match a user's error to the server log without
    // ever putting exception type, message or stack trace on the wire, as those leak
    // library versions, file paths, SQL fragments and occasionally secrets.
    val errorId = UUID.randomUUID().toString()
    Sentry.withScope { scope ->
        scope.setTag("errorId", errorId)
        logger.error("Unhandled exception [errorId=$errorId] ${call.request.local.method.value} ${call.request.path()}", cause)
    }
    call.respondText(
        text = "Internal server error (ref: $errorId)",
        status = HttpStatusCode.InternalServerError
    )
}

fun Application.module() {
    configureSentry()
    verifyJwtSecretStrength()
    DatabaseFactory.init(environment.config)

    install(StatusPages) {
        // Ktor has no dedicated exception for a multipart part over the receiveMultipart(formFieldLimit)
        // cap: the parser throws a plain IOException, so the message is the only discriminator.
        exception<IOException> { call, cause ->
            if (MULTIPART_LIMIT_MESSAGES.any { cause.message?.contains(it) == true }) {
                call.respondText("Datei zu gross", status = HttpStatusCode.PayloadTooLarge)
            } else {
                respondInternalServerError(call, cause)
            }
        }
        exception<Throwable> { call, cause -> respondInternalServerError(call, cause) }
    }

    configureForwardedHeaders()
    configureSecurityHeaders()
    configureRateLimiting()
    configureKoin()
    configureSerialization()
    configureStaticFiles()
    configureAuth()
    configureRouting()
    startMaterialisationJob()
    startReminderSchedulerJob()
    startSwissVolleySyncJob()
    startBillingJobs()
}
