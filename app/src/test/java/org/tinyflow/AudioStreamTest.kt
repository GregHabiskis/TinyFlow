// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.junit.Assert.*
import org.junit.Test
import org.tinyflow.Language.EN

class AudioStreamTest {
    @Test fun oneHourStreamKeepsDecoderWindowsShortAtNaturalPauses() {
        // Reuse the same two input blocks so the test itself never buffers an hour of audio.
        val speech = AudioFrame(EN, ShortArray(800) { 1800 })
        val quiet = AudioFrame(EN, ShortArray(800))
        val end = AudioFrame(EN, null)
        for (minutes in listOf(15, 30, 60)) {
            val count = minutes * 60 * 20
            var supplied = 0
            var decoded = 0
            val result = transcribeSegments({
                if (supplied == count) end
                else if (supplied++ % 200 < 180) speech else quiet
            }, { false }) { _, next ->
                val window = generateSequence(next).count()
                assertTrue(window in 1..(71 * 20))
                decoded += window
                "part"
            }
            assertEquals(count, decoded)
            assertTrue(result.split(' ').size > minutes / 2)
        }
    }

    @Test fun moreThanFiveMinutesRotateAtQuietPausesWithoutLosingFrames() {
        val frameSize = 800
        // 355 seconds. Give every frame its own identity to detect drops, duplicates and reordering.
        val frames = List(5 * 71 * 20) { index ->
            val voiced = index % (71 * 20) < 70 * 20
            AudioFrame(EN, ShortArray(frameSize) { if (voiced) 1800 else 0 })
        }
        val input = (frames + AudioFrame(EN, null)).iterator()
        var consumed = 0
        val segmentEnds = mutableListOf<Int>()
        val text = transcribeSegments(input::next, { false }) { _, next ->
            var voiced = false
            while (true) {
                val pcm = next() ?: break
                assertSame(frames[consumed++].pcm, pcm)
                voiced = voiced || pcm[0] != 0.toShort()
            }
            segmentEnds.add(consumed)
            if (voiced) "part${segmentEnds.size}" else ""
        }
        assertEquals(frames.size, consumed)
        assertFalse(input.hasNext())
        assertEquals(List(5) { (it + 1) * (71 * 20) - 2 } + frames.size, segmentEnds)
        assertEquals("part1 part2 part3 part4 part5", text)
    }

    @Test fun briefOrInterruptedQuietDoesNotSplitSpeechPastTheSoftBudget() {
        val speech = AudioFrame(EN, ShortArray(800) { 2000 })
        val pause = AudioFrame(EN, ShortArray(800))
        val frames = List(65 * 20) { speech } +
            List(17) { pause } + speech + List(17) { pause } + speech
        val input = (frames + AudioFrame(EN, null)).iterator()
        var sessions = 0
        val text = transcribeSegments(input::next, { false }) { _, next ->
            sessions++
            generateSequence(next).count().toString()
        }
        assertEquals(1, sessions)
        assertEquals(frames.size.toString(), text)
    }

    @Test fun saturationStopsCaptureAndDecodesEveryQueuedFrameIncludingTheLast() {
        val gate = DictationGate()
        val stream = Capture(EN, gate, frameCapacity = 3)
        assertTrue(stream.reserve())
        assertTrue(stream.add(AudioFrame(EN, shortArrayOf(1))))
        assertTrue(stream.add(AudioFrame(EN, shortArrayOf(2))))
        assertFalse(stream.add(AudioFrame(EN, shortArrayOf(3))))
        assertTrue(stream.stopRequested)
        assertTrue(stream.overloaded)
        assertFalse(stream.cancelled)
        assertTrue(gate.isHeld)
        stream.recorderReleased()
        assertFalse(gate.isHeld)

        val text = transcribeSegments(stream::take, { stream.cancelled }) { _, next ->
            assertTrue(stream.overloaded)
            generateSequence(next).joinToString("") { it.single().toString() }
        }
        assertEquals("123", text)
    }

    @Test fun cancellationAndStopKeepTheGateUntilRecorderCleanup() {
        val gate = DictationGate()
        val prime = Capture(EN, gate)
        val next = Capture(EN, gate)
        assertTrue(prime.reserve())
        assertFalse(next.reserve())
        prime.cancel()
        assertTrue(prime.cancelled)
        assertTrue(prime.stopRequested)
        assertFalse(next.reserve())
        prime.recorderReleased()
        assertNull(prime.take().pcm)
        assertTrue(next.reserve())
        gate.release(prime) // Stale cleanup cannot unlock the new owner.
        assertTrue(gate.isHeld)
        next.stop()
        assertFalse(next.cancelled)
        assertTrue(gate.isHeld)
        next.recorderReleased()
        assertFalse(gate.isHeld)
    }

    @Test fun cancelledStreamDoesNotWaitForAnotherFrame() {
        var cancelled = false
        var reads = 0
        val text = transcribeSegments({
            assertEquals(0, reads++)
            AudioFrame(EN, shortArrayOf(1))
        }, { cancelled }) { _, next ->
            assertArrayEquals(shortArrayOf(1), next())
            cancelled = true
            assertNull(next())
            "discard"
        }
        assertEquals("", text)
    }
}
