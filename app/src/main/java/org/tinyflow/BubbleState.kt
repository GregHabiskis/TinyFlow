// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow

internal fun supportsPersistentBubble(sdk: Int, lite: Boolean) = sdk >= 33 && !lite

internal val persistentBubbleAvailable
    get() = supportsPersistentBubble(Build.VERSION.SDK_INT, BuildConfig.LITE_BUILD)

// Shared entry points must not load the API 33 accessibility InputMethod on older phones.
internal object BubbleState {
    val snoozeUntil = MutableStateFlow(0L)
    fun resumeBubble() { snoozeUntil.value = 0L }
    val connected = MutableStateFlow(false)
    var persistentBusy = false
    val recent = MutableStateFlow<String?>(null)
    private val expiry = Handler(Looper.getMainLooper())
    private val forget = Runnable { recent.value = null }

    fun clearRecent() {
        expiry.removeCallbacks(forget)
        recent.value = null
    }

    fun rememberRecent(text: String) {
        clearRecent()
        recent.value = text
        expiry.postDelayed(forget, 120_000)
    }
}
