// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import kotlin.math.sqrt

internal interface DictationController {
    fun prime() {}
    fun discardPrime() {}
    fun switchLanguage(): Boolean = false
    fun activeLanguage(): Language? = null
    fun dictate(level: (Float) -> Unit, result: (String) -> Unit, error: (String) -> Unit)
    fun dictateRecoverable(
        level: (Float) -> Unit, result: (String) -> Unit, error: (String) -> Unit,
        partial: ((String, Int) -> Unit)?, overloaded: () -> Unit,
        onLanguage: ((Language) -> Unit)? = null
    ) = dictate(level, result, error)
    fun finish()
    fun cancel()
}

/** One dictation at a time across the bubble, voice IME and dictate panel. */
internal class DictationGate {
    private var holder: Any? = null

    @Synchronized fun tryAcquire(owner: Any): Boolean {
        if (holder != null) return false
        holder = owner
        return true
    }

    @Synchronized fun release(owner: Any) {
        if (holder === owner) holder = null
    }

    @get:Synchronized val isHeld get() = holder != null

    companion object { val shared = DictationGate() }
}

/** Hide the persistent bubble while a shortcut owns the controls. */
internal object DictationHost {
    val active = MutableStateFlow(false)

    // All launch decisions run on the main thread, before hiding another host.
    fun busy() = active.value || DictationGate.shared.isHeld || BubbleService.persistentBusy
}

