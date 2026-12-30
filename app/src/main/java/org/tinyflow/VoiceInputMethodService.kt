// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

/** Microphone level bars, fed by [DictationController] level callbacks. */
internal class LevelMeter(context: android.content.Context) : View(context) {
    var inkColor: Int = Color.WHITE

    private val samples = FloatArray(27)
    private val displayed = FloatArray(samples.size)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = resources.displayMetrics.density * 3f
        strokeCap = Paint.Cap.ROUND
    }

    fun addLevel(value: Float) {
        samples.copyInto(samples, 0, 1)
        samples[samples.lastIndex] = value
        postInvalidateOnAnimation()
    }

    fun reset() {
        samples.fill(0f)
        displayed.fill(0f)
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        pen.color = inkColor
        val cy = height / 2f
        val density = resources.displayMetrics.density
        val moving = isAttachedToWindow && android.animation.ValueAnimator.areAnimatorsEnabled()
        val inset = density * 14f
        val count = 10
        for (i in 0 until count) {
            val target = samples[i + samples.size - count]
            val delta = target - displayed[i]
            if (moving && kotlin.math.abs(delta) > .015f) {
                displayed[i] += delta * .46f
                if (moving) postInvalidateOnAnimation()
            } else displayed[i] = target
            val x = inset + (i + 1) * (width - 2 * inset) / (count + 1f)
            val h = density * (.15f + displayed[i] * 14)
            canvas.drawLine(x, cy - h, x, cy + h, pen)
        }
    }
}

/** Space dictated text sensibly against whatever surrounds the cursor. */
internal fun spaced(text: String, before: Char?, after: Char?): String {
    val out = StringBuilder()
    if (before != null && !before.isWhitespace()) out.append(' ')
    out.append(text)
    if (after?.isLetter() == true) out.append(' ')
    return out.toString()
}

/**
 * Shortcut ("voice") IME: HeliBoard's microphone button — and any other
 * keyboard honouring auxiliary voice subtypes — switches to this service,
 * which records in place of the keyboard and commits text into the same
 * editor, then switches back.
 */
class VoiceInputMethodService : InputMethodService() {
    private val main = Handler(Looper.getMainLooper())
    private var engine: DictationEngine? = null
    private var sounds: InteractionSounds? = null
    private var sessionActive = false
    private var processing = false
    private var root: View? = null
    private lateinit var status: TextView
    private lateinit var meter: LevelMeter
    private lateinit var cancelButton: ImageButton
    private lateinit var doneButton: ImageButton

    private val timeout = Runnable { finishDictation() }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    override fun onCreate() {
        super.onCreate()
        engine = DictationEngine(this)
        sounds = InteractionSounds(this)
    }

    override fun onCreateInputView(): View {
        root?.let { return it }
        val prefs = FloatingBubble.preferences(this)
        val controls = prefs.getInt(BubbleStyle.CONTROLS, Color.BLACK)
        val fill = BubbleStyle.fill(controls, BubbleStyle.opacity(prefs, true))
        val ink = BubbleStyle.ink(controls)

        status = TextView(this).apply {
            text = "Listening…"
            textSize = 15f
            setTextColor(ink)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(6))
        }
        meter = LevelMeter(this).apply {
            inkColor = ink
            contentDescription = "Microphone level"
        }
        cancelButton = ImageButton(this).apply {
            setImageResource(R.drawable.ic_cancel)
            setColorFilter(ink)
            setBackgroundColor(Color.TRANSPARENT)
            isSoundEffectsEnabled = false
            contentDescription = "Cancel dictation"
            setOnClickListener {
                BubbleStyle.tick(this, prefs)
                cancelDictation()
            }
        }
        doneButton = ImageButton(this).apply {
            setImageResource(R.drawable.ic_done)
            setColorFilter(ink)
            setBackgroundColor(Color.TRANSPARENT)
            isSoundEffectsEnabled = false
            contentDescription = "Finish and insert dictation"
            setOnClickListener {
                BubbleStyle.tick(this, prefs)
                finishDictation()
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(cancelButton, dp(52), dp(52))
            addView(meter, LinearLayout.LayoutParams(0, dp(52), 1f))
            addView(doneButton, dp(52), dp(52))
        }
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = 0f
                setColor(fill)
            }
            addView(status, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52)))
        }
        root = view
        return view
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        DictationHost.active.value = true
        getWindow().window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (sessionActive) return
        onCreateInputView()
        when {
            !isEligible(info.inputType) -> {
                toast("TinyFlow doesn't dictate into password fields.")
                switchBack()
                return
            }
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> {
                toast("Allow microphone access in TinyFlow first.")
                switchBack()
                return
            }
            !Models.pack(this).ready -> {
                toast("Download your language in TinyFlow first.")
                switchBack()
                return
            }
        }
        sessionActive = true
        processing = false
        meter.reset()
        cancelButton.isEnabled = true
        doneButton.isEnabled = true
        status.text = "Listening… tap ✓ to insert, × to cancel"
        sounds?.play(Cue.START)
        engine?.dictate({ meter.addLevel(it) }, ::insert, ::fail)
        main.postDelayed(timeout, 5 * 60_000L)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        DictationHost.active.value = false
        getWindow().window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        main.removeCallbacks(timeout)
        if (sessionActive) {
            sessionActive = false
            engine?.cancel()
        }
        processing = false
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        engine?.close()
        engine = null
        sounds?.close()
        sounds = null
        DictationHost.active.value = false
        super.onDestroy()
    }

    private fun finishDictation() {
        if (processing || !sessionActive) return
        main.removeCallbacks(timeout)
        processing = true
        status.text = "Transcribing…"
        cancelButton.isEnabled = false
        doneButton.isEnabled = false
        sounds?.play(Cue.ACCEPT)
        engine?.finish()
    }

    private fun cancelDictation() {
        if (!sessionActive) {
            switchBack()
            return
        }
        main.removeCallbacks(timeout)
        sessionActive = false
        processing = false
        engine?.cancel()
        sounds?.play(Cue.CANCEL)
        switchBack()
    }

    private fun insert(text: String) {
        if (!sessionActive) return
        main.removeCallbacks(timeout)
        sessionActive = false
        processing = false
        if (text.isBlank()) {
            toast("No speech detected. Try again.")
            sounds?.play(Cue.CANCEL)
        } else {
            val connection = currentInputConnection
            if (connection != null) {
                val before = connection.getTextBeforeCursor(1, 0)?.lastOrNull()
                val after = connection.getTextAfterCursor(1, 0)?.firstOrNull()
                connection.commitText(spaced(text, before, after), 1, null)
            } else {
                toast("Couldn't insert the transcript.")
            }
        }
        switchBack()
    }

    private fun fail(message: String) {
        main.removeCallbacks(timeout)
        sessionActive = false
        processing = false
        toast(message)
        sounds?.play(Cue.CANCEL)
        switchBack()
    }

    private fun switchBack() {
        if (!switchToPreviousInputMethod()) switchToNextInputMethod(false)
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
