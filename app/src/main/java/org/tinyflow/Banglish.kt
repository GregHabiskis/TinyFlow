// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

/**
 * Zero-dependency, offline Bengali-script to colloquial Banglish (Romanized Bengali) transliterator.
 * Preserves non-Bengali text, punctuation, whitespace, and paragraph breaks from TinyPar.
 */
internal object Banglish {
    private const val HASANTA = '\u09CD'
    private const val CHANDRABINDU = '\u0981'
    private const val ANUSVARA = '\u0982'
    private const val VISARGA = '\u0983'
    private const val KHANDA_TA = '\u09CE'
    private const val DARI = '\u0964'
    private const val DOUBLE_DARI = '\u0965'

    private val independentVowels = mapOf(
        'অ' to "o", 'আ' to "a", 'ই' to "i", 'ঈ' to "i",
        'উ' to "u", 'ঊ' to "u", 'ঋ' to "ri", 'এ' to "e",
        'ঐ' to "oi", 'ও' to "o", 'ঔ' to "ou"
    )

    private val vowelSigns = mapOf(
        '\u09BE' to "a",   // া
        '\u09BF' to "i",   // ি
        '\u09C0' to "i",   // ী
        '\u09C1' to "u",   // ু
        '\u09C2' to "u",   // ূ
        '\u09C3' to "ri",  // ৃ
        '\u09C7' to "e",   // ে
        '\u09C8' to "oi",  // ৈ
        '\u09CB' to "o",   // ো
        '\u09CC' to "ou"   // ৌ
    )

    private val consonants = mapOf(
        'ক' to "k", 'খ' to "kh", 'গ' to "g", 'ঘ' to "gh", 'ঙ' to "ng",
        'চ' to "ch", 'ছ' to "ch", 'জ' to "j", 'ঝ' to "jh", 'ঞ' to "n",
        'ট' to "t", 'ঠ' to "th", 'ড' to "d", 'ঢ' to "dh", 'ণ' to "n",
        'ত' to "t", 'থ' to "th", 'দ' to "d", 'ধ' to "dh", 'ন' to "n",
        'প' to "p", 'ফ' to "f", 'ব' to "b", 'ভ' to "bh", 'ম' to "m",
        'য' to "j", 'র' to "r", 'ল' to "l",
        'শ' to "sh", 'ষ' to "sh", 'স' to "s", 'হ' to "h",
        '\u09DC' to "r", '\u09DD' to "rh", '\u09DF' to "y"
    )

    // Consonants after which mophola (্ম) is pronounced as 'm' rather than doubling.
    private val pronouncedMopholaBases = setOf('ক', 'গ', 'ঙ', 'ট', 'ণ', 'ন', 'ম', 'ল')

