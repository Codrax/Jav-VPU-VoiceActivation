package jav.va.debugui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jav.va.EngineSnapshot
import jav.va.LogEntry
import jav.va.LogLevel
import jav.va.VaConfig
import jav.va.VaState
import jav.va.VoiceActivationEngine
import jav.va.fmt
import kotlinx.coroutines.launch

private val Listening = Color(0xFF7A8290)
private val Active = Color(0xFF3DDC84)
private val Continuation = Color(0xFFFFB300)
private val Vad = Color(0xFF4FC3F7)
private val Level = Color(0xFF9E9E9E)
private val WakePalette = listOf(Color(0xFFFF5370), Color(0xFFC792EA), Color(0xFFF78C6C), Color(0xFF89DDFF))

private fun stateColor(s: VaState) = when (s) {
    VaState.LISTENING -> Listening
    VaState.ACTIVE -> Active
    VaState.CONTINUATION -> Continuation
}

/**
 * Realtime debug view of the voice-activation engine. Shared by the desktop window and the
 * Android debug APK. [onConfigChange] lets the host persist edited config.
 */
@Composable
fun VaDebugScreen(
    engine: VoiceActivationEngine,
    modifier: Modifier = Modifier,
    onConfigChange: (VaConfig) -> Unit = {},
    hostActions: @Composable () -> Unit = {},
) {
    val snap by engine.snapshot.collectAsState()
    val log by engine.log.collectAsState()
    val config by engine.config.collectAsState()
    val scope = rememberCoroutineScope()

    MaterialTheme(colorScheme = darkColorScheme()) {
        Surface(modifier.fillMaxSize()) {
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item { Spacer(Modifier.height(4.dp)) }
                item { StatusCard(snap) }
                item { MetersCard(snap, config) }
                item { GraphCard(snap, config) }
                item {
                    Controls(
                        onWake = { scope.launch { engine.manualWake() } },
                        onExtend = { ms -> scope.launch { engine.extend(ms) } },
                        onEnd = { scope.launch { engine.end() } },
                        hostActions = hostActions,
                    )
                }
                item { StatsCard(snap, config) }
                item {
                    ConfigCard(config) {
                        engine.updateConfig(it)
                        onConfigChange(it)
                    }
                }
                item { Text("Log", style = MaterialTheme.typography.titleSmall) }
                items(log.asReversed().take(150)) { LogRow(it) }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

@Composable
private fun StatusCard(s: EngineSnapshot) {
    val color = stateColor(s.state)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(14.dp).clip(CircleShape).background(if (s.running) color else Color.DarkGray))
                Spacer(Modifier.width(10.dp))
                Text(s.state.name, color = color, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                Spacer(Modifier.weight(1f))
                Text(if (s.running) "mic on" else "mic off", color = if (s.running) Active else Color.Gray, fontSize = 13.sp)
            }
            Spacer(Modifier.height(6.dp))
            val detail = when (s.state) {
                VaState.LISTENING -> "Waiting for wake word"
                VaState.ACTIVE -> "User talking · silence ${((s.now - s.lastSpeechAt).coerceAtLeast(0) / 1000.0).fmt(1)}s"
                VaState.CONTINUATION -> "Open for follow-ups · closes in ${((s.continuationDeadline - s.now).coerceAtLeast(0) / 1000.0).fmt(1)}s"
            }
            Text(detail, fontSize = 15.sp)
            if (s.sessionId != null) {
                val ext = if (s.extendedUntil > s.now) " · extended +${((s.extendedUntil - s.now) / 1000.0).fmt(0)}s" else ""
                Text(
                    "session ${s.sessionId} · ${s.keyword ?: "manual"} · ${((s.now - s.sessionStartedAt) / 1000.0).fmt(1)}s$ext",
                    fontSize = 12.sp, color = Color.Gray, fontFamily = FontFamily.Monospace,
                )
            }
            s.error?.let { Text("Error: $it", color = Color(0xFFFF5370), fontSize = 13.sp) }
        }
    }
}

@Composable
private fun MetersCard(s: EngineSnapshot, cfg: VaConfig) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Meter("Level", ((s.levelDb + 90f) / 90f).coerceIn(0f, 1f), "${s.levelDb.fmt(0)} dBFS", Level, null)
            Meter("Voice", s.vadProb, s.vadProb.fmt(2), Vad, cfg.vadThreshold)
            s.wakeLabels.forEachIndexed { i, label ->
                val v = s.wakeScores[label] ?: 0f
                Meter(label, v, v.fmt(3), WakePalette[i % WakePalette.size], cfg.thresholdFor(label))
            }
            if (s.wakeLabels.isEmpty()) Text("No wake-word model loaded: only manual / API wake", color = Continuation, fontSize = 13.sp)
        }
    }
}

