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

        private var shared: SoundBank? = null

        @Synchronized
        private fun bank(context: Context): SoundBank =
            shared ?: SoundBank(context.applicationContext).also { shared = it }
    }

    private val bank = bank(context)
    private var closed = false

    fun play(cue: Cue) {
        synchronized(bank) {
            if (!closed) bank.play(this, cue)
        }
    }

    override fun close() {
        synchronized(bank) {
            closed = true
            bank.cancelPending(this)
        }
    }
}

/** Lives for the application process so closing a caller never cuts off a playing cue. */
private class SoundBank(context: Context) {
    private val settings = InteractionSounds.preferences(context)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val pool = SoundPool.Builder().setMaxStreams(1).setAudioAttributes(
        AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
    ).build()
    private val loaded = mutableSetOf<Int>()
    private val samples = mutableMapOf<Cue, Int>()
    private var pendingStart: InteractionSounds? = null

    init {
        synchronized(this) {
            pool.setOnLoadCompleteListener { _, id, status ->
                synchronized(this) {
                    if (status == 0) loaded.add(id)
                    if (id == samples[Cue.START]) {
                        val pending = pendingStart
                        pendingStart = null
                        if (status == 0 && pending != null && enabled()) playSample(id)
                    }
                }
            }
            Cue.entries.forEach { samples[it] = pool.load(context, it.sound, 1) }
        }
    }

    fun play(owner: InteractionSounds, cue: Cue) {
        pendingStart = null
        if (!enabled()) return
        val sample = samples.getValue(cue)
        if (sample !in loaded) {
            if (cue == Cue.START) pendingStart = owner
            return
        }
        playSample(sample)
    }

    fun cancelPending(owner: InteractionSounds) {
        if (pendingStart === owner) pendingStart = null
    }

    private fun enabled() = settings.getBoolean(InteractionSounds.KEY, true) &&
        audio.ringerMode == AudioManager.RINGER_MODE_NORMAL

    private fun playSample(sample: Int) {
        pool.play(sample, .29f, .29f, 0, 0, 1f)
    }
}
