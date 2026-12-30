// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.Manifest
import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.view.View
import android.view.inputmethod.EditorInfo

internal fun spaced(text: String, before: Char?, after: Char?): String = buildString {
    if (before != null && !before.isWhitespace()) append(' ')
    append(text)
    if (after?.isLetter() == true) append(' ')
}

/** The IME owns the input connection; only the floating controls are visible. */
class VoiceInputMethodService : InputMethodService() {
    private var bubble: ShortcutBubble? = null
    private var generation = 0L

    override fun onEvaluateFullscreenMode() = false

    // A zero-height input view anchors the bubble without reserving keyboard space.
    override fun onCreateInputView(): View = object : View(this) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), 0)
        }
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (bubble != null) {
            switchBack()
            return
        }
        val id = ++generation
        val decor = window.window?.decorView ?: return switchBack()
        decor.post {
            if (generation != id) return@post
            val token = decor.windowToken
            val editor = currentInputConnection
            if (token == null || editor == null || !isEligible(info.inputType) ||
                getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
                !Models.pack(this).ready) {
                switchBack()
                return@post
            }
            val session = ShortcutBubble(this, token, { text ->
                if (generation == id && editor === currentInputConnection) {
                    val before = editor.getTextBeforeCursor(1, 0)?.lastOrNull()
                    val after = editor.getTextAfterCursor(1, 0)?.firstOrNull()
                    editor.commitText(spaced(text, before, after), 1)
                }
                switchBack()
            }, ::switchBack)
            bubble = session
            session.start()
        }
    }

    private fun stop() {
        generation++
        bubble?.close()
        bubble = null
    }

    private fun switchBack() {
        stop()
        if (!switchToPreviousInputMethod()) switchToNextInputMethod(false)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        stop()
        super.onFinishInputView(finishingInput)
    }

    override fun onDestroy() {
        stop()
        super.onDestroy()
    }
}
