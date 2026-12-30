// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import org.junit.Assert.assertEquals
import org.junit.Test

class BanglishTest {
    @Test fun colloquialPhrasesTransliterateNaturally() {
        assertEquals("Tumi kheyecho?", Banglish.transliterate("তুমি খেয়েছো?"))
        assertEquals("Tumi ajke kheyecho?", Banglish.transliterate("তুমি আজকে খেয়েছো?"))
        assertEquals("Ami bhalo achi.", Banglish.transliterate("আমি ভালো আছি।"))
        assertEquals("Tumi kemon acho?", Banglish.transliterate("তুমি কেমন আছো?"))
        assertEquals("Ami kalke office e jabo.", Banglish.transliterate("আমি কালকে অফিসে যাবো।"))
        assertEquals("Phone koro ekhon.", Banglish.transliterate("ফোন করো এখন।"))
    }

    @Test fun preservesMixedEnglishPunctuationDigitsAndParagraphs() {
        assertEquals(
            "Ami kal meeting e jabo.\n\nOk, 10:30 te call korbo!",
            Banglish.transliterate("আমি কাল meeting এ যাবো।\n\nওকে, ১০:৩০ তে কল করবো!")
        )
    }

    @Test fun handlesConjunctsAndPholas() {
        assertEquals("Prothom din shotti bhalo chilo.", Banglish.transliterate("প্রথম দিন সত্যি ভালো ছিল।"))
        assertEquals("Dhonnobad, kono shomossha nei.", Banglish.transliterate("ধন্যবাদ, কোনো সমস্যা নেই।"))
        assertEquals("Koshto kore korte hobe.", Banglish.transliterate("কষ্ট করে করতে হবে।"))
    }

    @Test fun handlesDecomposedUnicodeCharacters() {
        // NFD form of য় (য + nukta) and split ো (ে + া)
        val decomposed = "খেয\u09BCেছ\u09C7\u09BE?"
        assertEquals("Kheyecho?", Banglish.transliterate(decomposed))
    }

    @Test fun languagePostProcessAppliesOnlyToBanglish() {
        assertEquals("তুমি খেয়েছো?", Language.BN.postProcess("তুমি খেয়েছো?"))
        assertEquals("Tumi kheyecho?", Language.BN_LATN.postProcess("তুমি খেয়েছো?"))
    }
}
