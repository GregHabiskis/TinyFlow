// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.Manifest
import android.app.*
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow

class MicService : Service() {
    companion object {
        internal val running = MutableStateFlow<DictationController?>(null)
        private const val CHANNEL = "bubble"
        private const val STOP = "org.tinyflow.STOP"
    }

    private var engineInstance: DictationEngine? = null
    private var listening = false
    private val engine: DictationEngine get() = engineInstance ?: DictationEngine(this) { value ->
        listening = value
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            getSystemService(NotificationManager::class.java).notify(1, notification())
        }
    }.also { engineInstance = it }
    private val controller = object : DictationController {
        override fun prime() = engine.prime()
        override fun switchLanguage() = engine.switchLanguage()
        override fun activeLanguage() = engine.activeLanguage()
        override fun discardPrime() = engine.discardPrime()
        override fun dictate(level: (Float) -> Unit, result: (String) -> Unit, error: (String) -> Unit) =
            engine.dictate(level, result, error)
        override fun dictateRecoverable(level: (Float) -> Unit, result: (String) -> Unit,
            error: (String) -> Unit, partial: ((String, Int) -> Unit)?, overloaded: () -> Unit,
            onLanguage: ((Language) -> Unit)?) =
            engine.dictateRecoverable(level, result, error, partial, overloaded, onLanguage)
        override fun finish() = engine.finish()
        override fun cancel() = engine.cancel()
    }
    private val pack get() = Models.pack(this)

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (android.os.Build.VERSION.SDK_INT < 33 || intent?.action == STOP || !BubbleState.connected.value) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running.value === controller) return START_NOT_STICKY
        if (!Models.isReady(this)) {
            Toast.makeText(this, "Download your language in TinyFlow first.", Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Floating bubble", NotificationManager.IMPORTANCE_LOW)
        )
        try {
            startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            running.value = controller
        } catch (_: SecurityException) {
            Toast.makeText(this, "Allow microphone access and start TinyFlow again.", Toast.LENGTH_LONG).show()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val stop = PendingIntent.getService(this, 0, Intent(this, MicService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_wave)
            .setContentTitle(if (listening) "TinyFlow is listening" else "TinyFlow bubble is on")
            .setContentText(if (listening) {
                val lang = if (Models.isAuto(this)) "Auto-detect" else pack.language.label
                "Offline dictation · $lang"
            } else "Microphone idle")
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Turn off", stop).build()).build()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) engineInstance?.trimMemory()
    }

    @Deprecated("Required fallback for foreground services under low-memory pressure")
    @Suppress("DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        engineInstance?.trimMemory()
    }

    override fun onDestroy() {
        running.value = null
        engineInstance?.close()
        engineInstance = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
