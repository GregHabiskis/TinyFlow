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

/** A language boundary ends the decoder session, not the microphone session.
 * Keep the first frame in the new language for the next decoder. */
internal fun transcribeSegments(
    take: () -> AudioFrame,
    cancelled: () -> Boolean,
    decode: (Language, () -> ShortArray?) -> String
): String {
    val parts = mutableListOf<String>()
    var frame = take()
    while (frame.pcm != null && !cancelled()) {
        val language = frame.language
        val text = decode(language) {
            if (frame.language != language || frame.pcm == null) null
            else frame.pcm.also { frame = take() }
        }
        if (text.isNotBlank()) parts.add(text)
    }
    return if (cancelled()) "" else parts.joinToString(" ")
}

/** The owning service serializes all calls, including cleanup, on one decoder thread. */
internal class Decoder(private val pack: Pack) : Closeable {
    private var model = TinyAsr.load(pack.asr.path, pack.vad.path, pack.para.path)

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
