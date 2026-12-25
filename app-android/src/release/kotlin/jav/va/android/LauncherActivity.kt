package jav.va.android

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Release build: no debug UI. Asks for the mic, starts the service, offers Stop. */
class LauncherActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply { textSize = 16f; setPadding(32, 32, 32, 16) }
        val stop = Button(this).apply {
            text = "Stop listening"
            setOnClickListener { VoiceActivationService.stop(this@LauncherActivity); refresh() }
        }
        val start = Button(this).apply {
            text = "Start listening"
            setOnClickListener { Permissions.startOrRequest(this@LauncherActivity); refresh() }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            addView(status); addView(start); addView(stop)
        })
        Permissions.startOrRequest(this)
        refresh()
    }

    private fun refresh() = status.postDelayed({
        status.text = if (EngineHolder.engine.value != null) "Jav voice activation is running." else "Not running."
    }, 300)

    @Deprecated("Framework callback")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == Permissions.REQUEST_CODE && Permissions.hasMic(this)) VoiceActivationService.start(this)
        refresh()
    }
}
