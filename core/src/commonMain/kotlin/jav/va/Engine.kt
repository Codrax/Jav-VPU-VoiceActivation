package jav.va

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.TimeSource

/** Everything the debug UI shows, published once per 80 ms frame. */
data class EngineSnapshot(
    val running: Boolean = false,
    val error: String? = null,
    val audioName: String = "",
    val wakeInfo: String = "",
    val vadInfo: String = "",
    val wakeLabels: List<String> = emptyList(),
    val now: Long = 0,
    val state: VaState = VaState.LISTENING,
    val sessionId: String? = null,
    val keyword: String? = null,
    val sessionStartedAt: Long = 0,
    val lastSpeechAt: Long = 0,
    val continuationDeadline: Long = 0,
    val extendedUntil: Long = 0,
    val levelDb: Float = -100f,
    val vadProb: Float = 0f,
    val wakeScores: Map<String, Float> = emptyMap(),
    /** Oldest first, one value per frame. */
    val levelHistory: FloatArray = FloatArray(0),
    val vadHistory: FloatArray = FloatArray(0),
    val wakeHistory: Map<String, FloatArray> = emptyMap(),
    /** VaState ordinal per frame. */
    val stateHistory: FloatArray = FloatArray(0),
    val frames: Long = 0,
    val frameMs: Float = 0f,
    val maxFrameMs: Float = 0f,
    val eventsSent: Int = 0,
    val eventsFailed: Int = 0,
    val wakeCount: Int = 0,
)

/**
 * Reads audio, runs wake word + VAD on every 80 ms frame, drives the [SessionController]
 * and tells the VPU about session changes.
 *
 * Host apps (desktop, Android service) create it with platform audio + detectors and call [start].
 */
