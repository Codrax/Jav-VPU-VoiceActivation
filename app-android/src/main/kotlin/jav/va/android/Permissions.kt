package jav.va.android

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build

object Permissions {
    const val REQUEST_CODE = 77

    val needed: Array<String>
        get() = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.toTypedArray()

    fun missing(activity: Activity) =
        needed.filter { activity.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    fun hasMic(activity: Activity) =
        activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** Starts the service if the mic is allowed, otherwise asks (the caller retries in onRequestPermissionsResult). */
    fun startOrRequest(activity: Activity) {
        val missing = missing(activity)
        if (missing.isEmpty() || (hasMic(activity) && missing.none { it == Manifest.permission.RECORD_AUDIO } && missingOnlyOptional(missing))) {
            VoiceActivationService.start(activity)
        } else {
            activity.requestPermissions(missing.toTypedArray(), REQUEST_CODE)
        }
    }

    private fun missingOnlyOptional(missing: List<String>) = missing.all { it == Manifest.permission.POST_NOTIFICATIONS }
}