    // Common English loanwords (as transcribed in Bengali script) and irregular Bengali words.
    private val dictionary = mapOf(
        // English loanwords
        "অফিস" to "office", "অফিসে" to "office e", "ফোন" to "phone", "ফোনে" to "phone e",
        "মিটিং" to "meeting", "মিটিংয়ে" to "meeting e", "কল" to "call", "মেসেজ" to "message",
        "ইমেইল" to "email", "ইমেল" to "email", "ল্যাপটপ" to "laptop", "কম্পিউটার" to "computer",
        "মোবাইল" to "mobile", "ইন্টারনেট" to "internet", "অ্যাপ" to "app", "ভিডিও" to "video",
        "অডিও" to "audio", "ফটো" to "photo", "হোয়াটসঅ্যাপ" to "WhatsApp", "ফেসবুক" to "Facebook",
        "ইউটিউব" to "YouTube", "গুগল" to "Google", "ওকে" to "ok", "সরি" to "sorry",
        "থ্যাংকস" to "thanks", "থ্যাঙ্কস" to "thanks", "থ্যাংক" to "thank", "থ্যাঙ্ক" to "thank",
        "ইউ" to "you", "প্লিজ" to "please", "হ্যালো" to "hello", "হাই" to "hi", "বাই" to "bye",
        "গুড" to "good", "মর্নিং" to "morning", "নাইট" to "night", "টাইম" to "time",
        "ট্রেন" to "train", "বাস" to "bus", "রোড" to "road", "স্কুল" to "school",
        "কলেজ" to "college", "ইউনিভার্সিটি" to "university", "হাসপাতাল" to "hospital",
        "ডাক্তার" to "doctor", "মার্কেট" to "market", "ব্যাংক" to "bank", "ব্যাঙ্ক" to "bank",
        "টিকিট" to "ticket", "হোটেল" to "hotel", "রেস্টুরেন্ট" to "restaurant",
        "প্রজেক্ট" to "project", "টিম" to "team", "পাসওয়ার্ড" to "password",
        "চার্জার" to "charger", "ব্যাটারি" to "battery", "ক্যামেরা" to "camera",
        "স্ক্রিন" to "screen", "কিবোর্ড" to "keyboard", "কীবোর্ড" to "keyboard",
        "নাম্বার" to "number", "নম্বর" to "number", "অর্ডার" to "order", "ডেলিভারি" to "delivery",
        "পেমেন্ট" to "payment", "গ্রুপ" to "group", "চ্যাট" to "chat", "লিংক" to "link",
        "লিঙ্ক" to "link", "ফাইল" to "file", "চেক" to "check", "আপডেট" to "update",
        "রেডি" to "ready", "বিজি" to "busy", "ফ্রি" to "free", "প্ল্যান" to "plan",
        "সিস্টেম" to "system", "প্রবলেম" to "problem", "আইডিয়া" to "idea", "অপশন" to "option",
        "সাপোর্ট" to "support", "ক্লাস" to "class", "এক্সাম" to "exam", "টেস্ট" to "test",
        "কফি" to "coffee", "চা" to "cha",
        // High-frequency Bengali words with colloquial spellings / inherent-vowel exceptions
        "হ্যাঁ" to "ha", "না" to "na", "ভালো" to "bhalo", "ভাল" to "bhalo",
        "খেয়েছো" to "kheyecho", "খেয়েছ" to "kheyecho", "খেয়েছি" to "kheyechi",
        "করেছো" to "korecho", "করেছ" to "korecho", "করেছি" to "korechi", "করেছে" to "koreche",
        "হয়েছে" to "hoyeche", "হবে" to "hobe", "কখনো" to "kokhono", "এখনো" to "ekhono",
        "তখনো" to "tokhono", "একদম" to "ekdom", "একটু" to "ektu", "অবশ্যই" to "obosshoi",
        "ধন্যবাদ" to "dhonnobad", "জন্য" to "jonno", "সমস্যা" to "shomossha",
        "ব্যস্ত" to "byasto", "ব্যাপার" to "byapar", "সত্যি" to "shotti", "নিশ্চয়ই" to "nishchoi",
        "আমাদের" to "amader", "তোমাদের" to "tomader", "আপনার" to "apnar",
        "তোমার" to "tomar", "আমার" to "amar", "কেন" to "keno", "যেন" to "jeno",
        "কোনো" to "kono", "কোন" to "kon", "কিছু" to "kichu", "সবাই" to "shobai", "অনেক" to "onek",
        "ছিল" to "chilo", "হল" to "holo", "গেল" to "gelo", "দিল" to "dilo", "নিল" to "nilo",
        "এল" to "elo", "পেল" to "pelo", "করল" to "korlo", "বলল" to "bollo", "খেল" to "khelo"
    ).mapKeys { normalizeDecomposed(it.key) }

