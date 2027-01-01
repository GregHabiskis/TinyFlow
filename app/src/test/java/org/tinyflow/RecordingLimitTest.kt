// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.junit.Assert.*
import org.junit.Test

class RecordingLimitTest {
    private class FakeTimer : ShortcutTimer {
        data class Entry(val delayMs: Long, val action: () -> Unit, var cancelled: Boolean = false)
        val entries = mutableListOf<Entry>()

        override fun schedule(delayMs: Long, action: () -> Unit): () -> Unit {
            val entry = Entry(delayMs, action)
            entries.add(entry)
            return { entry.cancelled = true }
        }

        fun fireLatest() {
            entries.lastOrNull()?.let { if (!it.cancelled) it.action() }
        }

        fun fireRaw(index: Int) {
            entries[index].action()
        }
    }

    private class Harness(limit: RecordingLimit) {
        val timer = FakeTimer()
        var processingCalls = 0
        var stopCalls = 0
        var acceptSounds = 0
        var cancels = 0
        val deliveries = mutableListOf<String>()
        val recoveries = mutableListOf<Pair<String, String>>()
        val session = ShortcutSession(
            limit = limit,
            timer = timer,
            onProcessing = { processingCalls++ },
            onStopCapture = { stopCalls++ },
            onOfferRecovery = { msg, label -> recoveries.add(msg to label) },
            onDeliver = { deliveries.add(it) },
            onCancel = { cancels++ },
            onAcceptSound = { acceptSounds++ }
        )
    }

    @Test fun limitOptionsAndFallbacks() {
        assertEquals(5 * 60_000L, RecordingLimit.FIVE.durationMs)
        assertEquals(15 * 60_000L, RecordingLimit.FIFTEEN.durationMs)
        assertEquals(30 * 60_000L, RecordingLimit.THIRTY.durationMs)
        assertNull(RecordingLimit.UNLIMITED.durationMs)

        assertEquals(RecordingLimit.FIVE, RecordingLimit.fromMinutes(5))
        assertEquals(RecordingLimit.FIFTEEN, RecordingLimit.fromMinutes(15))
        assertEquals(RecordingLimit.THIRTY, RecordingLimit.fromMinutes(30))
        assertEquals(RecordingLimit.UNLIMITED, RecordingLimit.fromMinutes(0))
        assertEquals(RecordingLimit.FIVE, RecordingLimit.fromMinutes(-1))
        assertEquals(RecordingLimit.FIVE, RecordingLimit.fromMinutes(7))
        assertEquals(RecordingLimit.FIVE, RecordingLimit.fromMinutes(999))
    }

    @Test fun schedulesConfiguredDurationAndSkipsUnlimited() {
        for (limit in listOf(RecordingLimit.FIVE, RecordingLimit.FIFTEEN, RecordingLimit.THIRTY)) {
            val h = Harness(limit)
            h.session.begin()
            assertEquals(1, h.timer.entries.size)
            assertEquals(limit.durationMs, h.timer.entries.single().delayMs)
            assertFalse(h.timer.entries.single().cancelled)
        }
        val unlimited = Harness(RecordingLimit.UNLIMITED)
        unlimited.session.begin()
        assertTrue(unlimited.timer.entries.isEmpty())
    }

    @Test fun beginTwiceDoesNotResetTimer() {
        val h = Harness(RecordingLimit.FIVE)
        h.session.begin()
        h.session.begin()
        assertEquals(1, h.timer.entries.size)
        assertFalse(h.timer.entries.single().cancelled)
    }

    @Test fun manualFinishBeforeTimeoutCancelsTimerAndDeliversOnce() {
        val h = Harness(RecordingLimit.FIVE)
        h.session.begin()
        h.session.finish()
        assertTrue(h.timer.entries.single().cancelled)
        assertEquals(1, h.stopCalls)
        assertEquals(1, h.acceptSounds)
        h.timer.fireRaw(0)
        h.session.onResult("Hello world")
        assertEquals(listOf("Hello world"), h.deliveries)
        assertTrue(h.recoveries.isEmpty())
        assertEquals(0, h.cancels)
    }

    @Test fun closeBeforeTimeoutPreventsStaleCallback() {
        val h = Harness(RecordingLimit.FIVE)
        h.session.begin()
        h.session.close()
        assertTrue(h.timer.entries.single().cancelled)
        h.timer.fireRaw(0)
        assertEquals(0, h.stopCalls)
        assertEquals(0, h.processingCalls)
        assertTrue(h.deliveries.isEmpty())
    }

    @Test fun staleTimeoutFromPreviousSessionDoesNotAffectNewSession() {
        val first = Harness(RecordingLimit.FIVE)
        first.session.begin()
        first.session.close()
        val second = Harness(RecordingLimit.FIFTEEN)
        second.session.begin()
        first.timer.fireRaw(0)
        assertEquals(0, second.stopCalls)
        assertEquals(0, second.processingCalls)
        assertFalse(second.timer.entries.single().cancelled)
    }

    @Test fun timeoutStopsCaptureAndRequiresExplicitConfirmation() {
        val h = Harness(RecordingLimit.FIVE)
        h.session.begin()
        h.timer.fireLatest()
        assertEquals(1, h.processingCalls)
        assertEquals(1, h.stopCalls)
        assertEquals(0, h.acceptSounds)
        assertTrue(h.deliveries.isEmpty())

        h.session.onResult("Part one. Part two.")
        assertTrue("Timeout must never auto-deliver", h.deliveries.isEmpty())
        assertEquals(listOf("Recording limit reached" to "Use recorded transcript"), h.recoveries)

        h.session.finish()
        assertEquals(listOf("Part one. Part two."), h.deliveries)
        h.session.finish()
        assertEquals("Confirm must not deliver twice", 1, h.deliveries.size)
    }

    @Test fun timeoutWithEmptyTranscriptCancelsGracefully() {
        val h = Harness(RecordingLimit.FIVE)
        h.session.begin()
        h.timer.fireLatest()
        h.session.onResult("   ")
        assertTrue(h.deliveries.isEmpty())
        assertTrue(h.recoveries.isEmpty())
        assertEquals(1, h.cancels)
    }

    @Test fun timeoutCancellationDiscardsTranscript() {
        val h = Harness(RecordingLimit.FIVE)
        h.session.begin()
        h.timer.fireLatest()
        h.session.onResult("Do not insert")
        h.session.close()
        h.session.finish()
        assertTrue(h.deliveries.isEmpty())
    }

    @Test fun timeoutAndFinishRaceOnlyTriggersStopOnce() {
        val h = Harness(RecordingLimit.FIVE)
        h.session.begin()
        h.timer.fireLatest()
        h.session.finish()
        assertEquals(1, h.stopCalls)
        assertEquals(1, h.processingCalls)
        h.session.onResult("Saved text")
        assertTrue(h.deliveries.isEmpty())
        assertEquals(1, h.recoveries.size)
    }

    @Test fun overloadPreservesPartialRecoveryAndCancelsTimer() {
        val h = Harness(RecordingLimit.FIVE)
        h.session.begin()
        h.session.onOverload()
        assertTrue(h.timer.entries.single().cancelled)
        h.timer.fireRaw(0)
        h.session.onResult("Partial words")
        assertEquals(listOf("Keep partial text?" to "Use partial transcript"), h.recoveries)
        assertTrue(h.deliveries.isEmpty())
        h.session.finish()
        assertEquals(listOf("Partial words"), h.deliveries)
    }
}