/** One producer per touch. The final queue slot is reserved for EOF, even on overload. */
internal class Capture(
    @Volatile var language: Language,
    private val gate: DictationGate,
    frameCapacity: Int = 250 // Ten seconds of 40 ms TinyASR frames.
) {
    private val frames = ArrayBlockingQueue<AudioFrame>(frameCapacity + 1)
    @Volatile var stopRequested = false
        private set
    @Volatile var cancelled = false
        private set
    @Volatile var overloaded = false
        private set
    @Volatile var failure: String? = null

    fun reserve() = gate.tryAcquire(this)
    fun stop() { stopRequested = true }
    fun cancel() {
        cancelled = true
        stop()
    }

    fun add(frame: AudioFrame): Boolean {
        frames.add(frame)
        if (frames.remainingCapacity() > 1) return true
        overloaded = true
        stop()
        return false
    }

    fun take(): AudioFrame = frames.take()

    /** Called by the producer exactly once, and only after releasing the recorder. */
    fun recorderReleased() {
        gate.release(this)
        frames.add(AudioFrame(language, null))
    }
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
    private val decoders = LinkedHashMap<String, Decoder>(4, 0.75f, true)
    private var activeDecoderKey: String? = null
    private var lid = 0L
    private var lidFailed = false
    private val main = Handler(Looper.getMainLooper())
    // Host controls and callbacks are main-thread confined. Worker state belongs to Capture.
    private var closed = false
    private var listening = false
    private var pending: Capture? = null
    private var active: Request? = null
    private val expirePrime = Runnable { discardPrime() }

    private class Request(
        val stream: Capture,
        val level: (Float) -> Unit,
        val result: (String) -> Unit,
        val error: (String) -> Unit,
        val overloaded: (() -> Unit)?,
        val autoDetect: Boolean,
        val autoCandidates: List<Language>
    ) {
        var overloadNotified = false
        @Volatile var autoSwitchSeq = 0L
        @Volatile var currentLanguage: Language = stream.language
        @Volatile var requestedLanguage: Language? = null
    }

    private fun setListening(value: Boolean) {
        if (listening == value) return
        listening = value
        onListeningChanged(value)
    }

    private fun unloadLid() {
        if (lid != 0L) {
            runCatching { TinyAsr.lidUnload(lid) }
            lid = 0L
        }
        lidFailed = false
    }

    private fun trimDecoders(maxSize: Int) {
        val it = decoders.entries.iterator()
        while (decoders.size > maxSize && it.hasNext()) {
            val entry = it.next()
            if (entry.key == activeDecoderKey) continue
            it.remove()
            runCatching { entry.value.close() }
        }
    }

    private fun clearDecoders() {
        val it = decoders.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            it.remove()
            runCatching { entry.value.close() }
        }
        activeDecoderKey = null
    }

    private fun maxCachedDecoders(): Int {
        if (!Models.isAuto(appContext)) return 1
        val info = ActivityManager.MemoryInfo()
        appContext.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
        return if (info.totalMem >= DUAL_CACHE_MIN_RAM) 2 else 1
    }

    private fun decoderFor(language: Language): Pair<String, Decoder> {
        val target = Models.pack(appContext, language)
        val key = target.asr.path
        val limit = maxCachedDecoders()
        decoders[key]?.let { cached ->
            trimDecoders(limit)
            return key to cached
        }
        trimDecoders((limit - 1).coerceAtLeast(0))
        val loaded = Decoder(target)
        decoders[key] = loaded
        return key to loaded
    }

    fun trimMemory() {
        if (closed) return
        inference.execute {
            if (activeDecoderKey == null) {
                clearDecoders()
                unloadLid()
            } else {
                trimDecoders(1)
            }
        }
    }

    private fun detectLanguage(parts: List<ShortArray>, languages: List<Language>): Pair<Language?, Float> {
        if (lidFailed) return null to 0f
        if (lid == 0L) {
            val lidFile = Models.lidFile(appContext)
            val vadFile = File(Models.pack(appContext, languages.first()).root, Models.vad.name)
            val loaded = runCatching {
                Models.verifyLid(appContext)
                TinyAsr.lidLoad(lidFile.path, vadFile.path)
            }.onFailure { Log.w("TinyFlow", "lidLoad failed", it) }.getOrDefault(0L)
            lid = loaded
            if (lid == 0L) {
                lidFailed = true
                return null to 0f
            }
        }
        var available = 0
        for (part in parts) available += part.size
        val count = minOf(available, LID_MAX_SAMPLES)
        if (count <= 0) return null to 0f
        val pcm = ShortArray(count)
        var write = count
        for (i in parts.indices.reversed()) {
            if (write == 0) break
            val part = parts[i]
            if (part.isEmpty()) continue
            val take = minOf(part.size, write)
            part.copyInto(pcm, write - take, part.size - take, part.size)
            write -= take
        }
        if (write != 0) return null to 0f
        val candidates = languages.joinToString(",") { it.code }
        val detected = runCatching { TinyAsr.lidDetect(lid, pcm, count, candidates) }
            .onFailure { Log.w("TinyFlow", "lidDetect failed", it) }
            .getOrDefault("")
        val code = detected.substringBefore('|').trim()
        val score = detected.substringAfter('|', "").toFloatOrNull() ?: 0f
        val match = languages.firstOrNull { it.code.equals(code, ignoreCase = true) }
            ?: languages.firstOrNull {
                it.code.substringBefore('-').substringBefore('_')
                    .equals(code.substringBefore('-').substringBefore('_'), ignoreCase = true)
            }
        return match to score
    }

    override fun prime() {
        if (closed || pending != null || active != null) return
        val stream = Capture(Models.selected(appContext), DictationGate.shared)
        if (!stream.reserve()) return
        pending = stream
        main.postDelayed(expirePrime, 1000)
        capture.execute { record(stream) }
    }

    private fun record(stream: Capture) {
        var recorder: AudioRecord? = null
        try {
            if (stream.stopRequested) return
            check(appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            val format = AudioFormat.ENCODING_PCM_16BIT
            val channel = AudioFormat.CHANNEL_IN_MONO
            val minimum = AudioRecord.getMinBufferSize(RATE, channel, format)
            check(minimum > 0)
            val audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                channel, format, maxOf(minimum, 16000))
            recorder = audio
            if (stream.stopRequested) return
            audio.startRecording()
            check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            while (!stream.stopRequested) {
                val language = stream.language
                val frame = ShortArray(RATE / 25)
                val n = audio.read(frame, 0, frame.size)
                if (stream.cancelled || (n <= 0 && stream.stopRequested)) break
                check(n > 0)
                if (!stream.add(AudioFrame(language, if (n == frame.size) frame else frame.copyOf(n)))) {
                    main.post { active?.takeIf { it.stream === stream }?.let(::notifyOverload) }
                    break
                }
                var power = 0.0
                for (i in 0 until n) power += frame[i].toDouble() * frame[i]
                val amplitude = (sqrt(power / n) / 4500).coerceAtMost(1.0).toFloat()
                main.post {
                    if (!stream.stopRequested && active?.stream === stream) active?.level?.invoke(amplitude)
                }
            }
        } catch (_: RuntimeException) {
            stream.failure = MIC_ERROR
        } finally {
            try {
                recorder?.release()
            } catch (_: RuntimeException) {
                stream.failure = MIC_ERROR
            } finally {
                stream.recorderReleased()
            }
        }
    }

    override fun discardPrime() {
        main.removeCallbacks(expirePrime)
        pending?.cancel()
        pending = null
    }

    override fun dictate(level: (Float) -> Unit, result: (String) -> Unit, error: (String) -> Unit) {
        startDictation(level, result, error, null, null, null)
    }

    /** Notification is not confirmation; hosts must require explicit recovery before insertion. */
    override fun dictateRecoverable(
        level: (Float) -> Unit, result: (String) -> Unit, error: (String) -> Unit,
        partial: ((String, Int) -> Unit)?, overloaded: () -> Unit,
        onLanguage: ((Language) -> Unit)?
    ) = startDictation(level, result, error, partial, overloaded, onLanguage)

    private fun startDictation(
        level: (Float) -> Unit, result: (String) -> Unit, error: (String) -> Unit,
        partial: ((String, Int) -> Unit)?, overloaded: (() -> Unit)?,
        onLanguage: ((Language) -> Unit)?
    ) {
        if (closed) return error("Microphone is unavailable.")
        if (active != null) return error("TinyFlow is already dictating.")
        if (pending == null) prime()
        val stream = pending ?: return error("TinyFlow is already dictating.")
        pending = null
        main.removeCallbacks(expirePrime)
        val selected = Models.selected(appContext)
        val auto = Models.isAuto(appContext)
        val autoLanguages = if (auto) Models.autoLanguages(appContext) else emptyList()
        val fixed = when {
            autoLanguages.size == 1 -> autoLanguages.first()
            auto -> selected.takeIf { Models.pack(appContext, it).ready && it in autoLanguages }
                ?: autoLanguages.firstOrNull() ?: selected
            else -> selected
        }
        val orderedAuto = (listOfNotNull(selected.takeIf { it in autoLanguages }) + autoLanguages)
            .distinctBy { it.lidKey }
        val detect = auto && orderedAuto.size > 1 && Models.lidReady(appContext)
        stream.language = fixed
        val request = Request(stream, level, result, error, overloaded, detect, orderedAuto)
        active = request
        if (auto) onLanguage?.invoke(fixed)
        inference.execute {
            if (stream.cancelled) return@execute
            try {
                val preview: ((String, Int) -> Unit)? = partial?.let { show ->
                    { words, committed ->
                        main.post {
                            if (active === request && !stream.stopRequested) show(words, committed)
                        }
                        Unit
                    }
                }
                val text = if (detect) {
                    transcribeAuto(request, fixed, orderedAuto, preview, onLanguage)
                } else {
                    transcribeSegments(stream::take, { stream.cancelled }) { language, next ->
                        request.currentLanguage = language
                        val (key, engine) = decoderFor(language)
                        activeDecoderKey = key
                        try {
                            engine.transcribe(next, { stream.cancelled }, preview, language)
                        } finally {
                            activeDecoderKey = null
                        }
                    }
                }
                main.post { complete(request, text, stream.failure) }
            } catch (_: Exception) {
                inferenceFailed(request, "Could not transcribe. Check your language model in TinyFlow.")
            } catch (_: LinkageError) {
                inferenceFailed(request, "TinyASR could not load on this device.")
            }
        }
        if (stream.overloaded) notifyOverload(request)
        else if (stream.failure == null) setListening(true)
    }

    private fun transcribeAuto(
        request: Request,
        fixed: Language,
        orderedAuto: List<Language>,
        preview: ((String, Int) -> Unit)?,
        onLanguage: ((Language) -> Unit)?
    ): String {
        val stream = request.stream
        lidFailed = false
        val buffered = ArrayList<ShortArray>()
        var total = 0
        var consumed = 0
        var nextCheck = DETECT_FIRST
        var chosen: Language? = null
        var latestLang: Language? = null
        var latestScore = -1f
        var speechAt = -1
        var lastCheckedConsumed = -1
        var audioSinceCheck = false
        var streamEnded = false
        // A tap can arrive while the inference task is still queued. No switch
        // has been handled yet, even if the request already has a nonzero sequence.
        var handledSwitch = 0L

        while (!stream.cancelled && request.autoSwitchSeq == handledSwitch) {
            val frame = stream.take()
            val chunk = frame.pcm
            if (chunk == null) {
                streamEnded = true
                break
            }
            buffered.add(chunk)
            total += chunk.size
            consumed += chunk.size
            if (!audioSinceCheck && chunk.isNotEmpty()) {
                var power = 0.0
                for (sample in chunk) power += sample.toDouble() * sample
                if (sqrt(power / chunk.size) >= DETECT_AUDIO_RMS) audioSinceCheck = true
            }
            if (speechAt < 0) {
                while (buffered.size > 1 && total > DETECT_MAX) {
                    total -= buffered.removeAt(0).size
                }
            }
            if (consumed >= nextCheck) {
                if (audioSinceCheck || speechAt >= 0) {
                    val (lang, score) = detectLanguage(buffered, orderedAuto)
                    lastCheckedConsumed = consumed
                    audioSinceCheck = false
                    if (lidFailed) break
                    if (lang != null) {
                        latestLang = lang
                        latestScore = score
                        if (speechAt < 0) speechAt = consumed
                    }
                    if (latestLang != null && (latestScore >= DETECT_ACCEPT ||
                            (speechAt >= 0 && consumed - speechAt >= DETECT_WAIT))) {
                        chosen = latestLang
                        break
                    }
                }
                nextCheck = consumed + DETECT_STEP
            }
        }
        if (stream.cancelled) return ""
        if (request.autoSwitchSeq != handledSwitch) {
            handledSwitch = request.autoSwitchSeq
            chosen = request.requestedLanguage ?: fixed
        } else if (chosen == null && !lidFailed && total > 0 && consumed != lastCheckedConsumed) {
            val (lang, score) = detectLanguage(buffered, orderedAuto)
            if (lang != null) {
                latestLang = lang
                latestScore = score
            }
        }
        val initialLanguage = chosen ?: latestLang ?: fixed
        return transcribeAutoSegments(
            initialLanguage = initialLanguage,
            candidates = orderedAuto,
            initialBuffered = buffered,
            initialEof = streamEnded,
            take = stream::take,
            cancelled = { stream.cancelled },
            switchSeq = { request.autoSwitchSeq },
            initialSwitchSeq = handledSwitch,
            switchTarget = { request.requestedLanguage },
            onLanguage = { lang ->
                // Serialize badge updates with taps. A queued detector result must
                // never overwrite a newer manual choice or another recording.
                main.post {
                    if (active === request && !stream.stopRequested &&
                        (request.requestedLanguage == null || request.requestedLanguage == lang)) {
                        request.currentLanguage = lang
                        stream.language = lang
                        onLanguage?.invoke(lang)
                    }
                }
            },
            onRewind = { preview?.invoke("", 0) }
        ) { language, next, isCancelled ->
            val (key, engine) = decoderFor(language)
            activeDecoderKey = key
            try {
                engine.transcribe(next, isCancelled, preview, language)
            } finally {
                activeDecoderKey = null
            }
        }
    }

    private fun inferenceFailed(request: Request, message: String) {
        request.stream.stop()
        try {
            clearDecoders()
        } finally {
            main.post { complete(request, "", request.stream.failure ?: message) }
        }
    }

    private fun notifyOverload(request: Request) {
        if (active !== request || request.overloadNotified) return
        request.overloadNotified = true
        setListening(false)
        if (active === request) request.overloaded?.invoke()
    }

    private fun complete(request: Request, text: String, failure: String?) {
        if (active !== request) return
        val overloaded = request.stream.overloaded
        if (overloaded) notifyOverload(request)
        if (active !== request) return
        active = null
        setListening(false)
        when {
            failure != null -> request.error(failure)
            overloaded && request.overloaded == null -> request.error(OVERLOAD_ERROR)
            else -> request.result(text)
        }
    }

    override fun activeLanguage(): Language? = active?.currentLanguage

    override fun switchLanguage(): Boolean {
        val request = active ?: return false
        val stream = request.stream
        if (stream.stopRequested) return false
        if (request.autoDetect) {
            if (request.autoCandidates.size < 2) return false
            val base = request.requestedLanguage ?: request.currentLanguage
            val idx = request.autoCandidates.indexOf(base).coerceAtLeast(0)
            val next = request.autoCandidates[(idx + 1) % request.autoCandidates.size]
            request.requestedLanguage = next
            request.currentLanguage = next
            stream.language = next
            request.autoSwitchSeq++
            onListeningChanged(true)
            return true
        }
        val next = Models.cycle(appContext, stream.language) ?: return false
        request.currentLanguage = next
        stream.language = next
        onListeningChanged(true)
        return true
    }

    override fun finish() {
        active?.stream?.stop()
        setListening(false)
    }

    override fun cancel() {
        discardPrime()
        active?.stream?.cancel()
        active = null
        setListening(false)
    }

    fun close() {
        if (closed) return
        closed = true
        cancel()
        capture.shutdown()
        inference.execute {
            clearDecoders()
            unloadLid()
        }
        inference.shutdown()
        main.removeCallbacksAndMessages(null)
    }

    companion object {
        private const val RATE = 16000
        private const val DETECT_FIRST = 16000 * 3 / 2
        private const val DETECT_STEP = 8000
        private const val DETECT_MAX = 16000 * 5
        private const val DETECT_ACCEPT = 0.5f
        private const val DETECT_WAIT = 16000 * 4
        private const val DETECT_AUDIO_RMS = 200.0
        private const val LID_MAX_SAMPLES = 16000 * 30
        private const val DUAL_CACHE_MIN_RAM = 6L * 1024 * 1024 * 1024
        private const val MIC_ERROR = "Microphone unavailable. Check access or close other recording apps."
        private const val OVERLOAD_ERROR = "Speech recognition fell behind. Try a shorter recording."
    }
}