    fun transliterate(input: String): String {
        if (input.isEmpty()) return input
        val normalized = normalizeDecomposed(input)
        val out = StringBuilder(normalized.length)
        var i = 0
        while (i < normalized.length) {
            val ch = normalized[i]
            when {
                isBengaliWordChar(ch) -> {
                    val start = i
                    while (i < normalized.length && isBengaliWordChar(normalized[i])) i++
                    out.append(transliterateWord(normalized.substring(start, i)))
                }
                ch in '\u09E6'..'\u09EF' -> {
                    out.append(('0'.code + (ch.code - '\u09E6'.code)).toChar())
                    i++
                }
                ch == DARI || ch == DOUBLE_DARI -> {
                    out.append('.')
                    i++
                }
                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return capitalizeSentences(out.toString())
    }

    /** Fold NFD-decomposed Bengali letters (ড়, ঢ়, য়) and split vowel signs (ো, ৌ) into NFC. */
    private fun normalizeDecomposed(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val next = text.getOrNull(i + 1)
            when {
                c == 'ড' && next == '\u09BC' -> { sb.append('\u09DC'); i += 2 }
                c == 'ঢ' && next == '\u09BC' -> { sb.append('\u09DD'); i += 2 }
                c == 'য' && next == '\u09BC' -> { sb.append('\u09DF'); i += 2 }
                c == '\u09C7' && next == '\u09BE' -> { sb.append('\u09CB'); i += 2 }
                c == '\u09C7' && next == '\u09D7' -> { sb.append('\u09CC'); i += 2 }
                else -> { sb.append(c); i++ }
            }
        }
        return sb.toString()
    }

    private fun isBengaliWordChar(c: Char): Boolean =
        c in independentVowels || c in vowelSigns || c in consonants ||
            c == HASANTA || c == CHANDRABINDU || c == ANUSVARA || c == VISARGA || c == KHANDA_TA

    private fun transliterateWord(word: String): String {
        dictionary[word]?.let { return it }

        val out = StringBuilder(word.length * 2)
        val n = word.length
        var i = 0
        var hadVowel = false
        var afterConjunct = false

        while (i < n) {
            val ch = word[i]
            when {
                ch in independentVowels -> {
                    out.append(independentVowels.getValue(ch))
                    hadVowel = true
                    afterConjunct = false
                    i++
                }
                ch == ANUSVARA -> {
                    out.append("ng")
                    afterConjunct = false
                    i++
                }
                ch == VISARGA -> {
                    if (i < n - 1) out.append('h')
                    afterConjunct = false
                    i++
                }
                ch == KHANDA_TA -> {
                    out.append('t')
                    afterConjunct = false
                    i++
                }
                ch == CHANDRABINDU -> {
                    i++
                }
                ch in vowelSigns -> {
                    out.append(vowelSigns.getValue(ch))
                    hadVowel = true
                    afterConjunct = false
                    i++
                }
                ch in consonants -> {
                    // Special conjuncts: ক্ষ (k+্+ষ) and জ্ঞ (জ+্+ঞ)
                    if (i + 2 < n && word[i + 1] == HASANTA) {
                        val next = word[i + 2]
                        if (ch == 'ক' && next == 'ষ') {
                            out.append(if (i == 0) "kh" else "kkh")
                            i += 3
                            val trailing = consumeVowelOrInherent(word, i, out, hadVowel, isConjunctEnd = true, base = 'ষ')
                            if (trailing.consumedVowel) hadVowel = true
                            afterConjunct = !trailing.consumedVowel
                            i = trailing.nextIndex
                            continue
                        }
                        if (ch == 'জ' && next == 'ঞ') {
                            out.append(if (i == 0) "gy" else "gg")
                            i += 3
                            val trailing = consumeVowelOrInherent(word, i, out, hadVowel, isConjunctEnd = true, base = 'ঞ')
                            if (trailing.consumedVowel) hadVowel = true
                            afterConjunct = !trailing.consumedVowel
                            i = trailing.nextIndex
                            continue
                        }
                        if (ch == 'ঙ' && next == 'গ') {
                            out.append("ng")
                            i += 3
                            val trailing = consumeVowelOrInherent(word, i, out, hadVowel, isConjunctEnd = true, base = 'গ')
                            if (trailing.consumedVowel) hadVowel = true
                            afterConjunct = !trailing.consumedVowel
                            i = trailing.nextIndex
                            continue
                        }
                        if (ch == 'ঙ' && next == 'ক') {
                            out.append("nk")
                            i += 3
                            val trailing = consumeVowelOrInherent(word, i, out, hadVowel, isConjunctEnd = true, base = 'ক')
                            if (trailing.consumedVowel) hadVowel = true
                            afterConjunct = !trailing.consumedVowel
                            i = trailing.nextIndex
                            continue
                        }
                    }

                    val baseRoman = consonants.getValue(ch)
                    val atStart = i == 0

                    // Handle phola (consonant + ্ + য/ব/ম/র)
                    if (i + 2 < n && word[i + 1] == HASANTA) {
                        val second = word[i + 2]
                        when (second) {
                            'য' -> { // Jophola
                                val hasAa = i + 3 < n && word[i + 3] == '\u09BE'
                                when {
                                    atStart && hasAa -> {
                                        out.append(baseRoman).append("ya")
                                        hadVowel = true
                                        afterConjunct = false
                                        i += 4
                                        continue
                                    }
                                    atStart && (i + 3 >= n || word[i + 3] !in vowelSigns) -> {
                                        out.append(baseRoman).append('e')
                                        hadVowel = true
                                        afterConjunct = false
                                        i += 3
                                        continue
                                    }
                                    !atStart -> {
                                        out.append(baseRoman).append(baseRoman)
                                        i += 3
                                        val trailing = consumeVowelOrInherent(word, i, out, hadVowel, isConjunctEnd = true, base = ch)
                                        if (trailing.consumedVowel) hadVowel = true
                                        afterConjunct = !trailing.consumedVowel
                                        i = trailing.nextIndex
                                        continue
                                    }
                                }
                            }
                            'ব' -> { // Bophola
                                if (atStart) {
                                    out.append(baseRoman)
                                } else {
                                    out.append(baseRoman).append(baseRoman)
                                }
                                i += 3
                                val trailing = consumeVowelOrInherent(word, i, out, hadVowel, isConjunctEnd = !atStart, base = ch)
                                if (trailing.consumedVowel) hadVowel = true
                                afterConjunct = !trailing.consumedVowel
                                i = trailing.nextIndex
                                continue
                            }
                            'ম' -> { // Mophola
                                when {
                                    atStart -> out.append(baseRoman)
                                    ch in pronouncedMopholaBases -> out.append(baseRoman).append('m')
                                    else -> out.append(baseRoman).append(baseRoman)
                                }
                                i += 3
                                val trailing = consumeVowelOrInherent(word, i, out, hadVowel, isConjunctEnd = !atStart, base = ch)
                                if (trailing.consumedVowel) hadVowel = true
                                afterConjunct = !trailing.consumedVowel
                                i = trailing.nextIndex
                                continue
                            }
                            'র' -> { // Rophola
                                out.append(baseRoman).append('r')
                                i += 3
                                val trailing = consumeVowelOrInherent(word, i, out, hadVowel, isConjunctEnd = true, base = 'র')
                                if (trailing.consumedVowel) hadVowel = true
                                afterConjunct = !trailing.consumedVowel
                                i = trailing.nextIndex
                                continue
                            }
                        }
                    }

                    // Normal consonant
                    out.append(baseRoman)
                    i++

                    // Explicit hasanta joins into the next consonant (no vowel)
                    if (i < n && word[i] == HASANTA) {
                        i++
                        afterConjunct = true
                        continue
                    }

                    val trailing = consumeVowelOrInherent(word, i, out, hadVowel, isConjunctEnd = afterConjunct, base = ch)
                    if (trailing.consumedVowel) hadVowel = true
                    afterConjunct = false
                    i = trailing.nextIndex
                }
                else -> i++
            }
        }
        return out.toString()
    }

    private data class Step(val nextIndex: Int, val consumedVowel: Boolean)

    private fun consumeVowelOrInherent(
        word: String,
        index: Int,
        out: StringBuilder,
        hadVowel: Boolean,
        isConjunctEnd: Boolean,
        base: Char
    ): Step {
        var i = index
        // Skip chandrabindu if attached before/after vowel sign
        while (i < word.length && word[i] == CHANDRABINDU) i++

        // Explicit vowel sign (kar)
        if (i < word.length && word[i] in vowelSigns) {
            out.append(vowelSigns.getValue(word[i]))
            i++
            while (i < word.length && word[i] == CHANDRABINDU) i++
            return Step(i, consumedVowel = true)
        }

        // Trailing hasanta (explicit vowelless)
        if (i < word.length && word[i] == HASANTA) {
            return Step(i + 1, consumedVowel = false)
        }

        // Decide whether to emit the inherent 'o' vowel
        val keepInherent = shouldEmitInherentVowel(word, i, hadVowel, isConjunctEnd, base)
        if (keepInherent) out.append('o')
        return Step(i, consumedVowel = keepInherent)
    }

    private fun shouldEmitInherentVowel(
        word: String,
        nextIndex: Int,
        hadVowel: Boolean,
        isConjunctEnd: Boolean,
        base: Char
    ): Boolean {
        val atEnd = nextIndex >= word.length
        if (atEnd) {
            // Single-consonant word, word ending in a conjunct (কষ্ট -> koshto), or word-final হ (সহ -> shoho)
            return !hadVowel || isConjunctEnd || base == 'হ'
        }

        val next = word[nextIndex]
        // Before anusvara (ং) or visarga (ঃ), keep inherent vowel (রং -> rong, এবং -> ebong)
        if (next == ANUSVARA || next == VISARGA) return true
        // Before khanda-ta (ৎ), keep inherent vowel (হঠাৎ -> hothat, সৎ -> shot)
        if (next == KHANDA_TA) return true
        // First syllable of the word keeps its inherent vowel (কর -> kor, বল -> bol, এখন has এ)
        if (!hadVowel) return true
        // After a conjunct, keep inherent vowel unless followed by a consonant with an explicit vowel sign
        if (isConjunctEnd) return true

        // Medial bare consonant: drop inherent 'o' if followed by a consonant that has an explicit vowel sign
        // (আজকে -> ajke, করতে -> korte, আপনি -> apni), keep it if followed by a final bare consonant
        // (এখন -> ekhon, কেমন -> kemon, সময় -> shomoy).
        if (next in consonants) {
            val afterNext = word.getOrNull(nextIndex + 1)
            val nextHasExplicitVowel = afterNext != null && afterNext in vowelSigns
            val nextIsConjunct = afterNext == HASANTA
            if (nextHasExplicitVowel || nextIsConjunct) return false
            return true
        }

        return false
    }

    private fun capitalizeSentences(text: String): String {
        val out = StringBuilder(text.length)
        var capitalizeNext = true
        for (ch in text) {
            if (capitalizeNext && ch in 'a'..'z') {
                out.append(ch.uppercaseChar())
                capitalizeNext = false
            } else {
                out.append(ch)
                if (ch.isLetterOrDigit()) {
                    capitalizeNext = false
                } else if (ch == '.' || ch == '?' || ch == '!' || ch == '\n') {
                    capitalizeNext = true
                }
            }
        }
        return out.toString()
    }
}
