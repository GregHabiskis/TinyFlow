// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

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

    @Test fun spacedAddsNothingAtLineEdges() {
        assertEquals("hello", spaced("hello", null, null))
        assertEquals("hello", spaced("hello", ' ', ' '))
        assertEquals("hello", spaced("hello", '\n', '.'))
    }

    @Test fun spacedJoinsSurroundingWordCharacters() {
        assertEquals("say hello again", spaced("hello", 'y', 'a'))
        assertEquals(" hello", spaced("hello", 'y', null))
        assertEquals("hello ", spaced("hello", null, 'a'))
        assertEquals("hello.", spaced("hello", '.', null))
    }
}
