package jav.va.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import jav.va.ControlServer
import jav.va.LogLevel
import jav.va.ModelLoader
import jav.va.VaConfig
import jav.va.VaJson
import jav.va.VoiceActivationEngine
import jav.va.debugui.VaDebugScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetAddress
import java.time.LocalTime
import kotlin.system.exitProcess

private const val USAGE = """
Jav voice activation (wake word → VPU)

  --debug-ui            open the realtime debug window
  --config <file>       JSON config (default: ./va-config.json if present)
  --models <dir>        model folder (default: ./models)
  --device <name>       capture device (substring match)
  --wav <file>          use a 16 kHz mono WAV instead of the mic (testing)
  --list-devices        list capture devices and exit
  --vpu-url <url>       override vpuEventUrl ("" disables sending)
  --port <port>         override controlPort
  --render-png <file>   after 6 s, render the debug UI offscreen to a PNG and exit (CI / docs)
"""

fun main(args: Array<String>) {
    val opts = parseArgs(args)
    if ("help" in opts) { println(USAGE.trimIndent()); return }
    if ("list-devices" in opts) {
        JavaSoundAudioSource.captureMixers().forEach { println("${it.name}  —  ${it.description}") }
        return
    }

    val configFile = File(opts["config"] ?: "va-config.json")
    var config = if (configFile.isFile) VaJson.decodeFromString(VaConfig.serializer(), configFile.readText()) else VaConfig()
    if (config.deviceId.isBlank()) config = config.copy(deviceId = runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("desktop"))
    opts["vpu-url"]?.let { config = config.copy(vpuEventUrl = it) }
    opts["port"]?.toIntOrNull()?.let { config = config.copy(controlPort = it) }

    val modelDir = File(opts["models"] ?: "models")
    val startupLog = mutableListOf<String>()
    val loader = ModelLoader(
        read = { File(modelDir, it).takeIf(File::isFile)?.readBytes() },
        list = { File(modelDir, it).list()?.toList() ?: emptyList() },
        log = { startupLog += it },
    )

    val engine = VoiceActivationEngine(
        initialConfig = config,
        audio = opts["wav"]?.let { WavFileAudioSource(File(it)) } ?: JavaSoundAudioSource(opts["device"]),
        wake = loader.wakeWordDetector(),
        vad = loader.vad(),
        audioDispatcher = Dispatchers.IO,
        clock = System::currentTimeMillis,
    )
    startupLog.forEach { engine.log(LogLevel.WARN, it) }
    engine.log(LogLevel.INFO, "Models from ${modelDir.absolutePath}" + if (configFile.isFile) ", config ${configFile.absolutePath}" else "")

    val server = ControlServer(engine)
    try {
        server.start(config.controlHost, config.controlPort)
    } catch (e: Exception) {
        engine.log(LogLevel.ERROR, "Control API failed to start on port ${config.controlPort}: ${e.message}")
    }
    engine.start()

    val shutdown = Thread {
        server.stop()
        runBlocking { engine.close() }
    }
    Runtime.getRuntime().addShutdownHook(shutdown)

    opts["render-png"]?.let { out ->
        Thread.sleep(6_000)
        val scene = androidx.compose.ui.ImageComposeScene(760, 1400, androidx.compose.ui.unit.Density(1f)) { VaDebugScreen(engine) }
        scene.render(0)
        val img = scene.render(1_000_000_000)
        File(out).writeBytes(img.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)!!.bytes)
        scene.close()
        println("Rendered $out")
        exitProcess(0)
    }

    if ("debug-ui" in opts) {
        application {
            Window(
                onCloseRequest = ::exitApplication,
                title = "Jav · Voice Activation · debug",
                state = rememberWindowState(width = 760.dp, height = 980.dp),
            ) {
                VaDebugScreen(engine, onConfigChange = { saveConfig(configFile, it) })
            }
        }
        exitProcess(0)
    } else {
        runBlocking {
            launch {
                engine.logEvents.collect { e ->
                    println("${LocalTime.now().toString().take(12)} ${e.level.name.padEnd(5)} ${e.message}")
                }
            }
            awaitCancellation()
        }
    }
}

private fun saveConfig(file: File, config: VaConfig) {
    val pretty = kotlinx.serialization.json.Json(from = VaJson) { prettyPrint = true }
    file.writeText(pretty.encodeToString(VaConfig.serializer(), config))
}

private fun parseArgs(args: Array<String>): Map<String, String> {
    val out = mutableMapOf<String, String>()
    var i = 0
    val flags = setOf("debug-ui", "list-devices", "help")
    while (i < args.size) {
        val key = args[i].removePrefix("--").removePrefix("-")
        if (key in flags || key == "h") { out[if (key == "h") "help" else key] = "true"; i++; continue }
        out[key] = args.getOrElse(i + 1) { "" }
        i += 2
    }
    return out
}
