package jav.va.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat

/**
 * Release build: Android requires a notification while a service uses the mic in the background, so this is
 * the smallest allowed one: silent, minimum importance (no status-bar icon), no details.
 */
object NotificationLook {
    private const val CHANNEL = "voice_activation_min"

    fun build(context: Context, stop: PendingIntent): Notification {
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Voice activation", NotificationManager.IMPORTANCE_MIN))
        return NotificationCompat.Builder(context, CHANNEL)
            .setContentTitle("Jav")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setSilent(true)
            .setOngoing(true)
            .addAction(0, "Stop", stop)
            .build()
    }
}