@Composable
private fun Meter(label: String, value: Float, text: String, color: Color, threshold: Float?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(96.dp), fontSize = 13.sp, maxLines = 1)
        Canvas(Modifier.weight(1f).height(14.dp)) {
            drawRoundRect(Color(0xFF2A2E35), size = size, cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f))
            val hit = threshold != null && value >= threshold
            drawRoundRect(
                if (hit) color else color.copy(alpha = 0.6f),
                size = Size(size.width * value.coerceIn(0f, 1f), size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(4f),
            )
            if (threshold != null) {
                val x = size.width * threshold
                drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), strokeWidth = 2f)
            }
        }
        Text(text, Modifier.width(84.dp).padding(start = 8.dp), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun GraphCard(s: EngineSnapshot, cfg: VaConfig) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("Last ${(s.levelHistory.size * 80 / 1000.0).fmt(0)} s", style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(8.dp))
            Canvas(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF15181D))) {
                val n = s.levelHistory.size
                if (n < 2) return@Canvas
                val dx = size.width / (n - 1)
                // Session state as background bands.
                s.stateHistory.forEachIndexed { i, st ->
                    if (st > 0f) {
                        val c = if (st >= 2f) Continuation else Active
                        drawRect(c.copy(alpha = 0.13f), Offset(i * dx - dx / 2, 0f), Size(dx, size.height))
                    }
                }
                fun series(values: FloatArray, color: Color, width: Float, norm: (Float) -> Float) {
                    val p = Path()
                    values.forEachIndexed { i, v ->
                        val y = size.height * (1f - norm(v).coerceIn(0f, 1f))
                        if (i == 0) p.moveTo(0f, y) else p.lineTo(i * dx, y)
                    }
                    drawPath(p, color, style = Stroke(width))
                }
                fun thresholdLine(t: Float, color: Color) {
                    val y = size.height * (1f - t)
                    drawLine(color.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), 1.5f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
                }
                series(s.levelHistory, Level.copy(alpha = 0.6f), 1.5f) { (it + 90f) / 90f }
                series(s.vadHistory, Vad, 2f) { it }
                thresholdLine(cfg.vadThreshold, Vad)
                s.wakeLabels.forEachIndexed { i, label ->
                    val c = WakePalette[i % WakePalette.size]
                    s.wakeHistory[label]?.let { series(it, c, 2.5f) { v -> v } }
                    thresholdLine(cfg.thresholdFor(label), c)
                }
            }
            Spacer(Modifier.height(6.dp))
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Legend("level", Level); Legend("voice", Vad)
                s.wakeLabels.forEachIndexed { i, l -> Legend(l, WakePalette[i % WakePalette.size]) }
                Legend("active", Active); Legend("continuation", Continuation)
            }
        }
    }
}

@Composable
private fun Legend(text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        Text(text, fontSize = 11.sp, color = Color.LightGray)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Controls(onWake: () -> Unit, onExtend: (Long) -> Unit, onEnd: () -> Unit, hostActions: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Button(onClick = onWake) { Text("Wake") }
        OutlinedButton(onClick = { onExtend(30_000) }) { Text("Extend +30s") }
        OutlinedButton(onClick = { onExtend(120_000) }) { Text("+2 min") }
        OutlinedButton(onClick = onEnd) { Text("End session") }
        hostActions()
    }
}

@Composable
private fun StatsCard(s: EngineSnapshot, cfg: VaConfig) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            val lines = listOf(
                "audio" to s.audioName,
                "wake" to s.wakeInfo,
                "vad" to s.vadInfo,
                "frames" to "${s.frames} · ${s.frameMs.fmt(1)} ms/frame (peak ${s.maxFrameMs.fmt(1)}, budget 80)",
                "wakes" to "${s.wakeCount}",
                "→ VPU" to "${cfg.vpuEventUrl.ifBlank { "(disabled)" }} · ok ${s.eventsSent} · failed ${s.eventsFailed}",
                "control" to "http://${cfg.controlHost}:${cfg.controlPort}${if (cfg.controlToken.isNotEmpty()) " (token)" else ""}",
            )
            for ((k, v) in lines) {
                Row {
                    Text(k, Modifier.width(72.dp), fontSize = 12.sp, color = Color.Gray)
                    Text(v, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

@Composable
private fun ConfigCard(config: VaConfig, onApply: (VaConfig) -> Unit) {
    var url by remember(config) { mutableStateOf(config.vpuEventUrl) }
    var wake by remember(config) { mutableStateOf(config.wakeThreshold.toString()) }
    var vad by remember(config) { mutableStateOf(config.vadThreshold.toString()) }
    var window by remember(config) { mutableStateOf((config.continuationWindowMs / 1000).toString()) }
    var silence by remember(config) { mutableStateOf(config.speechEndSilenceMs.toString()) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Config", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("VPU event URL (empty = off)") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(wake, { wake = it }, Modifier.weight(1f), label = { Text("wake thr") }, singleLine = true)
                OutlinedTextField(vad, { vad = it }, Modifier.weight(1f), label = { Text("voice thr") }, singleLine = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(silence, { silence = it }, Modifier.weight(1f), label = { Text("end silence ms") }, singleLine = true)
                OutlinedTextField(window, { window = it }, Modifier.weight(1f), label = { Text("continuation s") }, singleLine = true)
            }
            Button(onClick = {
                onApply(
                    config.copy(
                        vpuEventUrl = url.trim(),
                        wakeThreshold = wake.toFloatOrNull()?.coerceIn(0.01f, 1f) ?: config.wakeThreshold,
                        vadThreshold = vad.toFloatOrNull()?.coerceIn(0.01f, 1f) ?: config.vadThreshold,
                        speechEndSilenceMs = silence.toLongOrNull()?.coerceAtLeast(100) ?: config.speechEndSilenceMs,
                        continuationWindowMs = window.toLongOrNull()?.coerceAtLeast(1)?.times(1000) ?: config.continuationWindowMs,
                    )
                )
            }) { Text("Apply") }
        }
    }
}

@Composable
private fun LogRow(e: LogEntry) {
    val color = when (e.level) {
        LogLevel.DEBUG -> Color.Gray
        LogLevel.INFO -> Color.White
        LogLevel.WARN -> Continuation
        LogLevel.ERROR -> Color(0xFFFF5370)
    }
    val t = e.time % 86_400_000
    val hms = "${(t / 3_600_000).toString().padStart(2, '0')}:${(t / 60_000 % 60).toString().padStart(2, '0')}:" +
        "${(t / 1000 % 60).toString().padStart(2, '0')}.${(t % 1000).toString().padStart(3, '0')}"
    Text("$hms UTC  ${e.message}", color = color, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
}
