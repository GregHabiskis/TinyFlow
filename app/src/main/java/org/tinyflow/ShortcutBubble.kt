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
    private val onResult: (String) -> Unit,
    private val onCancel: () -> Unit
) : AutoCloseable {
    private val engine = DictationEngine(context)
    private val sounds = InteractionSounds(context)
    private val main = Handler(Looper.getMainLooper())
    private var ownsHost = false
    private var closed = false
    private var processing = false
    private var started = false
    // A timeout is not approval to insert, copy or return a transcript.
    private val timeout = Runnable { cancel() }
    private val bubble: FloatingBubble = FloatingBubble(context, start = ::record, finish = ::finish,
        hostToken = token, switchLanguage = { if (engine.switchLanguage()) Models.selected(context) else null },
        cancel = ::cancel)

    fun start(requireTap: Boolean = false) {
        if (closed || ownsHost) return
        ownsHost = DictationHost.active.compareAndSet(false, true)
        if (!ownsHost || DictationGate.shared.isHeld) return cancel()
        try {
            bubble.prepare()
            bubble.show()
        } catch (_: WindowManager.BadTokenException) {
            return cancel()
        }
        if (requireTap) main.postDelayed(::cancel, 30_000L) else record()
    }

    private fun record() {
        if (closed || started) return
        started = true
        main.removeCallbacksAndMessages(null)
        bubble.listening(true)
        sounds.play(Cue.START)
        main.postDelayed(timeout, 5 * 60_000L)
        engine.dictate(bubble::level, { text ->
            if (!processing || text.isBlank()) cancel()
            else {
                close()
                onResult(text)
            }
        }, { cancel() })
    }

    private fun finish() {
        if (closed || processing) return
        processing = true
        main.removeCallbacks(timeout)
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
        main.removeCallbacksAndMessages(null)
        engine.close()
        bubble.detach()
        sounds.close()
        if (ownsHost) DictationHost.active.value = false
    }
}