class VoiceActivationEngine(
    initialConfig: VaConfig,
    private val audio: AudioSource,
    private val wake: WakeWordDetector,
    private val vad: VoiceActivityDetector,
    /** Dispatcher for the blocking audio loop (Dispatchers.IO on JVM/Android). */
    private val audioDispatcher: CoroutineDispatcher,
    private val clock: () -> Long,
) {
    companion object {
        /** ~12 s of history in the debug graphs. */
        const val HISTORY_FRAMES = 150
        private const val MAX_LOG = 300
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sessionLock = Mutex()
    private val audioLock = Mutex()
    private val session = SessionController(initialConfig)
    private var recent = RingAudioBuffer(SAMPLE_RATE * initialConfig.recentAudioSeconds)
    /** The socket to the VPU: events out, audio on request, the brain's session commands back. */
    val vpu = VpuLink({ _config.value.vpuUrl }, { _config.value.deviceId }, { ms -> recentAudio(ms) }, ::onCommand, ::log)
    private var loopJob: Job? = null
    private var lastWakeAt = Long.MIN_VALUE / 2
    private var wakeCount = 0

    private val _config = MutableStateFlow(initialConfig)
    val config: StateFlow<VaConfig> = _config.asStateFlow()

    private val _snapshot = MutableStateFlow(
        EngineSnapshot(audioName = audio.name, wakeInfo = wake.description, vadInfo = vad.description, wakeLabels = wake.labels)
    )
    val snapshot: StateFlow<EngineSnapshot> = _snapshot.asStateFlow()

    private val _log = MutableStateFlow<List<LogEntry>>(emptyList())
    /** Newest last, capped. For the debug UI. */
    val log: StateFlow<List<LogEntry>> = _log.asStateFlow()
    private val _logEvents = MutableSharedFlow<LogEntry>(extraBufferCapacity = 256)
    /** Live stream of log lines. For headless hosts printing to stdout / logcat. */
    val logEvents: SharedFlow<LogEntry> = _logEvents.asSharedFlow()

    private val levelHist = FloatHistory(HISTORY_FRAMES, -100f)
    private val vadHist = FloatHistory(HISTORY_FRAMES)
    private val stateHist = FloatHistory(HISTORY_FRAMES)
    private val wakeHist = wake.labels.associateWith { FloatHistory(HISTORY_FRAMES) }

    val isRunning: Boolean get() = loopJob?.isActive == true

    fun log(level: LogLevel, message: String) {
        val entry = LogEntry(clock(), level, message)
        _log.update { (it + entry).takeLast(MAX_LOG) }
        _logEvents.tryEmit(entry)
    }

    fun start() {
        if (isRunning) return
        vpu.start(scope)
        log(LogLevel.INFO, "Starting: audio=${audio.name}, wake=${wake.description}, vad=${vad.description}")
        _config.value.let { c -> log(LogLevel.INFO, "wake thresholds: " + wake.labels
            .joinToString { "$it ${if (c.wakeWordOn(it)) c.thresholdFor(it).fmt(2) else "off"}" }) }
        loopJob = scope.launch(audioDispatcher) { runLoop() }
    }

    suspend fun stop() {
        loopJob?.cancelAndJoin()
        loopJob = null
        dispatch(sessionLock.withLock { session.end(clock(), SleepReason.STOPPED) })
        _snapshot.update { it.copy(running = false, state = VaState.LISTENING, sessionId = null) }
        log(LogLevel.INFO, "Stopped")
    }

    /** Stops and releases the models. The engine cannot be restarted afterwards. */
    suspend fun close() {
        stop()
        vpu.close()
        wake.close()
        vad.close()
        scope.cancel()
    }

    fun updateConfig(newConfig: VaConfig) {
        val old = _config.value
        _config.value = newConfig
        if (newConfig.recentAudioSeconds != old.recentAudioSeconds) {
            scope.launch { audioLock.withLock { recent = RingAudioBuffer(SAMPLE_RATE * newConfig.recentAudioSeconds) } }
        }
        log(LogLevel.INFO, "Config updated")
    }

    // ---- Commands (control API, debug UI) ----

    suspend fun manualWake(source: WakeSource = WakeSource.MANUAL) =
        command { session.wake(clock(), source) }

    suspend fun extend(ms: Long) = command { session.extend(clock(), ms) }

    suspend fun end(reason: SleepReason = SleepReason.ENDED_MANUALLY) = command { session.end(clock(), reason) }
    /** "Done talking" (Javy's orbs tapped while the owner talks): the utterance ends now. */
    suspend fun doneTalking() = command { session.doneTalking(clock()) }

    private suspend fun command(block: () -> List<SessionEvent>): StatusDto {
        val events = sessionLock.withLock {
            session.config = _config.value
            block()
        }
        dispatch(events)
        publishSessionFields()
        return status()
    }

    suspend fun status(): StatusDto = sessionLock.withLock {
        StatusDto(
            deviceId = _config.value.deviceId,
            running = isRunning,
            state = session.state,
            sessionId = session.sessionId,
            keyword = session.keyword,
            now = clock(),
            sessionStartedAt = session.sessionId?.let { session.startedAt },
            lastSpeechAt = session.sessionId?.let { session.lastSpeechAt },
            continuationDeadline = session.continuationDeadline.takeIf { it > 0 },
            extendedUntil = session.extendedUntil.takeIf { it > 0 },
            wakeModels = wake.labels,
            vad = vad.description,
        )
    }

    /** The brain's session commands, through the VPU: extend {ms} · end · wake. */
    private suspend fun onCommand(o: kotlinx.serialization.json.JsonObject) {
        when (o["type"]?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }) {
            "extend" -> (o["ms"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()?.takeIf { it > 0 }?.let { extend(it) }
            "end" -> end(SleepReason.ENDED_BY_API)
            "wake" -> manualWake(WakeSource.API)
        }
    }

    /**
     * Every 80 ms frame (16 kHz mono PCM, a copy) while the mic runs: voice notes (Javy) record from here, so the mic stays
     * this engine's alone and the wake word still works while recording ("stop recording"). Called on the audio thread: keep it quick.
     */
    @Volatile var audioTap: ((ShortArray) -> Unit)? = null

    /** The last [ms] of audio (capped by the buffer size), as 16 kHz mono PCM. */
    suspend fun recentAudio(ms: Long): ShortArray {
        val samples = (ms.coerceAtLeast(0) * SAMPLE_RATE / 1000).toInt()
        return audioLock.withLock { recent.latest(samples) }
    }

    // ---- Audio loop ----

    private suspend fun runLoop() {
        val frame = ShortArray(FRAME_SAMPLES)
        try {
            audio.start()
            _snapshot.update { it.copy(running = true, error = null) }
            log(LogLevel.INFO, "Listening on ${audio.name}")
            while (currentCoroutineContext().isActive) {
                if (!audio.readFully(frame)) {
                    log(LogLevel.WARN, "Audio stream ended")
                    break
                }
                processFrame(frame)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            log(LogLevel.ERROR, "Audio loop failed: ${e::class.simpleName}: ${e.message}")
            _snapshot.update { it.copy(error = "${e::class.simpleName}: ${e.message}") }
        } finally {
            try { audio.stop() } catch (_: Exception) {}
            _snapshot.update { it.copy(running = false) }
        }
    }

    // Near misses (owner: "I said jay like 10 times and it heard me twice"): a score that rose past 0.25 and fell back without a
    // wake is logged with its peak and the threshold, so the thresholds can be set from what was really heard.
    private val peaks = HashMap<String, Float>()
    private fun nearMisses(scores: Map<String, Float>, cfg: VaConfig, now: Long) {
        for ((label, v) in scores) {
            if (!cfg.wakeWordOn(label)) continue
            val p = peaks[label] ?: 0f
            if (v > p) { peaks[label] = v; continue }
            if (v < 0.1f && p > 0f) {
                peaks[label] = 0f
                val thr = cfg.thresholdFor(label)
                if (p >= 0.25f && p < thr && now - lastWakeAt > 2_000) log(LogLevel.INFO, "near miss: \"$label\" peaked at ${p.fmt(2)} (needs ${thr.fmt(2)})")
            }
        }
    }

    private suspend fun processFrame(frame: ShortArray) {
        val mark = TimeSource.Monotonic.markNow()
        audioLock.withLock { recent.write(frame) }
        audioTap?.let { tap -> runCatching { tap(frame.copyOf()) } }

        val level = AudioMath.dbfs(frame)
        val vadProb = vad.process(frame)
        val scores = wake.process(frame)
        val now = clock()
        val cfg = _config.value

        val events = sessionLock.withLock {
            session.config = cfg
            val out = mutableListOf<SessionEvent>()
            val hit = scores.entries.filter { cfg.wakeWordOn(it.key) && it.value >= cfg.thresholdFor(it.key) }.maxByOrNull { it.value }
            if (hit != null && now - lastWakeAt >= cfg.wakeCooldownMs) {
                lastWakeAt = now
                wakeCount++
                out += session.wake(now, WakeSource.WAKEWORD, hit.key, hit.value)
            }
            out += session.onAudio(now, vadProb >= cfg.vadThreshold)
            out
        }
        dispatch(events)

        levelHist.push(level)
        vadHist.push(vadProb)
        stateHist.push(session.state.ordinal.toFloat())
        for ((label, h) in wakeHist) h.push(scores[label] ?: 0f)
        nearMisses(scores, cfg, now)

        val frameMs = mark.elapsedNow().inWholeMicroseconds / 1000f
        _snapshot.update { s ->
            s.copy(
                running = true,
                now = now,
                levelDb = level,
                vadProb = vadProb,
                wakeScores = scores,
                levelHistory = levelHist.snapshot(),
                vadHistory = vadHist.snapshot(),
                stateHistory = stateHist.snapshot(),
                wakeHistory = wakeHist.mapValues { it.value.snapshot() },
                frames = s.frames + 1,
                frameMs = frameMs,
                maxFrameMs = maxOf(s.maxFrameMs * 0.995f, frameMs),
                eventsSent = vpu.sent,
                eventsFailed = vpu.failed,
                wakeCount = wakeCount,
            )
        }
        publishSessionFields()
    }

    private suspend fun publishSessionFields() {
        val (state, id, kw, started, speech, deadline, ext) = sessionLock.withLock {
            SessionFields(session.state, session.sessionId, session.keyword, session.startedAt,
                session.lastSpeechAt, session.continuationDeadline, session.extendedUntil)
        }
        _snapshot.update {
            it.copy(now = clock(), state = state, sessionId = id, keyword = kw, sessionStartedAt = started,
                lastSpeechAt = speech, continuationDeadline = deadline, extendedUntil = ext)
        }
    }

    private data class SessionFields(
        val state: VaState, val id: String?, val keyword: String?, val startedAt: Long,
        val lastSpeechAt: Long, val deadline: Long, val extendedUntil: Long,
    )

    private fun dispatch(events: List<SessionEvent>) {
        if (events.isEmpty()) return
        val cfg = _config.value
        for (e in events) {
            val base = VaEventPayload(
                event = "", sessionId = e.sessionId, deviceId = cfg.deviceId, timestamp = e.at,
                state = VaState.LISTENING,
            )
            val payload = when (e) {
                is SessionEvent.Woke -> {
                    val what = e.keyword?.let { "\"$it\" (${(e.score ?: 0f).fmt(2)})" } ?: e.source.name.lowercase()
                    log(LogLevel.INFO, if (e.rewake) "Re-woken by $what" else "WAKE by $what · session ${e.sessionId}")
                    base.copy(event = "wake", state = VaState.ACTIVE, source = e.source, keyword = e.keyword,
                        score = e.score, rewake = e.rewake, recentAudioMs = cfg.recentAudioSeconds * 1000L)
                }
                is SessionEvent.SpeechEnded -> {
                    log(LogLevel.INFO, "User stopped talking · open for ${((e.continuationDeadline - e.at) / 1000.0).fmt(1)}s")
                    base.copy(event = "speech_end", state = VaState.CONTINUATION, continuationDeadline = e.continuationDeadline)
                }
                is SessionEvent.SpeechResumed -> {
                    log(LogLevel.INFO, "User continued talking")
                    base.copy(event = "speech_resume", state = VaState.ACTIVE)
                }
                is SessionEvent.Extended -> {
                    log(LogLevel.INFO, "Session extended until +${((e.until - e.at) / 1000.0).fmt(1)}s")
                    base.copy(event = "extended", state = session.state, extendedUntil = e.until)
                }
                is SessionEvent.Slept -> {
                    log(LogLevel.INFO, "SLEEP (${e.reason.name.lowercase()}) · session ${e.sessionId}")
                    base.copy(event = "sleep", state = VaState.LISTENING, reason = e.reason)
                }
            }
            vpu.send(payload)
        }
    }
}
