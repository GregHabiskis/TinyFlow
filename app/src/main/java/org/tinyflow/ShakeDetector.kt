// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

/** Require three distinct acceleration peaks, separated by calmer samples. */
internal class ShakeDetector {
    private var last = -1L
    private var count = 0
    private var high = false

    fun sample(ms: Long, x: Float, y: Float, z: Float): Boolean {
        val squared = x*x + y*y + z*z
        if (squared < 15f * 15f) high = false
        if (high || squared < 23f * 23f) return false
        high = true
        if (last >= 0 && ms - last < 90) return false
        count = if (last < 0 || ms - last > 500) 1 else count + 1
        last = ms
        return count >= 3
    }
}
