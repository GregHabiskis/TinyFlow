// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.junit.Assert.*
import org.junit.Test
import org.tinyflow.Language.AR_EG
import org.tinyflow.Language.EN
import org.tinyflow.Language.FR

class AutoDetectTest {
    @Test fun appendingLiveAudioWhileDrainingReplayDoesNotThrowOrDuplicateFrames() {
        val live = listOf(
            AudioFrame(EN, shortArrayOf(3, 4)),
            AudioFrame(EN, shortArrayOf(5, 6)),
            AudioFrame(EN, null)
        ).iterator()
        val replay = ReplayBuffer(live::next, maxReplaySamples = 100)
        replay.seed(listOf(shortArrayOf(1), shortArrayOf(2)))

        // Drain seeded chunks and continue seamlessly into live chunks (which append to replay).
        val firstPass = generateSequence(replay::next).flatMap { it.asSequence() }.toList()
        assertEquals(listOf<Short>(1, 2, 3, 4, 5, 6), firstPass)
        assertTrue(replay.canRewind)
        assertTrue(replay.isExhausted)

        // Rewinding replays the entire buffered + appended history in order.
        assertTrue(replay.rewind())
        val secondPass = generateSequence(replay::next).flatMap { it.asSequence() }.toList()
        assertEquals(listOf<Short>(1, 2, 3, 4, 5, 6), secondPass)
    }

    @Test fun switchingLanguagesWithinReplayWindowRewindsAndRedecodesFullUtterance() {
        val live = listOf(
            AudioFrame(EN, shortArrayOf(3)),
            AudioFrame(EN, shortArrayOf(4)),
            AudioFrame(EN, null)
        ).iterator()
        var seq = 0L
        var pass = 0
        val seenLanguages = ArrayList<Language>()

        val result = transcribeAutoSegments(
            initialLanguage = EN,
            candidates = listOf(EN, AR_EG),
            initialBuffered = listOf(shortArrayOf(1), shortArrayOf(2)),
            initialEof = false,
            take = live::next,
            cancelled = { false },
            switchSeq = { seq },
            maxReplaySamples = 100,
            onLanguage = { seenLanguages.add(it) }
        ) { language, next, isCancelled ->
            pass++
            val decoded = StringBuilder()
            while (!isCancelled()) {
                val chunk = next() ?: break
                decoded.append(chunk.single())
                if (pass == 1 && chunk.single() == 3.toShort()) {
                    // User taps switch after live frame 3 (still within replay cap).
                    seq = 1L
                }
            }
            if (isCancelled()) "" else "${language.shortCode}:$decoded"
        }

        assertEquals(listOf(EN, AR_EG), seenLanguages)
        assertEquals("AR:1234", result)
    }

    @Test fun switchingLanguagesAfterOneMinutePreservesEarlierDictationWithoutDroppingAudio() {
        // Simulate 70 seconds of 40 ms chunks (640 samples each = 1750 chunks) with a 60 s replay cap.
        val chunkSamples = 640
        val oneMinuteChunks = (60 * 16_000) / chunkSamples // 1500 chunks = 60 s
        val switchAtChunk = oneMinuteChunks + 125 // 65 s into dictation
        val totalChunks = oneMinuteChunks + 250   // 70 s total
        var supplied = 0
        var seq = 0L
        val seenLanguages = ArrayList<Language>()
        val decodedByLanguage = ArrayList<Pair<Language, Int>>()

        val result = transcribeAutoSegments(
            initialLanguage = EN,
            candidates = listOf(EN, AR_EG),
            initialBuffered = listOf(ShortArray(chunkSamples) { 1000 }), // chunk 0
            initialEof = false,
            take = {
                supplied++
                if (supplied >= totalChunks) AudioFrame(EN, null)
                else AudioFrame(EN, ShortArray(chunkSamples) { 1000 })
            },
            cancelled = { false },
            switchSeq = { seq },
            maxReplaySamples = 60L * 16_000L,
            onLanguage = { seenLanguages.add(it) }
        ) { language, next, isCancelled ->
            var count = 0
            while (!isCancelled()) {
                next() ?: break
                count++
                if (language == EN && supplied == switchAtChunk) {
                    seq = 1L
                }
            }
            decodedByLanguage.add(language to count)
            "${language.shortCode}($count)"
        }

        // Switching after 60 s must NOT discard the first 65 s or drop any frames.
        assertEquals(listOf(EN, AR_EG), seenLanguages)
        assertEquals(totalChunks, decodedByLanguage.sumOf { it.second })
        assertTrue(result.startsWith("EN("))
        assertTrue(result.contains(" AR("))
    }

    @Test fun cancellingAutoDetectDiscardsCompletedAndActiveSegments() {
        var supplied = 0
        var cancelled = false
        val result = transcribeAutoSegments(
            initialLanguage = EN,
            candidates = listOf(EN, AR_EG),
            initialBuffered = listOf(ShortArray(640) { 1000 }),
            initialEof = false,
            take = {
                supplied++
                if (supplied > 5) AudioFrame(EN, null) else AudioFrame(EN, ShortArray(640) { 1000 })
            },
            cancelled = { cancelled },
            switchSeq = { 0L },
            maxReplaySamples = 640L
        ) { _, next, isCancelled ->
            next()
            cancelled = true
            assertTrue(isCancelled())
            "should-be-discarded"
        }
        assertEquals("", result)
    }

    @Test fun manualSwitchBeforeFirstDecodeKeepsAllBufferedSpeech() {
        val heard = mutableListOf<Language>()
        val result = transcribeAutoSegments(
            initialLanguage = EN,
            candidates = listOf(EN, AR_EG, FR),
            initialBuffered = listOf(shortArrayOf(1), shortArrayOf(2)),
            initialEof = true,
            take = { error("Already at EOF") },
            cancelled = { false },
            switchSeq = { 2L },
            switchTarget = { FR }
        ) { language, next, isCancelled ->
            if (isCancelled()) "" else {
                heard.add(language)
                generateSequence(next).joinToString("") { it.single().toString() }
            }
        }
        assertEquals(listOf(FR), heard)
        assertEquals("12", result)
    }

    @Test fun rapidMultiSwitchHonorsRequestedTargetLanguage() {
        val live = listOf(AudioFrame(EN, shortArrayOf(3)), AudioFrame(EN, null)).iterator()
        var seq = 0L
        var target: Language? = null
        val seenLanguages = ArrayList<Language>()

        val result = transcribeAutoSegments(
            initialLanguage = EN,
            candidates = listOf(EN, AR_EG, FR),
            initialBuffered = listOf(shortArrayOf(1), shortArrayOf(2)),
            initialEof = false,
            take = live::next,
            cancelled = { false },
            switchSeq = { seq },
            switchTarget = { target },
            maxReplaySamples = 100,
            onLanguage = { seenLanguages.add(it) }
        ) { language, next, isCancelled ->
            val decoded = StringBuilder()
            while (!isCancelled()) {
                val chunk = next() ?: break
                decoded.append(chunk.single())
                if (language == EN && chunk.single() == 2.toShort()) {
                    // Two rapid taps: EN -> AR_EG -> FR before inference finishes rewinding.
                    target = FR
                    seq = 2L
                }
            }
            if (isCancelled()) "" else "${language.shortCode}:$decoded"
        }

        assertEquals(listOf(EN, FR), seenLanguages)
        assertEquals("FR:123", result)
    }
}
