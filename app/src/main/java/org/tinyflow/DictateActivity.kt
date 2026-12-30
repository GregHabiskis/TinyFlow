// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.Manifest
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.PersistableBundle
import android.speech.RecognizerIntent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback

/** Hosts the shared floating bubble for a recognition request or a tile tap. */
open class DictateActivity : ComponentActivity() {
    companion object {
        const val ACTION_DICTATE = "org.tinyflow.DICTATE"
    }

    private var bubble: ShortcutBubble? = null
    private var resumed = false
    private var started = false
    private var recognizeMode = false
    private var finished = false
    private var attachListener: View.OnAttachStateChangeListener? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The transparent host must not consume touches intended for other windows.
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        setResult(RESULT_CANCELED)
        val tileMode = this is TileDictateActivity && intent?.action == ACTION_DICTATE
        recognizeMode = intent?.action == RecognizerIntent.ACTION_RECOGNIZE_SPEECH &&
            callingActivity != null
        if ((!tileMode && !recognizeMode) || getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            finish()
            return
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = cancelAndFinish()
        })
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            !Models.pack(this).ready) {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing) return
        resumed = true
        val decor = window.decorView
        if (decor.isAttachedToWindow) {
            decor.post { maybeStart() }
        } else {
            val listener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                    view.removeOnAttachStateChangeListener(this)
                    attachListener = null
                    view.post { maybeStart() }
                }
                override fun onViewDetachedFromWindow(view: View) = Unit
            }
            attachListener = listener
            decor.addOnAttachStateChangeListener(listener)
        }
    }

    private fun maybeStart() {
        val decor = window.decorView
        val token = decor.windowToken
        if (!resumed || started || finished || isFinishing || !decor.isAttachedToWindow || token == null) return
        started = true
        val session = ShortcutBubble(this, token, ::onResult, ::cancelAndFinish)
        bubble = session
        // An external app requesting speech recognition is not a user gesture.
        session.start(requireTap = recognizeMode)
    }

    private fun onResult(text: String) {
        if (finished) return
        if (text.isBlank() || getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            cancelAndFinish()
            return
        }
        finished = true
        if (recognizeMode) {
            setResult(RESULT_OK, Intent().putStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS, arrayListOf(text)))
        } else {
            val clip = ClipData.newPlainText("TinyFlow", text)
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
            getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        }
        closeBubble()
        finish()
    }

    private fun cancelAndFinish() {
        if (finished) return
        finished = true
        closeBubble()
        finish()
    }

    private fun closeBubble() {
        val session = bubble
        bubble = null
        session?.close()
    }

    override fun onPause() {
        resumed = false
        attachListener?.let { window.decorView.removeOnAttachStateChangeListener(it) }
        attachListener = null
        if (!isFinishing) cancelAndFinish() else closeBubble()
        super.onPause()
    }

    override fun onDestroy() {
        closeBubble()
        super.onDestroy()
    }
}

class TileDictateActivity : DictateActivity()
