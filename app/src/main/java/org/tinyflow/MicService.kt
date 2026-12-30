// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.ArrayBlockingQueue
import kotlin.math.sqrt

interface DictationController {
    fun prime() {}
    fun discardPrime() {}
    fun switchLanguage(): Boolean = false
    fun dictate(level: (Float) -> Unit, result: (String) -> Unit, error: (String) -> Unit)
    fun finish()
    fun cancel()
}

/** One dictation at a time across the bubble, voice IME and dictate panel. */
internal class DictationGate {
    private var held = false

    @Synchronized fun tryAcquire(): Boolean {
        if (held) return false
        held = true
        return true
    }

    @Synchronized fun release() { held = false }
    @get:Synchronized val isHeld get() = held

    companion object { val shared = DictationGate() }
}

/** Hide the persistent bubble while a shortcut owns the controls. */
internal object DictationHost {
    val active = MutableStateFlow(false)
}

/** One queue per touch. No inference or persistence until a tap or hold is confirmed. */
private class Capture(val id: Long, @Volatile var language: Language) {
    val frames = ArrayBlockingQueue<AudioFrame>(200)
    var level: ((Float) -> Unit)? = null
    var error: ((String) -> Unit)? = null
    var failure: String? = null
}

/**
 * Capture + TinyASR inference, independent of any particular host surface.
 * The bubble drives this through [MicService]; the voice IME and dictate
 * panel each own an instance. [onListeningChanged] lets the bubble's
 * foreground service refresh its notification.
 */
internal class DictationEngine(
    context: Context,
    private val onListeningChanged: (Boolean) -> Unit = {}
) : DictationController {
    private val appContext = context.applicationContext
    private val capture = Executors.newSingleThreadExecutor()
    private val inference = Executors.newSingleThreadExecutor()
    private var decoder: Decoder? = null
    private var decoderLanguage: Language? = null
    private val pack get() = Models.pack(appContext)
    @Volatile private var recording = false
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0L
    private var listening = false
    private var pending: Capture? = null
    private var active: Capture? = null
    private var gateHeld = false
    private val expirePrime = Runnable { discardPrime() }

    private fun releaseGate() {
        if (gateHeld) {
            gateHeld = false
            DictationGate.shared.release()
        }
    }

    private fun setListening(value: Boolean) {
        if (listening == value) return
        listening = value
        onListeningChanged(value)
    }

    override fun prime() {
        if (pending != null || listening) return
        val stream = Capture(++generation, pack.language)
        pending = stream
        main.postDelayed(expirePrime, 1000)
        recording = true
        val id = stream.id
        val frames = stream.frames
        fun fail(message: String) {
            main.post {
                if (generation == id) {
                    stream.failure = message
                    stream.error?.let {
                        releaseGate()
                        it(message)
                    }
                }
            }
        }

        capture.execute {
            var recorder: AudioRecord? = null
            try {
                if (generation != id || !recording) return@execute
                check(appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                val format = AudioFormat.ENCODING_PCM_16BIT
                val channel = AudioFormat.CHANNEL_IN_MONO
                val minimum = AudioRecord.getMinBufferSize(RATE, channel, format)
                check(minimum > 0)
                val audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                    channel, format, maxOf(minimum, 16000))
                recorder = audio
                if (generation != id || !recording) return@execute
                audio.startRecording()
                check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                while (generation == id && recording) {
                    val frame = ShortArray(RATE / 20)
                    val n = audio.read(frame, 0, frame.size)
                    check(n > 0)
                    if (frames.remainingCapacity() <= 1) {
                        fail("Speech recognition fell behind. Try a shorter recording.")
                        break
                    }
                    var power = 0.0
                    for (i in 0 until n) power += frame[i].toDouble() * frame[i]
                    val amplitude = (sqrt(power / n) / 4500).coerceAtMost(1.0).toFloat()
                    frames.add(AudioFrame(stream.language, if (n == frame.size) frame else frame.copyOf(n)))
                    main.post { if (id == generation && recording) stream.level?.invoke(amplitude) }
                }
            } catch (_: RuntimeException) {
                fail("Microphone unavailable. Check access or close other recording apps.")
            } finally {
                recorder?.release()
                frames.offer(AudioFrame(stream.language, null))
            }
        }
    }

    override fun discardPrime() {
        if (pending != null) cancel()
    }

    override fun dictate(level: (Float) -> Unit, result: (String) -> Unit, error: (String) -> Unit) {
        if (!DictationGate.shared.tryAcquire()) return error("TinyFlow is already dictating.")
        gateHeld = true
        if (pending == null) prime()
        val stream = pending ?: run {
            releaseGate()
            return error("Microphone is busy.")
        }
        pending = null
        main.removeCallbacks(expirePrime)
        stream.failure?.let {
            releaseGate()
            return error(it)
        }
        stream.level = level
        stream.error = error
        active = stream
        setListening(true)
        val id = stream.id
        fun fail(message: String) {
            main.post {
                if (generation == id) {
                    releaseGate()
                    error(message)
                }
            }
        }
        inference.execute {
            if (id != generation) return@execute
            try {
                val text = transcribeSegments(stream.frames::take, { generation != id }) { language, next ->
                    if (decoderLanguage != language) {
                        decoder?.close()
                        decoder = null
                        decoderLanguage = language
                    }
                    val engine = decoder ?: Decoder(Models.pack(appContext, language)).also { decoder = it }
                    engine.transcribe(next) { generation != id }
                }
                main.post {
                    if (id == generation) {
                        releaseGate()
                        result(text)
                    }
                }
            } catch (_: Exception) {
                decoder?.close()
                decoder = null
                fail("Could not transcribe. Check your language model in TinyFlow.")
            } catch (_: LinkageError) {
                fail("TinyASR could not load on this device.")
            }
        }
    }

    override fun switchLanguage(): Boolean {
        val stream = active ?: return false
        if (!recording || stream.id != generation) return false
        val next = Models.cycle(appContext, stream.language) ?: return false
        stream.language = next
        onListeningChanged(true)
        return true
    }

    override fun finish() {
        active = null
        recording = false
        setListening(false)
    }

    override fun cancel() {
        main.removeCallbacks(expirePrime)
        pending = null
        generation++
        releaseGate()
        finish()
    }

    fun close() {
        active = null
        generation++
        recording = false
        releaseGate()
        capture.shutdown()
        inference.execute { decoder?.close(); decoder = null }
        inference.shutdown()
        main.removeCallbacksAndMessages(null)
    }

    companion object { private const val RATE = 16000 }
}

