// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.Context
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.WindowManager

/** One hands-free recording, attached to the caller's own window. */
internal class ShortcutBubble(
    context: Context,
    token: IBinder,
    private val onResult: (String, Boolean) -> Delivery,
    private val onCancel: () -> Unit
) : AutoCloseable {
    private val engine = DictationEngine(context)
    private val sounds = InteractionSounds(context)
    private val main = Handler(Looper.getMainLooper())
    private var ownsHost = false
    private var closed = false
    private var processing = false
    private var started = false
    private var partial = false
    private var pendingText: String? = null
    private var copyInstead = false
    private val bubble: FloatingBubble = FloatingBubble(context, start = ::record, finish = ::finish,
        hostToken = token, switchLanguage = { if (engine.switchLanguage()) Models.selected(context) else null },
        cancel = ::cancel)

    fun start(requireTap: Boolean = false) {
        if (closed || ownsHost) return
        // Publishing an active host hides the persistent bubble. Never do that to a live session.
        if (DictationHost.busy()) return cancel()
        ownsHost = DictationHost.active.compareAndSet(false, true)
        if (!ownsHost) return cancel()
        try {
            bubble.prepare()
            bubble.show()
        } catch (_: WindowManager.BadTokenException) {
            return cancel()
        }
        // Only unaccepted requests from external apps expire, never a recording.
        if (requireTap) main.postDelayed(::cancel, 30_000L) else record()
    }

    private fun record() {
        if (closed || started) return
        started = true
        main.removeCallbacksAndMessages(null)
        BubbleService.clearRecent()
        bubble.listening(true)
        sounds.play(Cue.START)
        engine.dictateRecoverable(bubble::level, { text ->
            if (!processing || text.isBlank()) cancel()
            else if (partial) {
                pendingText = text
                bubble.recovery("Keep partial text?", "Use partial transcript")
            } else deliver(text)
        }, { cancel() }) {
            partial = true
            processing = true
            bubble.processing()
        }
    }

    private fun deliver(text: String) {
        when (val outcome = onResult(text, copyInstead)) {
            Delivery.DONE -> close()
            Delivery.INVALID -> cancel()
            Delivery.OFFER_COPY, Delivery.RETRY_COPY -> {
                if (closed) return
                pendingText = text
                copyInstead = true
                bubble.recovery(if (outcome == Delivery.OFFER_COPY) "Copy instead?" else "Retry copy?",
                    "Copy transcript to clipboard")
            }
        }
    }

    private fun finish() {
        if (closed || !started) return
        pendingText?.let { return deliver(it) }
        if (processing) return
        processing = true
        bubble.processing()
        engine.finish()
        sounds.play(Cue.ACCEPT)
    }

    private fun cancel() {
        if (closed) return
        sounds.play(Cue.CANCEL)
        close()
        onCancel()
    }

    override fun close() {
        if (closed) return
        closed = true
        pendingText = null
        main.removeCallbacksAndMessages(null)
        engine.close()
        bubble.detach()
        sounds.close()
        if (ownsHost) DictationHost.active.value = false
    }
}
