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
}

/** Only the final, full-context words may be inserted into the editor. */
internal class Transcript {
    private val text = StringBuilder()
    fun accept(json: String) {
        val events = JSONArray(json)
        for (i in 0 until events.length()) {
            val event = events.getJSONObject(i)
            when (event.getString("type")) {
                "replace" -> text.clear() // TinyPar reflows the entire utterance on finish.
                "commit" -> Unit
                else -> continue
            }
            val words = event.getJSONArray("words")
            for (j in 0 until words.length()) {
                val word = words.getJSONObject(j)
                val part = word.getString("text")
                if (part.isEmpty()) continue
                if (text.isNotEmpty() && !word.optBoolean("join", false) &&
                    !text.last().isWhitespace() && !part.first().isWhitespace()) text.append(' ')
                text.append(part)
            }
        }
    }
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

/** The owning service serializes all calls, including cleanup, on one decoder thread. */
internal class Decoder(private val pack: Pack) : Closeable {
    private var model = run {
        Models.verifyInstalled(pack)
        TinyAsr.load(pack.asr.path, pack.vad.path, pack.para.path)
    }

    fun transcribe(next: () -> ShortArray?, cancelled: () -> Boolean): String {
        check(model != 0L)
        val session = TinyAsr.start(model, pack.language.code)
        try {
            val transcript = Transcript()
            while (!cancelled()) {
                val chunk = next() ?: break
                transcript.accept(TinyAsr.push(session, chunk, chunk.size).decodeToString())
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
