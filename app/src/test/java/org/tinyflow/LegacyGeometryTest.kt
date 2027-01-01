// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.junit.Assert.assertEquals
import org.junit.Test

class LegacyGeometryTest {
    private val none = LegacyEdges(0, 0, 0, 0)

    @Test fun portraitStatusAndNavigation() {
        assertEquals(LegacyEdges(0, 24, 1080, 2340),
            legacySafeArea(1080, 2400, 1080, 2340, LegacyEdges(0, 24, 0, 60), none, 24))
    }

    @Test fun landscapeNavigationOnEitherSide() {
        assertEquals(LegacyEdges(80, 24, 2400, 1080),
            legacySafeArea(2400, 1080, 2320, 1080, LegacyEdges(80, 24, 0, 0), none, 24))
        assertEquals(LegacyEdges(0, 24, 2320, 1080),
            legacySafeArea(2400, 1080, 2320, 1080, LegacyEdges(0, 24, 80, 0), none, 24))
    }

    @Test fun fallbackUsesDisplayDifferenceWhenNavigationInsetsUnavailable() {
        assertEquals(LegacyEdges(0, 30, 2320, 1080),
            legacySafeArea(2400, 1080, 2320, 1080, none, none, 30))
        assertEquals(LegacyEdges(0, 24, 1080, 2340),
            legacySafeArea(1080, 2400, 1080, 2340, none, none, 24))
    }

    @Test fun cutoutAndVisibleFrameTopAreRespected() {
        assertEquals(LegacyEdges(50, 40, 2380, 1050),
            legacySafeArea(2400, 1080, 2400, 1080, LegacyEdges(0, 24, 0, 0),
                LegacyEdges(50, 35, 20, 30), 40))
    }

    @Test fun keyboardUsesFrameRelativeToAlreadyInsetSafeBottom() {
        val safeBottom = 2340
        assertEquals(Int.MAX_VALUE, legacyKeyboardTop(2340, 2340, safeBottom, 100))
        assertEquals(Int.MAX_VALUE, legacyKeyboardTop(2240, 2340, safeBottom, 100))
        assertEquals(1700, legacyKeyboardTop(1700, 2340, safeBottom, 100))
        assertEquals(1700, legacyKeyboardTop(Int.MAX_VALUE, 1700, safeBottom, 100))
        assertEquals(Int.MAX_VALUE, legacyKeyboardTop(Int.MAX_VALUE, Int.MAX_VALUE, safeBottom, 100))
    }
}
