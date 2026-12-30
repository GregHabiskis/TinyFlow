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

    @Test fun handlesMixedEnglishPhrasesAndConversationalSpeech() {
        assertEquals(
            "Hey, by the way, tui ajke kheyechish ki?",
            Banglish.transliterate("হে, বাই দ্য ওয়ে, তুই আজকে খেয়েছিস কি?")
        )
        assertEquals(
            "Hey, by the way, tui ajke kheyechish ki?",
            Banglish.transliterate("হেই, বাই দা ওয়ে, তুই আজকে খেয়েছিস কি?")
        )
        assertEquals(
            "Sorry, ami meeting e busy chilam, eventually tomake call back korbo.",
            Banglish.transliterate("সরি, আমি মিটিংয়ে বিজি ছিলাম, ইভেনচুয়ালি তোমাকে কল ব্যাক করবো।")
        )
    }

    @Test fun recoversArbitraryEnglishWordsAndStripsBengaliSuffixes() {
        assertEquals(
            "Actually, ami download kore configuration ta check korchi.",
            Banglish.transliterate("একচুয়ালি, আমি ডাউনলোড করে কনফিগারেশনটা চেক করছি।")
        )
        assertEquals(
            "Branch ta push kore amake notification dis.",
            Banglish.transliterate("ব্রাঞ্চটা পুশ করে আমাকে নোটিফিকেশন দিস।")
        )
        assertEquals(
            "Definitely, performance ta onek better hoyeche ekhon.",
            Banglish.transliterate("ডেফিনিটলি, পারফরম্যান্সটা অনেক বেটার হয়েছে এখন।")
        )
        assertEquals(
            "Tumi ki documentation ta update kore repository te commit korecho?",
            Banglish.transliterate("তুমি কি ডকুমেন্টেশনটা আপডেট করে রিপোজিটরিতে কমিট করেছো?")
        )
        assertEquals(
            "Laptop gulo available ache, implementation ta simple.",
            Banglish.transliterate("ল্যাপটপগুলো অ্যাভেইলেবল আছে, ইমপ্লিমেন্টেশনটা সিম্পল।")
        )
    }

    @Test fun neverCorruptsCommonNativeBengaliWordsIntoEnglish() {
        assertEquals(
            "Taka, boro, choto, bari, gari, kotha, shomoy, manush, bhat, mach.",
            Banglish.transliterate("টাকা, বড়, ছোট, বাড়ি, গাড়ি, কথা, সময়, মানুষ, ভাত, মাছ।")
        )
        assertEquals(
            "Amar dorkar, opekha, porikha, dhonnobad, bangladesh, kolkata, dhaka.",
            Banglish.transliterate("আমার দরকার, অপেখা, পরিখা, ধন্যবাদ, বাংলাদেশ, কলকাতা, ঢাকা।")
        )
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
