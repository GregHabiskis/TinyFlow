// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.text.InputType.*
import org.junit.Assert.*
import org.junit.Test

class VoiceIntegrationTest {
    @Test fun gateAllowsOneHolderAtATime() {
        val gate = DictationGate()
        assertFalse(gate.isHeld)
        assertTrue(gate.tryAcquire())
        assertTrue(gate.isHeld)
        assertFalse(gate.tryAcquire())
    }

    @Test fun gateReleaseIsIdempotentAndReusable() {
        val gate = DictationGate()
        gate.release()
        assertFalse(gate.isHeld)
        assertTrue(gate.tryAcquire())
        gate.release()
        gate.release()
        assertFalse(gate.isHeld)
        assertTrue(gate.tryAcquire())
        gate.release()
    }

    @Test fun commitRequiresTheSameUnlockedEditor() {
        assertTrue(canCommitVoice(true, false, TYPE_CLASS_TEXT))
        assertFalse(canCommitVoice(false, false, TYPE_CLASS_TEXT))
        assertFalse(canCommitVoice(true, true, TYPE_CLASS_TEXT))
    }

    @Test fun commitRechecksMissingAndSensitiveEditors() {
        assertFalse(canCommitVoice(true, false, null))
        assertFalse(canCommitVoice(true, false, TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_PASSWORD))
        assertFalse(canCommitVoice(true, false, TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_WEB_PASSWORD))
    }
}
