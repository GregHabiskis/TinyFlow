// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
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
