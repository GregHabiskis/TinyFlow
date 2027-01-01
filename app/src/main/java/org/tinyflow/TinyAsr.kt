// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.json.JSONArray
import java.io.Closeable

internal object TinyAsr {
    init { System.loadLibrary("tinyflow") }
    external fun load(asr: String, vad: String, para: String): Long
    external fun start(model: Long, language: String): Long
    external fun push(session: Long, pcm: ShortArray, count: Int): ByteArray
    external fun finish(session: Long): ByteArray
    external fun end(session: Long)
    external fun unload(model: Long)
    external fun lidLoad(model: String, vad: String): Long
    external fun lidUnload(lid: Long)
    external fun lidDetect(lid: Long, pcm: ShortArray, count: Int, candidates: String): String
}

/** Only the final, full-context words may be inserted into the editor; partial guesses stay in the bubble. */
internal class Transcript(private val captions: Boolean = true) {
    private val text = StringBuilder()
    private var partialText = ""
    private var partialJoin = false

    fun accept(json: String) {
        val events = JSONArray(json)
        for (i in 0 until events.length()) {
            val event = events.getJSONObject(i)
            when (event.getString("type")) {
                "commit" -> {
                    appendWords(text, event.optJSONArray("words") ?: JSONArray())
                    clearPartial()
                }
                "replace" -> {
                    text.clear() // TinyPar reflows the entire utterance on finish.
                    appendWords(text, event.optJSONArray("words") ?: JSONArray())
                    clearPartial()
                }
                "partial" -> if (captions) {
                    val open = event.optJSONArray("open") ?: JSONArray()
                    val tail = event.optJSONArray("tail") ?: JSONArray()
                    val preview = StringBuilder()
                    val openJoin = appendWords(preview, open)
                    val tailJoin = appendWords(preview, tail)
                    partialJoin = openJoin ?: tailJoin ?: false
                    partialText = preview.toString()
                }
                else -> continue
            }
        }
    }

    private fun clearPartial() {
        partialText = ""
        partialJoin = false
    }

    /** Appends words honoring TinyASR's join flag; returns the join flag of the first non-empty word. */
    private fun appendWords(sb: StringBuilder, words: JSONArray): Boolean? {
        var firstJoin: Boolean? = null
        for (j in 0 until words.length()) {
            val word = words.getJSONObject(j)
            val part = word.getString("text")
            if (part.isEmpty()) continue
            val join = word.optBoolean("join", false)
            if (firstJoin == null) firstJoin = join
            if (sb.isNotEmpty() && !join &&
                !sb.last().isWhitespace() && !part.first().isWhitespace()) sb.append(' ')
            sb.append(part)
        }
        return firstJoin
    }

    /** Text shown while listening: finalized words plus the current in-progress guess. */
    fun preview(): String {
        val committed = text.toString()
        if (partialText.isEmpty()) return committed
        if (committed.isEmpty()) return partialText
        val needsSpace = !partialJoin && !committed.last().isWhitespace() && !partialText.first().isWhitespace()
        return committed + (if (needsSpace) " " else "") + partialText
    }

    /** Number of committed UTF-16 characters in [preview]; used to color the live caption. */
    fun committedLength(): Int = text.length

    override fun toString() = text.toString().trim()
}

internal data class AudioFrame(val language: Language, val pcm: ShortArray?)

private const val RATE = 16_000
private const val ROTATE_AFTER_SAMPLES = 60L * RATE
private const val PAUSE_SAMPLES = 900 * RATE / 1000

private fun ShortArray.isQuiet(): Boolean {
    var power = 0L
    for (sample in this) {
        val value = sample.toInt()
        if (value !in -650..650) return false
        power += value * value
    }
    return power <= size.toLong() * 200 * 200
}

/**
 * End native full-context sessions on language changes or sustained quiet after the soft
 * sample budget. Never force a pause boundary in continuous speech or end microphone capture.
 */
