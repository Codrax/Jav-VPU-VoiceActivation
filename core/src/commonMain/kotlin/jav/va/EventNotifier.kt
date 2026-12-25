package jav.va

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

/** Sends session events to the VPU, in order, off the audio thread. */
class EventNotifier(
    private val log: (LogLevel, String) -> Unit,
) : AutoCloseable {
    private val client = HttpClient(CIO) {
        install(HttpTimeout) {
            connectTimeoutMillis = 1_500
            requestTimeoutMillis = 3_000
        }
        expectSuccess = false
    }
    private val queue = Channel<Pair<VaConfig, VaEventPayload>>(64, BufferOverflow.DROP_OLDEST)
    private var job: Job? = null

    var sent = 0; private set
    var failed = 0; private set

    fun start(scope: CoroutineScope) {
        if (job != null) return
        job = scope.launch { for ((cfg, payload) in queue) deliver(cfg, payload) }
    }

    fun send(config: VaConfig, payload: VaEventPayload) {
        queue.trySend(config to payload)
    }

    private suspend fun deliver(cfg: VaConfig, payload: VaEventPayload) {
        val url = cfg.vpuEventUrl
        if (url.isBlank()) return
        // Wake events matter most: retry once quickly. Others are best-effort.
        val attempts = if (payload.event == "wake") 2 else 1
        repeat(attempts) { attempt ->
            val mark = TimeSource.Monotonic.markNow()
            try {
                val response = client.post(url) {
                    contentType(ContentType.Application.Json)
                    if (cfg.vpuAuthToken.isNotEmpty()) header("Authorization", "Bearer ${cfg.vpuAuthToken}")
                    setBody(VaJson.encodeToString(VaEventPayload.serializer(), payload))
                }
                val ms = mark.elapsedNow().inWholeMilliseconds
                if (response.status.isSuccess()) {
                    sent++
                    log(LogLevel.DEBUG, "→ VPU ${payload.event}: ${response.status.value} in ${ms}ms")
                    return
                }
                log(LogLevel.WARN, "→ VPU ${payload.event}: HTTP ${response.status.value} in ${ms}ms")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                log(LogLevel.WARN, "→ VPU ${payload.event} failed (${e::class.simpleName}: ${e.message})")
            }
            if (attempt < attempts - 1) delay(300)
        }
        failed++
    }

    override fun close() {
        job?.cancel()
        client.close()
    }
}
