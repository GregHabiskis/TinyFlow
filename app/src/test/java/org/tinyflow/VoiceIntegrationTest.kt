// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.text.InputType.*
import org.junit.Assert.*
import org.junit.Test

class VoiceIntegrationTest {
    @Test fun gateAllowsOneHolderAtATime() {
        val gate = DictationGate()
        assertFalse(gate.isHeld)
        assertTrue(gate.tryAcquire(this))
        assertTrue(gate.isHeld)
        assertFalse(gate.tryAcquire(Any()))
    }

    @Test fun gateReleaseIsIdempotentAndReusable() {
        val gate = DictationGate()
        gate.release(this)
        assertFalse(gate.isHeld)
        assertTrue(gate.tryAcquire(this))
        gate.release(this)
        gate.release(this)
        assertFalse(gate.isHeld)
        assertTrue(gate.tryAcquire(this))
        gate.release(this)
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

    @Test fun restartRequiresAnIdentifiableMatchingEditor() {
        val field = VoiceField("mail", 42, "subject")
        assertTrue(field.matchesRestart(field.copy(), sameConnection = false))
        assertFalse(field.matchesRestart(field.copy(app = "chat"), true))
        assertFalse(field.matchesRestart(field.copy(id = 43), true))
        assertFalse(field.matchesRestart(field.copy(name = "body"), true))
        val anonymous = VoiceField("mail", 0, null)
        assertFalse(anonymous.matchesRestart(anonymous, false))
        assertTrue(anonymous.matchesRestart(anonymous, true))
    }

    @Test fun failedInsertOnlyCopiesAfterConfirmationAndRevalidation() {
        var inserts = 0
        var copies = 0
        fun send(eligible: Boolean, copyInstead: Boolean) = deliverVoice(eligible, copyInstead,
            insert = { inserts++; false }, copy = { copies++; true })
        assertEquals(Delivery.OFFER_COPY, send(true, false))
        assertEquals(Delivery.INVALID, send(false, true))
        assertEquals(0, copies)
        assertEquals(Delivery.DONE, send(true, true))
        assertEquals(1, inserts)
        assertEquals(1, copies)
    }

    @Test fun copyFailureIsRetryableWithoutInsertingAgain() {
        assertEquals(Delivery.RETRY_COPY, deliverVoice(true, true,
            { error("must not insert again") }, { false }))
        assertEquals(Delivery.DONE, deliverVoice(true, false,
            { true }, { error("must not copy a successful insertion") }))
    }
}