internal fun transcribeSegments(
    take: () -> AudioFrame,
    cancelled: () -> Boolean,
    decode: (Language, () -> ShortArray?) -> String
): String {
    val text = StringBuilder()
    var pending: AudioFrame? = null
    fun peek() = pending ?: take().also { pending = it }

    while (!cancelled()) {
        val first = peek()
        if (cancelled() || first.pcm == null) break
        val language = first.language
        var samples = 0L
        var quietSamples = 0
        val part = decode(language) next@{
            if (cancelled() || quietSamples >= PAUSE_SAMPLES) return@next null
            val frame = peek()
            if (cancelled() || frame.language != language) return@next null
            val pcm = frame.pcm ?: return@next null
            pending = null
            samples += pcm.size
            if (samples >= ROTATE_AFTER_SAMPLES) {
                quietSamples = if (pcm.isQuiet()) quietSamples + pcm.size else 0
            }
            pcm
        }
        if (part.isNotBlank()) {
            if (text.isNotEmpty()) text.append(' ')
            text.append(part)
        }
    }
    return if (cancelled()) "" else text.toString()
}

/**
 * Index-based audio replay buffer for auto-detect language switching.
 *
 * Unlike iterating a mutable list with an Iterator, integer cursor indexing allows live audio
 * chunks to append while draining buffered audio without ConcurrentModificationException.
 * Within [maxReplaySamples], [rewind] replays from sample 0; once exceeded, buffered history is
 * released and [rewind] returns false so late switches preserve decoded text and continue live.
 */
internal class ReplayBuffer(
    private val take: () -> AudioFrame,
    private val maxReplaySamples: Long = ROTATE_AFTER_SAMPLES
) {
    private val chunks = ArrayList<ShortArray>()
    private var bufferedSamples = 0L
    private var cursor = 0
    private var eof = false
    private var overflowed = false

    val canRewind: Boolean get() = !overflowed
    val isExhausted: Boolean get() = eof && cursor >= chunks.size

    fun seed(initial: List<ShortArray>) {
        for (chunk in initial) {
            if (chunk.isEmpty()) continue
            chunks.add(chunk)
            bufferedSamples += chunk.size
        }
        if (bufferedSamples > maxReplaySamples) overflowed = true
        cursor = 0
    }

    private fun record(chunk: ShortArray) {
        if (overflowed) return
        if (bufferedSamples + chunk.size <= maxReplaySamples) {
            chunks.add(chunk)
            bufferedSamples += chunk.size
        } else {
            overflowed = true
            chunks.clear()
            cursor = 0
        }
    }

    fun next(): ShortArray? {
        if (cursor < chunks.size) {
            val chunk = chunks[cursor++]
            if (overflowed && cursor >= chunks.size) {
                chunks.clear()
                cursor = 0
            }
            return chunk
        }
        if (eof) return null
        val pcm = take().pcm
        if (pcm == null) {
            eof = true
            return null
        }
        record(pcm)
        if (!overflowed) cursor = chunks.size
        return pcm
    }

    fun rewind(): Boolean {
        if (overflowed) return false
        cursor = 0
        return true
    }
}

/**
 * Decode an auto-detected stream with safe mid-utterance language switching:
 * - While within [maxReplaySamples], switching rewinds and re-decodes the full utterance.
 * - After [maxReplaySamples], switching finishes and keeps earlier decoded text, then continues
 *   live audio in the new language (and rotates long pauses just like [transcribeSegments]).
 */
