// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.junit.Assert.*
import org.junit.Test

class LanguageTest {
    @Test fun catalogHasDistinctCodesAndPinnedPacks() {
        assertEquals(95, Language.entries.size)
        assertEquals(95, Language.entries.map { it.code }.distinct().size)
        assertEquals(37, Language.entries.map { it.model }.distinct().size)
        Language.entries.forEach {
            assertTrue(it.model.sha256.matches(Regex("[a-f0-9]{64}")))
            assertTrue(it.model.bytes > 0)
            assertTrue(it.matches(it.code))
        }
        assertEquals(Language.EN.model, Language.RU.model)
        assertEquals(Language.HI.model, Language.MR.model)
        assertEquals(Language.BN.model, Language.BN_LATN.model)
        assertEquals("bn", Language.BN_LATN.asrCode)
    }

    @Test fun searchIncludesNativeNamesAndVariants() {
        assertTrue(Language.HI.matches("हिन्दी"))
        assertTrue(Language.BN.matches("বাংলা"))
        assertTrue(Language.BN_LATN.matches("Banglish"))
        assertTrue(Language.BN_LATN.matches("benglish"))
        assertTrue(Language.BN_LATN.matches("বাংলা"))
        assertTrue(Language.EN.matches("  ENgl  "))
        assertEquals(12, Language.entries.count { it.matches("Arabic") })
        assertFalse(Language.EN.matches("Hindi"))
    }
}