class MicService : Service(), DictationController {
    companion object {
        internal val running = MutableStateFlow<DictationController?>(null)
        private const val CHANNEL = "bubble"
        private const val STOP = "org.tinyflow.STOP"
    }

    private var engineInstance: DictationEngine? = null
    private var listening = false
    private val engine: DictationEngine get() = engineInstance ?: DictationEngine(this) { value ->
        listening = value
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            getSystemService(NotificationManager::class.java).notify(1, notification())
        }
    }.also { engineInstance = it }
    private val pack get() = Models.pack(this)

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP || !BubbleService.connected.value) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running.value === this) return START_NOT_STICKY
        if (!pack.ready) {
            Toast.makeText(this, "Download your language in TinyFlow first.", Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Floating bubble", NotificationManager.IMPORTANCE_LOW)
        )
        try {
            startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            running.value = this
        } catch (_: SecurityException) {
            Toast.makeText(this, "Allow microphone access and start TinyFlow again.", Toast.LENGTH_LONG).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val stop = PendingIntent.getService(this, 0, Intent(this, MicService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_wave)
            .setContentTitle(if (listening) "TinyFlow is listening" else "TinyFlow bubble is on")
            .setContentText(if (listening) "Offline dictation · ${pack.language.label}" else "Microphone idle")
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Turn off", stop).build()).build()
    }

    override fun prime() = engine.prime()
    override fun switchLanguage() = engine.switchLanguage()
    override fun discardPrime() = engine.discardPrime()
    override fun dictate(level: (Float) -> Unit, result: (String) -> Unit, error: (String) -> Unit) =
        engine.dictate(level, result, error)
    override fun finish() = engine.finish()
    override fun cancel() = engine.cancel()

    override fun onDestroy() {
        running.value = null
        engineInstance?.close()
        engineInstance = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
