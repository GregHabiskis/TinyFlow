// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import kotlin.math.abs
import kotlin.math.min

/**
 * Offline phonetic matcher that recovers arbitrary English words transcribed into Bengali script
 * by TinyASR's `bn` model (e.g. ডেফিনিটলি -> definitely, কনফিগারেশন -> configuration),
 * with strict guards so native Bengali words are never misclassified as English.
 */
internal object EnglishPhoneticLookup {
    private const val HASANTA = '\u09CD'

    private val protectedBengaliWords = setOf(
        "আমি", "তুমি", "তুই", "আপনি", "আমরা", "তোমরা", "তোরা", "আপনারা", "তারা", "ওরা", "সে", "তিনি",
        "আমার", "তোমার", "তোর", "আপনার", "আমাদের", "তোমাদের", "তাদের", "ওদের", "তার", "ওর",
        "আমাকে", "তোমাকে", "তোকে", "আপনাকে", "আমাদেরকে", "তাকে", "ওকে",
        "আজ", "আজকে", "কাল", "কালকে", "পরশু", "এখন", "তখন", "কখন", "কখনো", "এখনো", "তখনো",
        "সকাল", "দুপুর", "বিকেল", "সন্ধ্যা", "রাত", "দিন", "মাস", "বছর", "সপ্তাহ", "সময়",
        "ভালো", "ভাল", "খারাপ", "সুন্দর", "অনেক", "একটু", "একদম", "সবাই", "সব", "কিছু", "কেউ",
        "কেন", "কোথায়", "কিভাবে", "কেমন", "কত", "কিন্তু", "তাহলে", "কারণ", "যদি", "তবে", "তবুও",
        "এবং", "অথবা", "কিংবা", "নাকি", "মনে", "কথা", "কাজ", "মানুষ", "বাড়ি", "ঘর", "দেশ", "শহর",
        "রাস্তা", "টাকা", "পয়সা", "খাবার", "পানি", "জল", "ভাত", "মাছ", "মাংস", "ডাল", "রুটি", "দুধ",
        "ছোট", "বড়", "নতুন", "পুরনো", "বেশি", "কম", "আগে", "পরে", "এখানে", "ওখানে", "সেখানে",
        "কাছে", "দূরে", "ভেতরে", "বাইরে", "উপরে", "নিচে", "সামনে", "পিছনে", "সাথে", "দিয়ে", "নিয়ে",
        "থেকে", "পর্যন্ত", "জন্য", "মতো", "ছাড়া", "ধরে", "ঠিক", "ঠিকভাবে", "ভুল", "সঠিক",
        "হয়ে", "করে", "বলে", "গিয়ে", "এসে", "দেখে", "শুনে", "জেনে", "বুঝে", "পেয়ে", "বসে", "দাঁড়িয়ে",
        "চল", "চলো", "আসো", "যাও", "করো", "বলো", "দেখো", "শোনো", "খাও", "দাও", "নাও", "থাকো", "রাখো",
        "পারি", "পারো", "পারে", "পারবো", "পারবে", "লাগে", "লাগবে", "চাই", "চাও", "চায়",
        "জানি", "জানো", "জানে", "বুঝি", "বুঝো", "বুঝে", "ভালোবাসি", "ধন্যবাদ", "সমস্যা", "দরকার",
        "অপেক্ষা", "চেষ্টা", "সিদ্ধান্ত", "পরীক্ষা", "অভিজ্ঞতা", "বাংলা", "বাংলাদেশ", "কলকাতা", "ঢাকা", "ভারত",
        "আচ্ছা", "আসলে", "অবশ্যই", "সত্যি", "নিশ্চয়ই", "যাইহোক", "হঠাৎ", "খুব", "একটা", "দুটো", "তিনটে",
        "মাঠ", "হাট", "কাঠ", "ডাক", "পড়া", "ব্যাটা", "বেটা", "ব্যাপার", "ব্যস্ত", "প্রথম", "দ্বিতীয়", "তৃতীয়",
        "কষ্ট", "নষ্ট", "মিষ্টি", "বৃষ্টি", "স্পষ্ট", "দৃষ্টি", "যথেষ্ট"
    )

    // Unmistakably native Bengali verb/inflection endings that should never be overridden as English.
    private val bengaliVerbEndings = listOf(
        "ছিলাম", "ছিলে", "ছিল", "ছিলা", "ছিস", "ছো", "ছি", "ছে", "ছেন",
        "তাছি", "তেছি", "তেছে", "তেছো", "তেছিস",
        "লাম", "লেন", "তাম", "তেন", "বেন", "বো", "বে",
        "ইনি", "ওনি", "য়নি"
    )

