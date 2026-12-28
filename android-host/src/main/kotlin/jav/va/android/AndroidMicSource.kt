package jav.va.android

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import jav.va.AudioSource
import jav.va.FRAME_SAMPLES
import jav.va.SAMPLE_RATE

/**
 * 16 kHz mono microphone with echo cancellation (owner: on speaker Jav heard itself and answered itself, forever).
 * VOICE_COMMUNICATION is the source the phone cancels its own playback on (the call path; Samsung does it in hardware),
 * plus Android's AcousticEchoCanceler where the device has one. Falls back to VOICE_RECOGNITION (no cancelling).
 */
class AndroidMicSource(private val ctx: Context? = null, private val choice: () -> String = { "auto" }) : AudioSource {
    private val audio get() = ctx?.getSystemService(AudioManager::class.java)
    private var callback: AudioDeviceCallback? = null
    private var commSet = false
    private var baseName = ""
    /** The mic in use now (for the name, "phone" when none was picked). */
    @Volatile var using = "phone"
        private set
    private var record: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    @Volatile override var name = "Android mic (16 kHz)"
        private set

    @SuppressLint("MissingPermission") // checked before the service starts
    override fun start() {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        fun open(src: Int) = runCatching {
            AudioRecord(src, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FRAME_SAMPLES * 2 * 4))
                .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
        }.getOrNull()
        val comm = open(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
        val r = comm ?: open(MediaRecorder.AudioSource.VOICE_RECOGNITION)
        check(r != null) { "AudioRecord failed to initialize" }
        aec = if (AcousticEchoCanceler.isAvailable()) runCatching { AcousticEchoCanceler.create(r.audioSessionId)?.apply { enabled = true } }.getOrNull() else null
        baseName = "${if (comm != null) "VOICE_COMMUNICATION" else "VOICE_RECOGNITION"}${if (aec?.enabled == true) " + AEC" else ""}, 16 kHz"
        record = r
        route()
        r.startRecording()
        // Earbuds or a headset plugged in / out while listening: picked again.
        audio?.let { am ->
            val cb = object : AudioDeviceCallback() {
                override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = route()
                override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = route()
            }
            am.registerAudioDeviceCallback(cb, Handler(Looper.getMainLooper())); callback = cb
        }
    }

    /** Picks the microphone for [choice] (called again when devices or the setting change). */
    @Synchronized
    fun route() {
        val r = record ?: return
        val am = audio
        val want = choice()
        val inputs = am?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.toList() ?: emptyList()
        val wired = inputs.firstOrNull { it.type in WIRED }
        val bt = inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
        var pick: AudioDeviceInfo? = null
        if (want != "phone") pick = wired
        // Bluetooth: its mic only works in the call mode (SCO / LE audio), set as the communication device.
        if (pick == null && want == "headset" && am != null && bt != null && Build.VERSION.SDK_INT >= 31) {
            val dev = am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET }
            if (dev != null && runCatching { am.setCommunicationDevice(dev) }.getOrDefault(false)) { commSet = true; pick = bt }
        }
        if (pick?.type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO && pick?.type != AudioDeviceInfo.TYPE_BLE_HEADSET && commSet && am != null && Build.VERSION.SDK_INT >= 31) {
            runCatching { am.clearCommunicationDevice() }; commSet = false
        }
        runCatching { r.setPreferredDevice(pick) }
        using = when { pick == null -> "phone"; pick === bt -> "Bluetooth headset (${pick.productName})"; else -> "headset (${pick.productName})" }
        name = "Android mic: $using ($baseName)"
    }

    override fun read(buffer: ShortArray, offset: Int, length: Int): Int {
        val r = record ?: return -1
        val n = r.read(buffer, offset, length, AudioRecord.READ_BLOCKING)
        return if (n < 0) -1 else n
    }

    override fun stop() {
        callback?.let { audio?.unregisterAudioDeviceCallback(it) }; callback = null
        if (commSet && Build.VERSION.SDK_INT >= 31) runCatching { audio?.clearCommunicationDevice() }; commSet = false
        aec?.release(); aec = null
        record?.run { try { stop() } catch (_: IllegalStateException) {}; release() }
        record = null
    }
}

private val WIRED = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE)
