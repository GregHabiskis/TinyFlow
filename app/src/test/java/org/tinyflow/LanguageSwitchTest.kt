// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.junit.Assert.*
import org.junit.Test
import org.tinyflow.Language.*

class LanguageSwitchTest {
    @Test fun codesAreCompactAndVariantsDoNotDuplicateButtons() {
        assertTrue(Language.entries.all { it.shortCode.matches(Regex("[A-Z]{2}")) })
        assertEquals("EN", EN.shortCode)
        assertEquals("BN", BN.shortCode)
        assertEquals("ZH", ZH_HANT.shortCode)
        assertNull(nextLanguage(ZH_HANT, emptyList(), listOf(ZH_HANT, ZH_HANS)))
    }

    @Test fun cyclesChosenLanguagesAndSkipsMissingModels() {
        val ready = listOf(BN, EN, RU, UK)
        val selected = listOf(EN, ES, BN)
        assertEquals(BN, nextLanguage(EN, selected, ready))
        assertEquals(EN, nextLanguage(BN, selected, ready))
        assertNull(nextLanguage(BN, selected, listOf(BN)))
        assertNull(nextLanguage(EN, emptyList(), listOf(EN, RU)))
        assertNull(nextLanguage(EN, listOf(EN), listOf(EN, RU)))
    }

    @Test fun preservesExplicitVariantsAndMigratesLegacyOnce() {
        assertNull(nextLanguage(ZH_HANT, listOf(ZH_HANT, ZH_HANS), listOf(ZH_HANT, ZH_HANS)))
        val migrated = legacyChoices(ZH_HANT, listOf(ZH_HANS, ZH_HANT, EN, RU, BN))
        assertEquals(listOf(ZH_HANT, EN, BN), migrated)
        assertEquals(EN, nextLanguage(ZH_HANT, migrated, migrated))
    }

    @Test fun eachFrameIsDecodedOnceAcrossLanguageChanges() {
        val frames = listOf(AudioFrame(EN, shortArrayOf(1)), AudioFrame(EN, shortArrayOf(2)),
            AudioFrame(BN, shortArrayOf(3)), AudioFrame(EN, shortArrayOf(4)), AudioFrame(EN, null)).iterator()
        val text = transcribeSegments(frames::next, { false }) { language, next ->
            language.shortCode + generateSequence(next).joinToString("") { it.single().toString() }
        }
        assertEquals("EN12 BN3 EN4", text)
    }

    @Test fun cancelDiscardsEvenCompletedSegments() {
        var cancelled = false
        val frames = listOf(AudioFrame(EN, shortArrayOf(1)), AudioFrame(BN, shortArrayOf(2))).iterator()
        val text = transcribeSegments(frames::next, { cancelled }) { _, next ->
            next()
            cancelled = true
            "discard"
        }
        assertEquals("", text)
    }
}
