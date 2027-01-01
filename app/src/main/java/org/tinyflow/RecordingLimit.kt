// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

internal enum class RecordingLimit(val minutes: Int, val label: String) {
    FIVE(5, "5 minutes"),
    FIFTEEN(15, "15 minutes"),
    THIRTY(30, "30 minutes"),
    UNLIMITED(0, "Unlimited");

    val durationMs: Long? get() = if (minutes > 0) minutes * 60_000L else null

    companion object {
        const val PREFS_NAME = "recording"
        const val KEY = "limitMinutes"

        fun fromMinutes(value: Int): RecordingLimit =
            entries.firstOrNull { it.minutes == value } ?: FIVE

        fun preferences(context: Context): SharedPreferences =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        fun read(prefs: SharedPreferences): RecordingLimit =
            if (!prefs.contains(KEY)) FIVE else fromMinutes(prefs.getInt(KEY, FIVE.minutes))

        fun selected(context: Context): RecordingLimit = read(preferences(context))

        fun select(context: Context, limit: RecordingLimit) {
            preferences(context).edit { putInt(KEY, limit.minutes) }
        }
    }
}

internal interface ShortcutTimer {
    fun schedule(delayMs: Long, action: () -> Unit): () -> Unit
}

/** Manages timeout, overload and confirmation state for one shortcut dictation session. */
internal class ShortcutSession(
    private val limit: RecordingLimit,
    private val timer: ShortcutTimer,
    private val onProcessing: () -> Unit,
    private val onStopCapture: () -> Unit,
    private val onOfferRecovery: (message: String, confirmLabel: String) -> Unit,
    private val onDeliver: (text: String) -> Unit,
    private val onCancel: () -> Unit,
    private val onAcceptSound: () -> Unit
) {
    private var started = false
    private var processing = false
    private var closed = false
    private var partial = false
    private var limitReached = false
    private var pendingText: String? = null
    private var cancelTimer: (() -> Unit)? = null
    private var generation = 0L

    fun begin() {
        if (closed || started) return
        started = true
        val token = ++generation
        val duration = limit.durationMs ?: return
        cancelTimer = timer.schedule(duration) { onTimeout(token) }
    }

    private fun clearTimer() {
        val cancel = cancelTimer
        cancelTimer = null
        cancel?.invoke()
    }

    private fun onTimeout(token: Long) {
        if (closed || processing || token != generation) return
        cancelTimer = null
        limitReached = true
        processing = true
        onProcessing()
        onStopCapture()
    }

    fun onOverload() {
        if (closed) return
        clearTimer()
        partial = true
        limitReached = false
        processing = true
        onProcessing()
    }

    fun onResult(text: String) {
        if (closed) return
        clearTimer()
        when {
            !processing || text.isBlank() -> onCancel()
            partial -> {
                pendingText = text
                onOfferRecovery("Keep partial text?", "Use partial transcript")
            }
            limitReached -> {
                pendingText = text
                onOfferRecovery("Recording limit reached", "Use recorded transcript")
            }
            else -> onDeliver(text)
        }
    }

    fun offerCopy(text: String, message: String, confirmLabel: String) {
        if (closed) return
        pendingText = text
        onOfferRecovery(message, confirmLabel)
    }

    fun finish() {
        if (closed || !started) return
        pendingText?.let { text ->
            pendingText = null
            onDeliver(text)
            return
        }
        if (processing) return
        clearTimer()
        processing = true
        onProcessing()
        onStopCapture()
        onAcceptSound()
    }

    fun close() {
        if (closed) return
        closed = true
        generation++
        pendingText = null
        clearTimer()
    }
}
