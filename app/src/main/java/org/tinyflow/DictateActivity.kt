// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.Manifest
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import kotlin.math.roundToInt

/**
 * Standalone dictation panel. Handles the generic
 * `android.speech.action.RECOGNIZE_SPEECH` intent (returns the transcript
 * in [RecognizerIntent.EXTRA_RESULTS]) and the Quick Settings tile
 * (copies the transcript to the clipboard).
 */
class DictateActivity : ComponentActivity() {
    companion object {
        const val ACTION_DICTATE = "org.tinyflow.DICTATE"
        const val EXTRA_MODE = "org.tinyflow.extra.MODE"
        const val MODE_RECOGNIZE = "recognize"
        const val MODE_TILE = "tile"
    }

    private enum class Phase { RECORDING, PROCESSING, DONE }

    private val main = Handler(Looper.getMainLooper())
    private var engine: DictationEngine? = null
    private var sounds: InteractionSounds? = null
    private var phase = Phase.RECORDING
    private var started = false
    private var recognizeMode = false
    private lateinit var status: TextView
    private lateinit var transcript: TextView
    private lateinit var meter: LevelMeter
    private lateinit var cancelButton: ImageButton
    private lateinit var doneButton: ImageButton

    private val timeout = Runnable { finishDictation() }

    private val requestMic = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) maybeStart() else {
            toast("Microphone permission is needed to dictate.")
            closeCanceled()
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        recognizeMode = intent?.action == RecognizerIntent.ACTION_RECOGNIZE_SPEECH ||
            intent?.getStringExtra(EXTRA_MODE) == MODE_RECOGNIZE
        engine = DictationEngine(this)
        sounds = InteractionSounds(this)
        onBackPressedDispatcher.addCallback(this,
            object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (phase == Phase.DONE) finish() else cancelAndFinish()
                }
            })
        buildUi()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            maybeStart()
        } else {
            requestMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun buildUi() {
        val prefs = FloatingBubble.preferences(this)
        val controls = prefs.getInt(BubbleStyle.CONTROLS, Color.BLACK)
        val fill = BubbleStyle.fill(controls, BubbleStyle.opacity(prefs, true))
        val ink = BubbleStyle.ink(controls)

        status = TextView(this).apply {
            text = "Listening…"
            textSize = 16f
            setTextColor(ink)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(8))
        }
        transcript = TextView(this).apply {
            textSize = 16f
            setTextColor(ink)
            gravity = Gravity.CENTER
            setTextIsSelectable(true)
            visibility = View.GONE
            setPadding(0, 0, 0, dp(8))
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
                if (phase == Phase.DONE) finish() else cancelAndFinish()
            }
        }
        doneButton = ImageButton(this).apply {
            setImageResource(R.drawable.ic_done)
            setColorFilter(ink)
            setBackgroundColor(Color.TRANSPARENT)
            isSoundEffectsEnabled = false
            contentDescription = "Finish dictation"
            setOnClickListener {
                BubbleStyle.tick(this, prefs)
                if (phase == Phase.DONE) finish() else finishDictation()
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(cancelButton, dp(52), dp(52))
            addView(meter, LinearLayout.LayoutParams(0, dp(56), 1f))
            addView(doneButton, dp(52), dp(52))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(18), dp(20), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(fill)
            }
            addView(status, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(transcript, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(56)))
        }
        val root = android.widget.FrameLayout(this).apply {
            setBackgroundColor(Color.argb(140, 0, 0, 0))
            addView(card, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            ).apply { setMargins(dp(24), dp(24), dp(24), dp(24)) })
        }
        setContentView(root)
    }

    private fun maybeStart() {
        if (started) return
        started = true
        if (!Models.pack(this).ready) {
            toast("Download your language in TinyFlow first.")
            if (!recognizeMode) {
                startActivity(Intent(this, MainActivity::class.java))
            }
            closeCanceled()
            return
        }
        phase = Phase.RECORDING
        meter.reset()
        status.text = "Listening… tap ✓ to finish, × to cancel"
        sounds?.play(Cue.START)
        engine?.dictate({ meter.addLevel(it) }, ::onResult, ::onError)
        main.postDelayed(timeout, 5 * 60_000L)
    }

    private fun finishDictation() {
        if (phase != Phase.RECORDING) return
        main.removeCallbacks(timeout)
        phase = Phase.PROCESSING
        status.text = "Transcribing…"
        cancelButton.isEnabled = false
        doneButton.isEnabled = false
        sounds?.play(Cue.ACCEPT)
        engine?.finish()
    }

    private fun onResult(text: String) {
        main.removeCallbacks(timeout)
        if (text.isBlank()) {
            if (recognizeMode) {
                closeCanceled()
            } else {
                phase = Phase.DONE
                status.text = "No speech detected. Try again."
                doneButton.contentDescription = "Done"
                cancelButton.isEnabled = true
                doneButton.isEnabled = true
            }
            return
        }
        if (recognizeMode) {
            val result = Intent()
                .putStringArrayListExtra(
                    RecognizerIntent.EXTRA_RESULTS,
                    arrayListOf(text)
                )
            setResult(RESULT_OK, result)
            finish()
            return
        }
        phase = Phase.DONE
        copySensitive(text)
        transcript.text = text
        transcript.visibility = View.VISIBLE
        status.text = "Copied to clipboard"
        doneButton.contentDescription = "Done"
        cancelButton.isEnabled = true
        doneButton.isEnabled = true
    }

    private fun onError(message: String) {
        main.removeCallbacks(timeout)
        toast(message)
        if (recognizeMode) {
            closeCanceled()
        } else {
            phase = Phase.DONE
            status.text = message
            cancelButton.isEnabled = true
            doneButton.isEnabled = true
        }
    }

    private fun cancelAndFinish() {
        main.removeCallbacks(timeout)
        sounds?.play(Cue.CANCEL)
        engine?.cancel()
        closeCanceled()
    }

    private fun closeCanceled() {
        if (recognizeMode) setResult(RESULT_CANCELED, null)
        finish()
    }

    private fun copySensitive(text: String) {
        val clip = ClipData.newPlainText("TinyFlow", text)
        clip.description.extras = android.os.PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    override fun onStart() {
        super.onStart()
        DictationHost.active.value = true
        requestTileUpdate()
    }

    override fun onStop() {
        DictationHost.active.value = false
        requestTileUpdate()
        super.onStop()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        DictationHost.active.value = false
        engine?.close()
        engine = null
        sounds?.close()
        sounds = null
        super.onDestroy()
    }

    private fun requestTileUpdate() {
        try {
            TileService.requestListeningState(
                this,
                ComponentName(this, DictationTileService::class.java)
            )
        } catch (_: Exception) {
            // Tile not added; nothing to refresh.
        }
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
