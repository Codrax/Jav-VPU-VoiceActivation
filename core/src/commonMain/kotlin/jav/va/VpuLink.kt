package jav.va

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Voice activation's WebSocket to the VPU (`ws://…:7710/va`, see PROTOCOL.md). VA opens it and keeps it alive,
 * reconnecting with backoff. Over it:
 *   VA → VPU  {"type":"hello","deviceId"} · {"type":"event","payload":{…}} · binary audio replies
 *   VPU → VA  {"type":"audio","id","ms"} · {"type":"extend","ms"} · {"type":"end"} · {"type":"wake"}
 * Audio reply: 8 bytes request id (big-endian) + 16-bit little-endian PCM, the last ms up to now. No HTTP port:
 * the audio still only lives in RAM and only goes to the VPU that asks for it.
 */
class VpuLink(
    private val url: () -> String,
    private val deviceId: () -> String,
    private val recentAudio: suspend (Long) -> ShortArray,
    private val onCommand: suspend (JsonObject) -> Unit,
    private val log: (LogLevel, String) -> Unit,
) : AutoCloseable {
    private val client = HttpClient(CIO) { install(WebSockets) { pingIntervalMillis = 20_000 } }
    /** Events while the VPU is away: the newest are kept. */
    private val queue = Channel<VaEventPayload>(64, BufferOverflow.DROP_OLDEST)
    private val sendLock = Mutex()
    private var job: Job? = null
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    var sent = 0; private set
    var failed = 0; private set

    fun start(scope: CoroutineScope) {
        if (job != null) return
        job = scope.launch { run(scope) }
    }

    fun send(payload: VaEventPayload) { if (url().isNotBlank()) queue.trySend(payload) else failed++ }

    private suspend fun run(scope: CoroutineScope) {
        var backoff = 1_000L
        var failing = false
        while (true) {
            val target = url().trim()
            if (target.isEmpty()) { delay(2_000); continue }
            try {
                val ws = client.webSocketSession(target)
                _connected.value = true
                log(LogLevel.INFO, "Connected to the VPU at $target")
                failing = false; backoff = 1_000L
                suspend fun out(f: Frame) = sendLock.withLock { ws.send(f) }
                out(Frame.Text(buildJsonObject { put("type", JsonPrimitive("hello")); put("deviceId", JsonPrimitive(deviceId())) }.toString()))
                val sender = scope.launch {
                    for (p in queue) {
                        val o = buildJsonObject { put("type", JsonPrimitive("event")); put("payload", VaJson.encodeToJsonElement(VaEventPayload.serializer(), p)) }
                        out(Frame.Text(o.toString())); sent++
                        log(LogLevel.DEBUG, "→ VPU ${p.event}")
                    }
                }
                try {
                    for (f in ws.incoming) if (f is Frame.Text) {
                        val o = runCatching { VaJson.parseToJsonElement(f.readText()).jsonObject }.getOrNull() ?: continue
                        if (o["type"]?.jsonPrimitive?.content == "audio") {
                            val id = o["id"]?.jsonPrimitive?.longOrNull ?: continue
                            val pcm = recentAudio(o["ms"]?.jsonPrimitive?.longOrNull ?: 0)
                            out(Frame.Binary(true, audioFrame(id, pcm)))
                        } else onCommand(o)
                    }
                } finally { sender.cancel(); _connected.value = false }
                log(LogLevel.WARN, "VPU connection closed")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (!failing) { failing = true; log(LogLevel.WARN, "VPU at $target not reachable (${e.message}); retrying quietly") }
            }
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(15_000)
        }
    }

    private fun audioFrame(id: Long, pcm: ShortArray): ByteArray {
        val b = ByteArray(8 + pcm.size * 2)
        for (i in 0 until 8) b[i] = (id ushr (56 - 8 * i)).toByte()
        for (i in pcm.indices) { val v = pcm[i].toInt(); b[8 + 2 * i] = v.toByte(); b[9 + 2 * i] = (v shr 8).toByte() }
        return b
    }

    override fun close() { job?.cancel(); client.close() }
}
