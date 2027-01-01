// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.app.KeyguardManager
import android.content.*
import android.content.res.Configuration
import android.graphics.Rect
import android.hardware.*
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Choreographer
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

class BubbleService : AccessibilityService() {
    companion object {
        internal val snoozeUntil = MutableStateFlow(0L)
        fun resumeBubble() { snoozeUntil.value = 0L }
        val connected = MutableStateFlow(false)
        // Keep shortcut launches out until processing and any recovery prompt are done.
        internal var persistentBusy = false
            private set
        // Some custom editors ignore commitText, which has no success return value.
        val recent = MutableStateFlow<String?>(null)
        private val expiry = Handler(Looper.getMainLooper())
        private val forget = Runnable { recent.value = null }
        private const val CONFIG_GRACE_MS = 3500L
        private const val EDITOR_GRACE_MS = 800L
        private const val REBIND_GRACE_MS = 2500L
        private const val TARGET_GRACE_MS = 2000L
        private const val INSERT_GRACE_MS = 1200L
        fun clearRecent() {
            expiry.removeCallbacks(forget)
            recent.value = null
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    private val windowsManager by lazy { getSystemService(WindowManager::class.java) }
    private var shakeListener: SensorEventListener? = null
    private val wake = Runnable { resumeBubble() }

    private fun snooze() {
        if (session.active || MicService.running.value == null) return
        snoozeUntil.value = SystemClock.elapsedRealtime() + 600_000L
    }

    private fun changeSnooze(until: Long) {
        main.removeCallbacks(wake)
        shakeListener?.let { sensors.unregisterListener(it) }
        shakeListener = null
        if (until == 0L) {
            schedule()
            return
        }
        hide()
        main.postDelayed(wake, (until - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        val detector = ShakeDetector()
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                if (shakeListener !== this) return
                val v = event.values
                if (detector.sample(event.timestamp / 1_000_000, v[0], v[1], v[2])) resumeBubble()
            }
        }
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val shake = sensor != null && sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        if (shake) shakeListener = listener
        toast(if (shake) "TinyFlow snoozed for 10 minutes. Shake to resume."
            else "TinyFlow snoozed for 10 minutes. Open TinyFlow to resume.")
    }

    private val session = Session()
    private var sessionConnection: InputMethod.AccessibilityInputConnection? = null
    private var generation = 0L
    private var reconfiguring = false
    private var pendingEditorChange = false
    private var sessionWidth = 0
    private var sessionHeight = 0
    private var rebindUntil = 0L
    private var allowSameWindowRebind = false
    private var targetLostAt = 0L
    private var pressedEditor: Target? = null
    private var bubble: FloatingBubble? = null
    private var sounds: InteractionSounds? = null
    private var processing = false
    private var awaitingRecovery = false
    private var partialText: String? = null
    private var pendingInsert: String? = null
    private var insertUntil = 0L
    private val choreographer by lazy { Choreographer.getInstance() }
    private var scheduled = false
    private val refresh = Choreographer.FrameCallback {
        scheduled = false
        if (bubble != null) update()
    }
    private var timedOut = false
    private val timeout = Runnable {
        timedOut = true
        finishDictation()
    }
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                clearRecent()
                hide()
            } else schedule()
        }
    }

    override fun onCreateInputMethod() = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            editorChanged(restarting)
        }

        override fun onFinishInput() {
            super.onFinishInput()
            editorChanged(false)
        }
    }

    private fun editorChanged(restarting: Boolean = false) {
        generation++
        if (!(session.active && restarting && bubble?.holding == true)) bubble?.resetTouch()
        if (session.active) {
            // Fold/unfold or an IME restart bumps generation/window id. Keep the session alive
            // briefly; update() rebinds it if the same logical field comes back.
            pendingEditorChange = true
            if (reconfiguring) {
                // configSettle is already armed by enterReconfig().
            } else if (restarting) {
                allowSameWindowRebind = true
                val deadline = SystemClock.elapsedRealtime() + REBIND_GRACE_MS
                if (deadline > rebindUntil) rebindUntil = deadline
                main.removeCallbacks(editorSettle)
                main.removeCallbacks(rebindCheck)
                main.postDelayed(rebindCheck, REBIND_GRACE_MS)
            } else {
                allowSameWindowRebind = false
                main.removeCallbacks(editorSettle)
                main.postDelayed(editorSettle, EDITOR_GRACE_MS)
            }
            schedule()
            return
        }
        schedule()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (bubble != null) return
        sounds = InteractionSounds(this)
        bubble = FloatingBubble(this, ::beginDictation, ::finishDictation, ::prime, ::discardPrime, ::snooze,
            switchLanguage = { if (MicService.running.value?.switchLanguage() == true) Models.selected(this) else null }) {
            if (session.active) {
                cancelDictation()
                sounds?.play(Cue.CANCEL)
            }
        }
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }, RECEIVER_NOT_EXPORTED)
        connected.value = true
        scope.launch {
            DictationHost.active.collect { active ->
                if (active) {
                    bubble?.resetTouch()
                    hide()
                } else schedule()
            }
        }
        scope.launch { snoozeUntil.collect { changeSnooze(it) } }
        scope.launch {
            val bubbleEvents = serviceInfo.eventTypes
            MicService.running.collect { mic ->
                // No window/focus event delivery while the persistent bubble is off.
                serviceInfo = serviceInfo.apply { eventTypes = if (mic == null) 0 else bubbleEvents }
                if (mic == null) {
                    resumeBubble()
                    hide()
                    bubble?.detach()
                } else {
                    bubble?.prepare()
                    schedule()
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) { schedule() }

    private fun schedule() {
        // Merge focus and window events into one query before the next display frame.
        if (scheduled || bubble == null || MicService.running.value == null) return
        scheduled = true
        choreographer.postFrameCallback(refresh)
    }

    // Inspect window bounds and editor metadata only. Never request node trees or surrounding text.
    private val keyboard = Rect()
    private fun target(): Target? {
        if (DictationHost.active.value) return null
        if (MicService.running.value == null) return null
        val deadline = snoozeUntil.value
        if (deadline != 0L) {
            if (SystemClock.elapsedRealtime() < deadline) return null
            resumeBubble()
        }
        val method = inputMethod ?: return null
        val editor = method.currentInputEditorInfo ?: return null
        if (!method.currentInputStarted || method.currentInputConnection == null ||
            !isEligible(editor.inputType)) return null
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
            !getSystemService(android.os.PowerManager::class.java).isInteractive) return null
        val visible = windows
        val app = visible.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
            ?: return null
        val ime = visible.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            ?: return null
        ime.getBoundsInScreen(keyboard)
        if (keyboard.isEmpty) return null
        return Target(generation, app.id, editor.packageName ?: return null,
            editor.inputType, editor.fieldId, editor.fieldName, app.displayId,
            editor.imeOptions and EditorInfo.IME_MASK_ACTION)
    }

    private var openingTop = -1
    private var shown = false
    // Some keyboards report a partially raised window and never send a final bounds event.
    private val settle = Runnable {
        if (shown && target() != null) bubble?.show(keyboard.top)
    }
    private val retry: Runnable = Runnable { schedule() }
    private val rebindCheck: Runnable = Runnable {
        if (session.active && processing) {
            main.removeCallbacks(rebindCheck)
            main.postDelayed(rebindCheck, 200L)
            return@Runnable
        }
        val wasSameWindow = allowSameWindowRebind
        rebindUntil = 0L
        allowSameWindowRebind = false
        if (session.active && pendingEditorChange && !reconfiguring) {
            val current = target()
            val original = session.target
            if (current != null && original != null && original.sameEditor(current) &&
                (wasSameWindow || original.windowId != current.windowId || original.displayId != current.displayId)) {
                finishRebind(current, keepReconfigGrace = false)
                update()
            } else {
                cancelDictation("Editor changed. Nothing inserted.")
                schedule()
            }
            return@Runnable
        }
        if (session.active && target() == null) {
            cancelDictation("Editor changed. Nothing inserted.")
            return@Runnable
        }
        schedule()
    }
    private val reveal = Runnable {
        if (target() == null) {
            if (session.active) {
                main.removeCallbacks(retry)
                main.postDelayed(retry, 120L)
            } else hide()
        } else {
            shown = true
            bubble?.show(keyboard.top)
            main.postDelayed(settle, 220L)
            main.postDelayed(settle, 540L)
        }
    }

    private val editorSettle: Runnable = Runnable {
        if (!pendingEditorChange || reconfiguring || !session.active) return@Runnable
        if (processing) {
            main.removeCallbacks(editorSettle)
            main.postDelayed(editorSettle, 200L)
            return@Runnable
        }
        val grace = rebindUntil - SystemClock.elapsedRealtime()
        if (grace > 0L) {
            main.removeCallbacks(editorSettle)
            main.postDelayed(editorSettle, grace + 50L)
            return@Runnable
        }
        cancelDictation("Editor changed. Nothing inserted.")
        schedule()
    }

    private val configSettle: Runnable = Runnable {
        if (!session.active || !(reconfiguring || pendingEditorChange)) return@Runnable
        if (processing) {
            main.removeCallbacks(configSettle)
            main.postDelayed(configSettle, 200L)
            return@Runnable
        }
        val current = target()
        val original = session.target
        if (current != null && original != null && original.sameEditor(current)) {
            finishRebind(current)
            update()
        } else {
            cancelDictation("Editor changed. Nothing inserted.")
            schedule()
        }
    }

    private fun rebindGrace(): Boolean =
        rebindUntil != 0L && SystemClock.elapsedRealtime() < rebindUntil

    private fun settling(): Boolean = reconfiguring || pendingEditorChange || rebindGrace()

    private fun canRetarget(original: Target?, current: Target?): Boolean {
        if (original == null || current == null || !original.sameEditor(current)) return false
        if (reconfiguring) return true
        if (!rebindGrace()) return false
        // Same-window non-restarting field changes (e.g. Compose/WebView fields with fieldId == 0)
        // must fail closed rather than retargeting to a sibling field during post-fold grace.
        return allowSameWindowRebind || original.windowId != current.windowId ||
            original.displayId != current.displayId
    }

    private fun isVerifiedRetarget(original: Target?, current: Target): Boolean {
        if (original == null) return false
        if (original.sameVerifiedEditor(current)) return true
        val connection = inputMethod?.currentInputConnection
        return allowSameWindowRebind && !reconfiguring &&
            original.windowId == current.windowId && original.displayId == current.displayId &&
            connection != null && connection === sessionConnection
    }

    private fun displayChanged(): Boolean {
        val b = windowsManager.currentWindowMetrics.bounds
        return sessionWidth != 0 && (b.width() != sessionWidth || b.height() != sessionHeight)
    }

    private fun rememberDisplay() {
        val b = windowsManager.currentWindowMetrics.bounds
        sessionWidth = b.width()
        sessionHeight = b.height()
    }

    private fun enterReconfig() {
        rememberDisplay()
        clearTargetLoss()
        reconfiguring = true
        pendingEditorChange = false
        allowSameWindowRebind = false
        main.removeCallbacks(editorSettle)
        main.removeCallbacks(configSettle)
        main.removeCallbacks(retry)
        main.postDelayed(configSettle, CONFIG_GRACE_MS)
        main.removeCallbacks(reveal)
        main.removeCallbacks(settle)
        openingTop = -1
        shown = false
        bubble?.hide()
        bubble?.resetBounds()
    }

    private fun clearTargetLoss() {
        targetLostAt = 0L
        main.removeCallbacks(targetLostCheck)
    }

    private val targetLostCheck: Runnable = Runnable {
        targetLostAt = 0L
        if (session.active && target() == null) {
            if (processing) {
                main.removeCallbacks(targetLostCheck)
                main.postDelayed(targetLostCheck, 200L)
                return@Runnable
            }
            cancelDictation("Editor changed. Nothing inserted.")
        } else schedule()
    }

    private fun finishRebind(current: Target, keepReconfigGrace: Boolean = reconfiguring) {
        val verified = isVerifiedRetarget(session.target, current)
        session.retarget(current, verified = verified)
        sessionConnection = inputMethod?.currentInputConnection
        rememberDisplay()
        clearTargetLoss()
        reconfiguring = false
        pendingEditorChange = false
        allowSameWindowRebind = false
        main.removeCallbacks(configSettle)
        main.removeCallbacks(editorSettle)
        main.removeCallbacks(retry)
        main.removeCallbacks(rebindCheck)
        if (keepReconfigGrace) {
            rebindUntil = SystemClock.elapsedRealtime() + REBIND_GRACE_MS
            main.postDelayed(rebindCheck, REBIND_GRACE_MS)
        } else {
            rebindUntil = 0L
        }
    }

    private fun update() {
        if (session.active && displayChanged()) enterReconfig()
        val current = target()
        if (current == null) {
            if (session.active) {
                if (processing || settling()) {
                    main.removeCallbacks(retry)
                    main.postDelayed(retry, 120L)
                    return
                }
                val now = SystemClock.elapsedRealtime()
                if (targetLostAt == 0L) {
                    targetLostAt = now
                    main.removeCallbacks(targetLostCheck)
                    main.postDelayed(targetLostCheck, TARGET_GRACE_MS)
                }
                if (now - targetLostAt < TARGET_GRACE_MS) {
                    main.removeCallbacks(retry)
                    main.postDelayed(retry, 120L)
                    return
                }
                targetLostAt = 0L
                cancelDictation("Editor changed. Nothing inserted.")
                schedule()
                return
            }
            return hide()
        }
        if (session.active && targetLostAt != 0L) clearTargetLoss()
        if (session.active) {
            val original = session.target
            if (original != current) {
                val movedDisplay = original != null && original.sameEditor(current) &&
                    (original.displayId != current.displayId || displayChanged())
                if (movedDisplay && !reconfiguring) enterReconfig()
                if (canRetarget(original, current)) {
                    finishRebind(current)
                } else if (processing) {
                    // A transcript is being finalized; let attemptInsert resolve the target and
                    // preserve the text instead of cancelling silently under it.
                    main.removeCallbacks(retry)
                    main.postDelayed(retry, 120L)
                    return
                } else {
                    cancelDictation("Editor changed. Nothing inserted.")
                    return
                }
            } else if (reconfiguring || pendingEditorChange) {
                finishRebind(current)
            }
        } else {
            session.refresh(current)
        }
        // Coalesce changing IME bounds while opening, without restarting on unrelated events.
        if (!shown && openingTop != keyboard.top) {
            openingTop = keyboard.top
            main.removeCallbacks(reveal)
            main.postDelayed(reveal, 65L)
        }
    }

    private fun prime() {
        if (session.active) return
        pressedEditor = target() ?: return
        MicService.running.value?.prime()
    }

    private fun discardPrime() {
        pressedEditor = null
        MicService.running.value?.discardPrime()
    }

    private fun beginDictation() {
        if (session.active) return
        val mic = MicService.running.value ?: return hide()
        val current = target() ?: return hide()
        if (pressedEditor != null && pressedEditor != current) return discardPrime()
        pressedEditor = null
        reconfiguring = false
        pendingEditorChange = false
        rebindUntil = 0L
        allowSameWindowRebind = false
        main.removeCallbacks(configSettle)
        main.removeCallbacks(editorSettle)
        main.removeCallbacks(retry)
        main.removeCallbacks(rebindCheck)
        session.start(current)
        sessionConnection = inputMethod?.currentInputConnection
        rememberDisplay()
        clearTargetLoss()
        pendingInsert = null
        insertUntil = 0L
        main.removeCallbacks(insertRetry)
        processing = false
        persistentBusy = true
        timedOut = false
        clearRecent()
        bubble?.listening(true)
        sounds?.play(Cue.START)
        main.postDelayed(timeout, 5 * 60_000L)
        mic.dictateRecoverable({ bubble?.level(it) }, { text ->
            if (awaitingRecovery && text.isNotBlank()) {
                partialText = text
                bubble?.recovery("Keep partial text?", "Insert partial transcript")
            } else insert(text)
        }, ::cancelDictation, bubble?.captionListener()) {
            main.removeCallbacks(timeout)
            timedOut = false
            processing = true
            awaitingRecovery = true
            bubble?.processing()
        }
    }

    private fun finishDictation() {
        partialText?.let { return insert(it) }
        if (processing || !session.active) return
        main.removeCallbacks(timeout)
        processing = true
        bubble?.processing()
        val mic = MicService.running.value ?: return cancelDictation()
        mic.finish()
        if (!timedOut) sounds?.play(Cue.ACCEPT)
    }

    private fun saveRecent(text: String) {
        recent.value = text
        expiry.removeCallbacks(forget)
        expiry.postDelayed(forget, 120_000)
    }

    private fun insert(text: String) {
        if (!processing) return
        pendingInsert = text
        insertUntil = SystemClock.elapsedRealtime() + INSERT_GRACE_MS
        main.removeCallbacks(insertRetry)
        attemptInsert()
    }

    private val insertRetry: Runnable = Runnable { attemptInsert() }

    private fun rejectInsert(text: String) {
        pendingInsert = null
        insertUntil = 0L
        main.removeCallbacks(insertRetry)
        cancelDictation()
        if (text.isNotBlank()) {
            saveRecent(text)
            toast("Editor changed. Copy your transcript from TinyFlow.")
        } else {
            toast("Editor changed. Nothing inserted.")
        }
    }

    private fun deferOrRejectInsert(text: String, definite: Boolean) {
        if (!definite && SystemClock.elapsedRealtime() < insertUntil) {
            main.removeCallbacks(insertRetry)
            main.postDelayed(insertRetry, 80L)
            return
        }
        rejectInsert(text)
    }

    private fun attemptInsert() {
        val text = pendingInsert ?: return
        if (!processing || !session.active) {
            pendingInsert = null
            insertUntil = 0L
            return
        }
        val current = target()
        val original = session.target
        val connection = inputMethod?.currentInputConnection
        val matches = current != null && original != null &&
            (current == original || canRetarget(original, current))
        if (!matches) {
            val definite = current != null && !reconfiguring
            deferOrRejectInsert(text, definite)
            return
        }
        if (connection == null) {
            deferOrRejectInsert(text, false)
            return
        }
        pendingInsert = null
        insertUntil = 0L
        main.removeCallbacks(insertRetry)
        if (current != original) {
            session.retarget(current, verified = isVerifiedRetarget(original, current))
        }
        val outcome = session.confirmDelivery(current)
        cancelDictation()
        when {
            text.isBlank() -> toast(if (outcome == Confirmation.REJECT) "Editor changed. Nothing inserted."
                else "No speech detected. Try again.")
            outcome == Confirmation.REJECT -> {
                saveRecent(text)
                toast("Editor changed. Copy your transcript from TinyFlow.")
            }
            outcome == Confirmation.MANUAL_RECOVERY -> {
                saveRecent(text)
                toast("Display changed. Copy your transcript from TinyFlow.")
            }
            else -> {
                saveRecent(text)
                if (timedOut) {
                    toast("Five-minute limit reached. Copy your text from TinyFlow within two minutes.")
                    return
                }
                runCatching { connection.commitText(text, 1, null) }.onFailure {
                    Log.w("TinyFlow", "insert commit failed", it)
                    toast("Could not insert text. Copy your transcript from TinyFlow.")
                }
            }
        }
    }

    private fun cancelDictation(message: String? = null) {
        main.removeCallbacks(timeout)
        main.removeCallbacks(configSettle)
        main.removeCallbacks(editorSettle)
        main.removeCallbacks(retry)
        main.removeCallbacks(rebindCheck)
        main.removeCallbacks(targetLostCheck)
        main.removeCallbacks(insertRetry)
        pendingInsert = null
        insertUntil = 0L
        reconfiguring = false
        pendingEditorChange = false
        rebindUntil = 0L
        allowSameWindowRebind = false
        targetLostAt = 0L
        sessionConnection = null
        session.cancel()
        persistentBusy = false
        awaitingRecovery = false
        partialText = null
        processing = false
        MicService.running.value?.cancel()
        bubble?.listening(false)
        message?.let(::toast)
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun hide() {
        main.removeCallbacks(reveal)
        main.removeCallbacks(settle)
        openingTop = -1
        shown = false
        bubble?.hide()
        if (session.active) cancelDictation()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (session.active) enterReconfig() else hide()
        bubble?.resetBounds()
        schedule()
    }

    override fun onInterrupt() = hide()

    private fun disconnect() {
        if (bubble == null) return
        connected.value = false
        resumeBubble()
        changeSnooze(0L)
        clearRecent()
        hide()
        if (scheduled) choreographer.removeFrameCallback(refresh)
        scheduled = false
        bubble?.detach()
        bubble = null
        sounds?.close()
        sounds = null
        unregisterReceiver(screen)
        main.removeCallbacksAndMessages(null)
        scope.coroutineContext.cancelChildren()
        stopService(Intent(this, MicService::class.java))
    }

    override fun onUnbind(intent: Intent): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        scope.cancel()
        super.onDestroy()
    }
}