    // Bengali script clusters/letters strongly indicative of spoken English words.
    private val strongEnglishClusters = listOf(
        "অ্যা", "স্ট", "স্ক", "স্প", "স্ট্র", "স্ক্র", "স্প্র",
        "ট্র", "ড্র", "ফ্র", "ব্র", "ক্র", "গ্র", "প্র",
        "প্ল", "ব্ল", "ক্ল", "গ্ল", "ফ্ল", "স্ল",
        "ন্ট", "ন্ড", "ম্প", "ক্ট", "প্ট", "ফ্ট", "ক্স", "ঞ্জ",
        "র্ট", "র্ড", "র্ক", "র্স", "র্ম", "ল্ট", "ল্ড", "ন্স",
        "শন", "িং", "মেন্ট", "এবল", "ওয়"
    )

    private data class Entry(val word: String, val rough: String)

    private val index: Map<String, List<Entry>> by lazy { buildIndex() }

    private fun buildIndex(): Map<String, List<Entry>> {
        val stream = EnglishPhoneticLookup::class.java.getResourceAsStream("/english_lexicon.txt")
            ?: return emptyMap()
        val map = HashMap<String, MutableList<Entry>>(8192)
        stream.bufferedReader().useLines { lines ->
            for (raw in lines) {
                val word = raw.trim().lowercase()
                if (word.length < 4 || word.startsWith('#')) continue
                val rough = roughPronunciation(word)
                val entry = Entry(word, rough)
                for (key in englishSoundKeys(word)) {
                    if (key.length >= 3) {
                        map.getOrPut(key) { ArrayList(2) }.add(entry)
                    }
                }
            }
        }
        return map
    }

    /**
     * Attempts to resolve a normalized Bengali-script word (and its phonetic Banglish rendering)
     * to a matching English word. Returns null if the word looks native Bengali or has no strong match.
     */
    fun resolve(bengaliWord: String, romanized: String): String? {
        if (bengaliWord.length < 3 || romanized.length < 4) return null
        if (bengaliWord in protectedBengaliWords) return null
        if (bengaliVerbEndings.any { bengaliWord.endsWith(it) && bengaliWord.length > it.length + 1 }) return null

        val hasCue = hasEnglishScriptCue(bengaliWord)
        val keys = bengaliSoundKeys(romanized)
        if (keys.isEmpty()) return null

        var bestWord: String? = null
        var bestScore = Int.MAX_VALUE

        for (key in keys) {
            // Without an explicit Bengali-script English cue, require a longer consonant skeleton (>= 5)
            // so everyday native Bengali words cannot collide accidentally.
            val minKeyLen = if (hasCue) 3 else 5
            if (key.length < minKeyLen) continue

            val candidates = index[key] ?: continue
            for (entry in candidates) {
                // Length sanity check: prevent wildly mismatched word lengths.
                val lenDiff = abs(entry.rough.length - romanized.length)
                if (lenDiff > maxOf(3, romanized.length / 2)) continue

                // Native Bengali words ending in -o/-a rarely match short English words ending in a hard stop.
                if (entry.word.length <= 5 && romanized.last() in "oa" && entry.rough.last() !in "aeiouy") {
                    continue
                }

                val dist = editDistance(romanized, entry.rough)
                val maxAllowed = when {
                    romanized.length <= 5 -> 6
                    romanized.length <= 8 -> 9
                    else -> 12
                }
                if (dist <= maxAllowed && dist < bestScore) {
                    bestScore = dist
                    bestWord = entry.word
                }
            }
        }
        return bestWord
    }

    fun hasEnglishScriptCue(bengaliWord: String): Boolean {
        if (bengaliWord.any { it == 'ট' || it == 'ড' || it == 'ফ' }) return true
        if (bengaliWord.contains("${HASANTA}য\u09BE")) return true // ্যা (English /æ/)
        return strongEnglishClusters.any { bengaliWord.contains(it) }
    }

    /** Generates one or more phonetic consonant-skeleton keys for an English dictionary word. */
    internal fun englishSoundKeys(word: String): Set<String> {
        val primary = soundKeyFromRough(roughPronunciation(word))
        val result = LinkedHashSet<String>(4)
        if (primary.isNotEmpty()) result.add(primary)

        // Intervocalic 's' in English is often pronounced /z/ -> Bengali জ ('j'), e.g. repository, busy, music, design.
        if (word.contains('s') || word.contains('z')) {
            val alt = roughPronunciation(word).replace('s', 'j')
            val k = soundKeyFromRough(alt)
            if (k.isNotEmpty()) result.add(k)
        }
        // English 'th' is sometimes transcribed with ত/ট ('t') or দ/ড ('d') instead of থ ('th').
        if (word.contains("th")) {
            val rough = roughPronunciation(word)
            result.add(soundKeyFromRough(rough.replace("th", "t")))
            result.add(soundKeyFromRough(rough.replace("th", "d")))
        }
        // English 'ch' / 'tu' / 'ti' variations (actually -> akchuyali, feature -> fichar)
        if (word.contains("tu")) {
            val rough = roughPronunciation(word).replace("tu", "chu")
            result.add(soundKeyFromRough(rough))
        }
        // English 'g' before e/i/y can be hard 'g' (get, give, target) or soft 'j' (page, manage, logic)
        if (word.contains('g')) {
            val hard = roughPronunciation(word, softG = false)
            result.add(soundKeyFromRough(hard))
        }
        return result
    }

