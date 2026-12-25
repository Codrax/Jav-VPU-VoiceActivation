package jav.va.android

import android.content.Context
import android.os.Build
import android.util.Log
import jav.va.ControlServer
import jav.va.LogLevel
import jav.va.ModelLoader
import jav.va.VaConfig
import jav.va.VaJson
import jav.va.VoiceActivationEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Process-wide owner of the engine, shared by the service and the debug activity. */
object EngineHolder {
    private const val TAG = "JavVA"
    private const val PREFS = "jav_va"
    private const val KEY_CONFIG = "config"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _engine = MutableStateFlow<VoiceActivationEngine?>(null)
    val engine: StateFlow<VoiceActivationEngine?> = _engine.asStateFlow()
    private var server: ControlServer? = null
    private var logJob: Job? = null

    @Synchronized
    fun start(context: Context) {
        if (_engine.value != null) return
        val app = context.applicationContext
        val config = loadConfig(app)
        val assets = app.assets
        val warnings = mutableListOf<String>()
        val loader = ModelLoader(
            read = { path -> runCatching { assets.open(path).use { it.readBytes() } }.getOrNull() },
            list = { dir -> assets.list(dir)?.toList() ?: emptyList() },
            log = { warnings += it },
        )
        val e = VoiceActivationEngine(
            initialConfig = config,
            audio = AndroidMicSource(),
            wake = loader.wakeWordDetector(),
            vad = loader.vad(),
            audioDispatcher = Dispatchers.IO,
            clock = System::currentTimeMillis,
        )
        logJob = scope.launch {
            e.logEvents.collect {
                when (it.level) {
                    LogLevel.ERROR -> Log.e(TAG, it.message)
                    LogLevel.WARN -> Log.w(TAG, it.message)
                    LogLevel.INFO -> Log.i(TAG, it.message)
                    LogLevel.DEBUG -> Log.d(TAG, it.message)
                }
            }
        }
        warnings.forEach { e.log(LogLevel.WARN, it) }
        server = ControlServer(e).also {
            try { it.start(config.controlHost, config.controlPort) }
            catch (ex: Exception) { e.log(LogLevel.ERROR, "Control API failed: ${ex.message}") }
        }
        e.start()
        _engine.value = e
    }

    @Synchronized
    fun stop() {
        val e = _engine.value ?: return
        _engine.value = null
        server?.stop(); server = null
        runBlocking { e.close() }
        logJob?.cancel()
    }

    fun loadConfig(context: Context): VaConfig {
        val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CONFIG, null)
        val cfg = json?.let { runCatching { VaJson.decodeFromString(VaConfig.serializer(), it) }.getOrNull() } ?: VaConfig()
        return if (cfg.deviceId.isBlank()) cfg.copy(deviceId = "${Build.MANUFACTURER} ${Build.MODEL}") else cfg
    }

    fun saveConfig(context: Context, config: VaConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_CONFIG, VaJson.encodeToString(VaConfig.serializer(), config)).apply()
    }
}
