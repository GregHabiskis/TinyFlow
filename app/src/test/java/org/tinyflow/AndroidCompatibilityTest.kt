// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidCompatibilityTest {
    @Test fun onlyFullBuildOnAndroid13AndLaterCanUseAccessibilityInput() {
        for (sdk in 28..36) {
            assertEquals("Full API $sdk", sdk >= 33, supportsPersistentBubble(sdk, lite = false))
            assertEquals("Lite API $sdk", false, supportsPersistentBubble(sdk, lite = true))
        }
    }
}