    /** Generates phonetic keys for a Banglish-romanized Bengali word. */
    private fun bengaliSoundKeys(romanized: String): Set<String> {
        val base = romanized.lowercase()
            .replace("bh", "v")
            .replace("ph", "f")
            .replace("sh", "S")
            .replace("ch", "C")
            .replace("th", "T")
            .replace("dh", "d")
            .replace("kh", "k")
            .replace("gh", "g")
            .replace("jh", "j")
            .replace("rh", "r")
            .replace("ng", "N")
            .replace("oy", "w")

        val keys = LinkedHashSet<String>(4)
        keys.add(skeletonize(base))
        // Bengali often maps English /s/ or /sh/ either way (স vs শ)
        if (base.contains('S')) keys.add(skeletonize(base.replace('S', 's')))
        // Bengali often writes English /z/ as জ ('j') while roughPronunciation keeps 's' or 'j'
        if (base.contains('j')) keys.add(skeletonize(base.replace('j', 's')))
        // Bengali sometimes omits 'h' or writes 'w' as 'o'/'u'
        if (base.contains('T')) {
            keys.add(skeletonize(base.replace('T', 't')))
            keys.add(skeletonize(base.replace('T', 'd')))
        }
        return keys
    }

    /** Converts English orthography into an approximate phonetic spelling comparable to Banglish. */
    private fun roughPronunciation(word: String, softG: Boolean = true): String {
        var s = word.lowercase()
        if (s.startsWith("kn")) s = "n" + s.substring(2)
        if (s.startsWith("wr")) s = "r" + s.substring(2)
        if (s.startsWith("wh")) s = "w" + s.substring(2)
        if (s.startsWith("ps")) s = "s" + s.substring(2)

        s = s
            .replace("tion", "shon")
            .replace("sion", "shon")
            .replace("cian", "shan")
            .replace("tious", "shas")
            .replace("cious", "shas")
            .replace("cial", "shal")
            .replace("tial", "shal")
            .replace("ture", "char")
            .replace("tual", "chual")
            .replace("ight", "ait")
            .replace("ought", "ot")
            .replace("aught", "ot")
            .replace("ough", "o")
            .replace("ght", "t")
            .replace("dge", "j")
            .replace("tch", "ch")
            .replace("ph", "f")
            .replace("ck", "k")
            .replace("qu", "kw")
            .replace("x", "ks")
            .replace("z", "j")

        // Resolve soft c/g BEFORE stripping silent trailing 'e' so -ce/-ge (performance, package, language) stay s/j.
        val sb = StringBuilder(s.length)
        for (i in s.indices) {
            val c = s[i]
            val next = s.getOrNull(i + 1)
            when {
                c == 'c' && next in listOf('e', 'i', 'y') -> sb.append('s')
                c == 'c' && next == 'h' -> sb.append('c')
                c == 'c' -> sb.append('k')
                softG && c == 'g' && next in listOf('e', 'i', 'y') -> sb.append('j')
                c == 'q' -> sb.append('k')
                else -> sb.append(c)
            }
        }
        var out = sb.toString()
        if (out.endsWith("mb") && out.length > 3) out = out.dropLast(1)
        if (out.endsWith("le") && out.length > 3 && out[out.length - 3] !in "aeiou") {
            out = out.dropLast(2) + "ol"
        } else if (out.endsWith("e") && out.length > 3 && !out.endsWith("ee") && !out.endsWith("ie")) {
            out = out.dropLast(1)
        }
        return out
    }

    private fun soundKeyFromRough(rough: String): String {
        val norm = rough
            .replace("sh", "S")
            .replace("ch", "C")
            .replace("th", "T")
            .replace("ng", "N")
        return skeletonize(norm)
    }

    private fun skeletonize(norm: String): String {
        if (norm.isEmpty()) return ""
        val sb = StringBuilder(norm.length)
        if (norm.first() in "aeiouy") sb.append('A')
        var prev = '\u0000'
        for (c in norm) {
            if (c in "aeiouyh") continue
            // Treat w and v softly distinct; keep core consonants
            if (c != prev) {
                sb.append(c)
                prev = c
            }
        }
        if (norm.endsWith('i') || norm.endsWith('y')) sb.append('I')
        return sb.toString()
    }

    /** Weighted edit distance: exact match = 0, vowel swap = 1, consonant/insert/delete = 3. */
    private fun editDistance(a: String, b: String): Int {
        val m = a.length
        val n = b.length
        var prev = IntArray(n + 1) { it * 3 }
        var curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i * 3
            val ca = a[i - 1]
            for (j in 1..n) {
                val cb = b[j - 1]
                val cost = when {
                    ca == cb -> 0
                    ca in "aeiouy" && cb in "aeiouy" -> 1
                    else -> 3
                }
                curr[j] = min(min(prev[j] + 3, curr[j - 1] + 3), prev[j - 1] + cost)
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[n]
    }
}
