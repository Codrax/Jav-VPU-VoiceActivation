package jav.va.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import jav.va.debugui.VaDebugScreen

/** Debug build only: realtime view of the engine running in [VoiceActivationService]. */
class DebugActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Permissions.startOrRequest(this)
        setContent {
            val engine by EngineHolder.engine.collectAsState()
            val e = engine
            if (e != null) {
                VaDebugScreen(
                    e,
                    modifier = Modifier.safeDrawingPadding(),
                    onConfigChange = { EngineHolder.saveConfig(this, it) },
                    hostActions = { OutlinedButton(onClick = { VoiceActivationService.stop(this) }) { Text("Stop service") } },
                )
            } else {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(
                            Modifier.safeDrawingPadding().padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("Voice activation is not running")
                            Button(onClick = { Permissions.startOrRequest(this@DebugActivity) }) { Text("Start") }
                        }
                    }
                }
            }
        }
    }

    @Deprecated("Framework callback")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == Permissions.REQUEST_CODE && Permissions.hasMic(this)) VoiceActivationService.start(this)
    }
}
