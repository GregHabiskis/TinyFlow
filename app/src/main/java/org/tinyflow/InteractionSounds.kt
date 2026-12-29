// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool

internal enum class Cue(val sound: Int) {
    START(R.raw.dictation_start),
    CANCEL(R.raw.dictation_cancel),
    ACCEPT(R.raw.dictation_accept)
}

/** Decode once, ahead of the first tap. Never request audio focus or change device volume. */
internal class InteractionSounds(context: Context) : AutoCloseable {
    companion object {
        const val KEY = "interaction_sounds"
        fun preferences(context: Context) =
            context.getSharedPreferences("feedback", Context.MODE_PRIVATE)
    }

    private val settings = preferences(context)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val pool = SoundPool.Builder().setMaxStreams(1).setAudioAttributes(
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    ).build()
    private val loaded = mutableSetOf<Int>()
    private val samples: Map<Cue, Int>

    init {
        pool.setOnLoadCompleteListener { _, id, status -> if (status == 0) loaded.add(id) }
        samples = Cue.entries.associateWith { pool.load(context, it.sound, 1) }
    }

    fun play(cue: Cue) {
        val sample = samples.getValue(cue)
        if (sample !in loaded || !settings.getBoolean(KEY, true) ||
            audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        pool.play(sample, .29f, .29f, 0, 0, 1f)
    }

    override fun close() {
        pool.setOnLoadCompleteListener(null)
        pool.release()
    }
}
