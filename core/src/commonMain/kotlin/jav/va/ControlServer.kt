package jav.va

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing

/**
 * HTTP control API, used by the VPU and the AI brain. See PROTOCOL.md.
 *
 *   GET  /health
 *   GET  /status
 *   POST /session/wake              – wake without the wake word
 *   POST /session/extend?ms=30000   – keep the session open (or body {"ms":30000})
 *   POST /session/end
 *   GET  /audio/recent?ms=20000     – WAV of the last N ms (pre-roll for the VPU)
 */
class ControlServer(private val va: VoiceActivationEngine) {
    private var server: EmbeddedServer<*, *>? = null

    fun start(host: String, port: Int) {
        server = embeddedServer(CIO, port = port, host = host) {
            install(ContentNegotiation) { json(VaJson) }
            routing {
                get("/health") { call.respondText("ok") }
                get("/status") { if (authorized()) call.respond(va.status()) }
                post("/session/wake") { if (authorized()) call.respond(va.manualWake(WakeSource.API)) }
                post("/session/end") { if (authorized()) call.respond(va.end(SleepReason.ENDED_BY_API)) }
                post("/session/extend") {
                    if (!authorized()) return@post
                    val ms = call.request.queryParameters["ms"]?.toLongOrNull()
                        ?: call.receiveText().takeIf { it.isNotBlank() }?.let {
                            runCatching { VaJson.decodeFromString(ExtendRequest.serializer(), it).ms }.getOrNull()
                        }
                    if (ms == null || ms <= 0) {
                        call.respondText("expected ?ms=<positive> or {\"ms\":<positive>}", status = HttpStatusCode.BadRequest)
                        return@post
                    }
                    val status = va.extend(ms)
                    if (status.sessionId == null) call.respond(HttpStatusCode.Conflict, status) else call.respond(status)
                }
                get("/audio/recent") {
                    if (!authorized()) return@get
                    val ms = call.request.queryParameters["ms"]?.toLongOrNull()
                        ?: (va.config.value.recentAudioSeconds * 1000L)
                    call.respondBytes(Wav.encode(va.recentAudio(ms)), ContentType("audio", "wav"))
                }
            }
        }.start(wait = false)
        va.log(LogLevel.INFO, "Control API on http://$host:$port")
    }

    private suspend fun io.ktor.server.routing.RoutingContext.authorized(): Boolean {
        val token = va.config.value.controlToken
        if (token.isEmpty() || call.request.headers["Authorization"] == "Bearer $token") return true
        call.respond(HttpStatusCode.Unauthorized)
        return false
    }

    fun stop() {
        server?.stop(200, 1_000)
        server = null
    }
}
