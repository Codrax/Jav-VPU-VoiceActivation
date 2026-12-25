package jav.va.android

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Foreground service that keeps the microphone open and runs the engine.
 * The persistent notification is also the user's "Jav is listening" indicator.
 */
class VoiceActivationService : Service() {

    override fun onCreate() {
        super.onCreate()
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        EngineHolder.start(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        EngineHolder.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notification(): Notification {
        val stop = android.app.PendingIntent.getService(
            this, 0, Intent(this, VoiceActivationService::class.java).setAction(ACTION_STOP),
            android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        // Debug: detailed, tap opens the debug UI. Release: minimal and silent (src/debug vs src/release).
        return NotificationLook.build(this, stop)
    }

    companion object {
        private const val NOTIFICATION_ID = 7701
        private const val ACTION_STOP = "jav.va.STOP"

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, VoiceActivationService::class.java))

        fun stop(context: Context) = context.stopService(Intent(context, VoiceActivationService::class.java))
    }
}
