// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.content.SharedPreferences
import android.graphics.Color
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.core.graphics.ColorUtils

internal object BubbleStyle {
    const val BUBBLE = "bubbleColor"
    const val CONTROLS = "controlColor"
    const val ALPHA = "idleAlpha"
    const val CONTROL_ALPHA = "controlAlpha"
    const val HAPTICS = "haptics"

    fun opacity(prefs: SharedPreferences, controls: Boolean): Int {
        val legacy = prefs.getInt(FloatingBubble.OPACITY, 100) * 72 / 100
        return if (controls) prefs.getInt(CONTROL_ALPHA, 72).coerceIn(20, 100)
            else prefs.getInt(ALPHA, legacy).coerceIn(20, 100)
    }

    fun fill(color: Int, percent: Int) = ColorUtils.setAlphaComponent(color, (percent * 255 + 50) / 100)
    fun ink(color: Int) = if (ColorUtils.calculateLuminance(color) > .34) Color.BLACK else Color.WHITE

    fun tick(view: View, prefs: SharedPreferences) {
        if (prefs.getBoolean(HAPTICS, true)) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }
}