internal fun transcribeAutoSegments(
    initialLanguage: Language,
    candidates: List<Language>,
    initialBuffered: List<ShortArray>,
    initialEof: Boolean,
    take: () -> AudioFrame,
    cancelled: () -> Boolean,
    switchSeq: () -> Long,
    initialSwitchSeq: Long = 0L,
    switchTarget: () -> Language? = { null },
    maxReplaySamples: Long = ROTATE_AFTER_SAMPLES,
    onLanguage: (Language) -> Unit = {},
    onRewind: () -> Unit = {},
    decode: (Language, () -> ShortArray?, () -> Boolean) -> String
): String {
    val replay = ReplayBuffer(
        take = { if (initialEof) AudioFrame(initialLanguage, null) else take() },
        maxReplaySamples = maxReplaySamples
    )
    replay.seed(initialBuffered)
    val ordered = if (candidates.isEmpty()) listOf(initialLanguage) else candidates
    val canSwitch = ordered.size > 1
    var langIndex = ordered.indexOf(initialLanguage).coerceAtLeast(0)
    var language = ordered[langIndex]
    var handledSwitch = initialSwitchSeq
    val accumulated = StringBuilder()

    while (!cancelled()) {
        onLanguage(language)
        var samples = 0L
        var quietSamples = 0
        var lateSwitched = false
        var earlySwitched = false

        val part = decode(
            language,
            next@{
                if (cancelled()) return@next null
                if (canSwitch && switchSeq() != handledSwitch) {
                    if (replay.canRewind) {
                        earlySwitched = true
                    } else {
                        lateSwitched = true
                    }
                    return@next null
                }
                if (!replay.canRewind && quietSamples >= PAUSE_SAMPLES) return@next null
                val pcm = replay.next() ?: return@next null
                samples += pcm.size
                if (!replay.canRewind && samples >= ROTATE_AFTER_SAMPLES) {
                    quietSamples = if (pcm.isQuiet()) quietSamples + pcm.size else 0
                }
                pcm
            },
            {
                if (cancelled()) true
                else if (canSwitch && switchSeq() != handledSwitch && replay.canRewind) {
                    earlySwitched = true
                    true
                } else false
            }
        )

        if (cancelled()) return ""

        val switchedNow = canSwitch && (earlySwitched || lateSwitched || switchSeq() != handledSwitch)
        if (switchedNow) {
            handledSwitch = switchSeq()
            val explicit = switchTarget()?.takeIf { it in ordered }
            if (explicit != null) {
                language = explicit
                langIndex = ordered.indexOf(explicit)
            } else {
                langIndex = (langIndex + 1) % ordered.size
                language = ordered[langIndex]
            }
            if (replay.rewind()) {
                accumulated.setLength(0)
                onRewind()
                continue
            }
            // Past replay window: preserve decoded speech so far and continue live in the new language.
            if (part.isNotBlank()) {
                if (accumulated.isNotEmpty()) accumulated.append(' ')
                accumulated.append(part)
            }
            if (replay.isExhausted) break
            continue
        }

        if (part.isNotBlank()) {
            if (accumulated.isNotEmpty()) accumulated.append(' ')
            accumulated.append(part)
        }
        if (replay.isExhausted) break
    }
    return if (cancelled()) "" else accumulated.toString()
}

/** The owning service serializes all calls, including cleanup, on one decoder thread. */
internal class Decoder(private val pack: Pack) : Closeable {
    private var model = run {
        Models.verifyInstalled(pack)
        TinyAsr.load(pack.asr.path, pack.vad.path, pack.para.path)
    }

    fun transcribe(next: () -> ShortArray?, cancelled: () -> Boolean,
                   onPartial: ((String, Int) -> Unit)? = null,
                   language: Language = pack.language): String {
        check(model != 0L)
        if (cancelled()) return ""
        val session = TinyAsr.start(model, language.code)
        try {
            val transcript = Transcript(captions = onPartial != null)
            var shown = ""
            var shownCommitted = 0
            var postedAt = 0L
            while (!cancelled()) {
                val chunk = next() ?: break
                val events = TinyAsr.push(session, chunk, chunk.size)
                if (events.size > 2) {
                    transcript.accept(events.decodeToString())
                    if (onPartial == null || cancelled()) continue
                    val committed = transcript.committedLength()
                    val now = android.os.SystemClock.uptimeMillis()
                    val preview = transcript.preview()
                    // Throttle guesses, but always flush commits and clears.
                    if (committed == shownCommitted && (preview == shown ||
                        (preview.isNotEmpty() && now - postedAt < 80))) continue
                    shown = preview
                    shownCommitted = committed
                    postedAt = now
                    onPartial(preview, committed)
                }
            }
            if (cancelled()) return ""
            transcript.accept(TinyAsr.finish(session).decodeToString())
            return transcript.toString()
        } finally {
            TinyAsr.end(session)
        }
    }

    override fun close() {
        if (model != 0L) TinyAsr.unload(model)
        model = 0
    }
}
