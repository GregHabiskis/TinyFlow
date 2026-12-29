// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.junit.Assert.*
import org.junit.Test

class ShakeDetectorTest {
    @Test fun sustainedAccelerationAndOrdinaryMovementDoNotWake() {
        val detector = ShakeDetector()
        repeat(100) { assertFalse(detector.sample(it * 20L, 0f, 0f, 12f)) }
        repeat(100) { assertFalse(detector.sample(2000 + it * 20L, 30f, 0f, 0f)) }
    }

    @Test fun onlyThreeQuickDistinctPeaksWake() {
        val detector = ShakeDetector()
        fun bump(time: Long): Boolean {
            detector.sample(time - 10, 0f, 0f, 10f)
            return detector.sample(time, 25f, 0f, 0f)
        }
        assertFalse(bump(100))
        assertFalse(bump(800))
        assertFalse(bump(840))
        assertFalse(bump(990))
        assertTrue(bump(1200))
    }
}
