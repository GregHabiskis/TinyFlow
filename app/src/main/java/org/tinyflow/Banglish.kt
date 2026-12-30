// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

/**
 * Zero-dependency, offline Bengali-script to colloquial Banglish (Romanized Bengali) transliterator.
 * Combines phrase overrides, English loanword + phonetic lexicon recovery (with Bengali suffix
 * stripping), and Bengali phonetic rules while preserving non-Bengali text, punctuation, digits,
 * and TinyPar paragraph breaks.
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

    // Multi-word conversational English phrases commonly spoken inside Banglish.
    private val phrases: List<Pair<String, String>> = listOf(
        "বাই দ্য ওয়ে" to "by the way",
        "বাই দা ওয়ে" to "by the way",
        "টু বি অনেস্ট" to "to be honest",
        "থ্যাংক ইউ" to "thank you",
        "থ্যাঙ্ক ইউ" to "thank you",
        "থ্যাংক ইউ সো মাচ" to "thank you so much",
        "থ্যাঙ্ক ইউ সো মাচ" to "thank you so much",
        "গুড মর্নিং" to "good morning",
        "গুড ইভনিং" to "good evening",
        "গুড নাইট" to "good night",
        "গুড আফটারনুন" to "good afternoon",
        "নো প্রবলেম" to "no problem",
        "অফ কোর্স" to "of course",
        "ইন ফ্যাক্ট" to "in fact",
        "অ্যাট লিস্ট" to "at least",
        "এট লিস্ট" to "at least",
        "অ্যাজ ওয়েল" to "as well",
        "রাইট নাউ" to "right now",
        "মেক সেন্স" to "make sense",
        "মেকস সেন্স" to "makes sense",
        "আই থিংক" to "I think",
        "আই থিঙ্ক" to "I think",
        "আই মিন" to "I mean",
        "আই গেস" to "I guess",
        "আই নো" to "I know",
        "ইউ নো" to "you know",
        "লেটস গো" to "let's go",
        "ওয়েট আ সেকেন্ড" to "wait a second",
        "ওয়ান সেকেন্ড" to "one second",
        "ওয়ান মিনিট" to "one minute",
        "সো মাচ" to "so much",
        "কল ব্যাক" to "call back",
        "নেভার মাইন্ড" to "never mind",
        "ডোন্ট ওয়ারি" to "don't worry",
        "টেক কেয়ার" to "take care",
        "সি ইউ" to "see you",
        "হোয়াটস আপ" to "what's up",
        "হাউ আর ইউ" to "how are you",
        "আই এম" to "I am",
        "নো ওয়ে" to "no way",
        "এনিওয়ে" to "anyway"
    ).sortedByDescending { it.first.length }.map { normalizeDecomposed(it.first) to it.second }

    // High-frequency English words (including short words < 4 letters) that TinyASR transcribes in Bengali script.
    private val englishDictionary: Map<String, String> = mapOf(
        // Greetings, fillers & discourse markers
        "হে" to "hey", "হেই" to "hey", "হ্যালো" to "hello", "হাই" to "hi", "বাই" to "bye",
        "ওকে" to "ok", "ওকেয়" to "okay", "সরি" to "sorry", "প্লিজ" to "please",
        "থ্যাংকস" to "thanks", "থ্যাঙ্কস" to "thanks", "থ্যাংক" to "thank", "থ্যাঙ্ক" to "thank",
        "ইউ" to "you", "ব্রো" to "bro", "গাইজ" to "guys", "ডুড" to "dude", "ম্যান" to "man",
        "ইয়েস" to "yes", "ইয়া" to "yeah", "ইয়েপ" to "yep", "নোপ" to "nope", "শিয়র" to "sure", "সিওর" to "sure",
        "ওয়েল" to "well", "সো" to "so", "বাট" to "but", "বিকজ" to "because", "জাস্ট" to "just",
        "রাইট" to "right", "ওয়েট" to "wait", "নাউ" to "now", "দেন" to "then", "মেবি" to "maybe", "মেইবি" to "maybe",
        "রিয়েলি" to "really", "একচুয়ালি" to "actually", "অ্যাকচুয়ালি" to "actually",
        "বেসিক্যালি" to "basically", "লিটারালি" to "literally", "সিরিয়াসলি" to "seriously",
        "অনেস্টলি" to "honestly", "ডেফিনিটলি" to "definitely", "প্রব্যাবলি" to "probably",
        "এক্সাক্টলি" to "exactly", "অবভিয়াসলি" to "obviously", "অলরেডি" to "already",
        "অলমোস্ট" to "almost", "অলওয়েজ" to "always", "নেভার" to "never", "এগেইন" to "again",
        "কুল" to "cool", "নাইস" to "nice", "গ্রেট" to "great", "অসাম" to "awesome", "পারফেক্ট" to "perfect",
        "গুড" to "good", "ব্যাড" to "bad", "ফাইন" to "fine", "বিজি" to "busy", "ফ্রি" to "free", "রেডি" to "ready",
        "সেম" to "same", "নিউ" to "new", "ওল্ড" to "old", "নেক্সট" to "next", "লাস্ট" to "last", "ফার্স্ট" to "first",
        "বেস্ট" to "best", "বেটার" to "better", "ফাস্ট" to "fast", "স্লো" to "slow", "ইজি" to "easy", "হার্ড" to "hard",
        // Everyday & work/tech English words
        "অফিস" to "office", "ফোন" to "phone", "মিটিং" to "meeting", "কল" to "call", "মেসেজ" to "message",
        "ইমেইল" to "email", "ইমেল" to "email", "ল্যাপটপ" to "laptop", "কম্পিউটার" to "computer",
        "মোবাইল" to "mobile", "ইন্টারনেট" to "internet", "ওয়াইফাই" to "Wi-Fi", "অ্যাপ" to "app",
        "ভিডিও" to "video", "অডিও" to "audio", "ভয়েস" to "voice", "ফটো" to "photo", "ইমেজ" to "image",
        "হোয়াটসঅ্যাপ" to "WhatsApp", "ফেসবুক" to "Facebook", "ইউটিউব" to "YouTube", "গুগল" to "Google",
        "গিটহাব" to "GitHub", "অ্যান্ড্রয়েড" to "Android", "উইন্ডোজ" to "Windows",
        "মর্নিং" to "morning", "নাইট" to "night", "টাইম" to "time", "ডেট" to "date",
        "ট্রেন" to "train", "বাস" to "bus", "কার" to "car", "বাইক" to "bike", "রোড" to "road",
        "স্কুল" to "school", "কলেজ" to "college", "ইউনিভার্সিটি" to "university",
        "হাসপাতাল" to "hospital", "ডাক্তার" to "doctor", "মার্কেট" to "market",
        "ব্যাংক" to "bank", "ব্যাঙ্ক" to "bank", "টিকিট" to "ticket", "হোটেল" to "hotel",
        "রেস্টুরেন্ট" to "restaurant", "প্রজেক্ট" to "project", "টিম" to "team", "বস" to "boss",
        "পাসওয়ার্ড" to "password", "চার্জার" to "charger", "ব্যাটারি" to "battery",
        "ক্যামেরা" to "camera", "স্ক্রিন" to "screen", "কিবোর্ড" to "keyboard", "কীবোর্ড" to "keyboard",
        "নাম্বার" to "number", "নম্বর" to "number", "অর্ডার" to "order", "ডেলিভারি" to "delivery",
        "পেমেন্ট" to "payment", "গ্রুপ" to "group", "চ্যাট" to "chat", "লিংক" to "link", "লিঙ্ক" to "link",
        "ফাইল" to "file", "ফোল্ডার" to "folder", "কোড" to "code", "মোড" to "mode", "বাগ" to "bug",
        "ফিক্স" to "fix", "পুশ" to "push", "পুল" to "pull", "ব্রাঞ্চ" to "branch", "মার্জ" to "merge",
        "কমিট" to "commit", "বিল্ড" to "build", "ডিবাগ" to "debug", "ডিবাগিং" to "debugging",
        "সেটিংস" to "settings", "ল্যাঙ্গুয়েজ" to "language", "মডেল" to "model", "টেক্সট" to "text",
        "চেক" to "check", "আপডেট" to "update", "ডাউনলোড" to "download", "আপলোড" to "upload",
        "ইন্সটল" to "install", "ইনস্টল" to "install", "কানেক্ট" to "connect", "রিস্টার্ট" to "restart",
        "ডিলেট" to "delete", "এডিট" to "edit", "সেভ" to "save", "শেয়ার" to "share", "সেন্ড" to "send",
        "প্ল্যান" to "plan", "সিস্টেম" to "system", "প্রবলেম" to "problem", "ইস্যু" to "issue",
        "আইডিয়া" to "idea", "অপশন" to "option", "সাপোর্ট" to "support", "ফিচার" to "feature",
        "ক্লাস" to "class", "এক্সাম" to "exam", "টেস্ট" to "test", "নোট" to "note", "বুক" to "book",
        "পয়েন্ট" to "point", "ব্যাক" to "back", "স্টার্ট" to "start", "স্টপ" to "stop", "ইউজ" to "use",
        "কফি" to "coffee", "ডিনার" to "dinner", "লাঞ্চ" to "lunch", "ব্রেকফাস্ট" to "breakfast",
        "ডেটা" to "data", "ডাটা" to "data", "সার্ভার" to "server", "ক্লাউড" to "cloud", "অফলাইন" to "offline",
        "অনলাইন" to "online", "ল্যাটেন্সি" to "latency", "স্পিড" to "speed", "মেমোরি" to "memory"
    ).mapKeys { normalizeDecomposed(it.key) }

    // High-frequency Bengali words with colloquial spellings / inherent-vowel exceptions.
    private val bengaliDictionary: Map<String, String> = mapOf(
        "হ্যাঁ" to "ha", "না" to "na", "চা" to "cha", "ভালো" to "bhalo", "ভাল" to "bhalo",
        "খেয়েছো" to "kheyecho", "খেয়েছ" to "kheyecho", "খেয়েছি" to "kheyechi",
        "খেয়েছিস" to "kheyechish", "খেয়েছিলিস" to "kheyechilis",
        "করেছো" to "korecho", "করেছ" to "korecho", "করেছি" to "korechi", "করেছে" to "koreche",
        "করেছিস" to "korechish", "বলেছিস" to "bolechish", "গিয়েছিস" to "giyechish",
        "হয়েছে" to "hoyeche", "হবে" to "hobe", "কখনো" to "kokhono", "এখনো" to "ekhono",
        "তখনো" to "tokhono", "একদম" to "ekdom", "একটু" to "ektu", "অবশ্যই" to "obosshoi",
        "ধন্যবাদ" to "dhonnobad", "জন্য" to "jonno", "সমস্যা" to "shomossha",
        "ব্যস্ত" to "byasto", "ব্যাপার" to "byapar", "সত্যি" to "shotti", "নিশ্চয়ই" to "nishchoi",
        "আমাদের" to "amader", "তোমাদের" to "tomader", "আপনার" to "apnar",
        "তোমার" to "tomar", "আমার" to "amar", "কেন" to "keno", "যেন" to "jeno",
        "কোনো" to "kono", "কোন" to "kon", "কিছু" to "kichu", "সবাই" to "shobai", "অনেক" to "onek",
        "বড়" to "boro", "ছোট" to "choto", "সময়" to "shomoy",
        "ছিল" to "chilo", "হল" to "holo", "গেল" to "gelo", "দিল" to "dilo", "নিল" to "nilo",
        "এল" to "elo", "পেল" to "pelo", "করল" to "korlo", "বলল" to "bollo", "খেল" to "khelo"
    ).mapKeys { normalizeDecomposed(it.key) }

    // Bengali clitics & case suffixes commonly attached to English loanwords (e.g., অফিসে -> office e, ব্রাঞ্চটা -> branch ta).
    private val englishSuffixes: List<Pair<String, String>> = listOf(
        "গুলো" to "gulo",
        "গুলা" to "gula",
        "টার" to "tar",
        "টির" to "tir",
        "টা" to "ta",
        "টি" to "ti",
        "য়ে" to "e",
        "ের" to "er",
        "তে" to "te",
        "কে" to "ke",
        "ে" to "e"
    ).map { normalizeDecomposed(it.first) to it.second }

    fun transliterate(input: String): String {
        if (input.isEmpty()) return input
        val normalized = applyPhraseOverrides(normalizeDecomposed(input))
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

    private fun applyPhraseOverrides(text: String): String {
        var current = text
        for ((bnPhrase, enPhrase) in phrases) {
            if (!current.contains(bnPhrase)) continue
            current = replaceWholeBengaliPhrase(current, bnPhrase, enPhrase)
        }
        return current
    }

    private fun replaceWholeBengaliPhrase(text: String, target: String, replacement: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val idx = text.indexOf(target, i)
            if (idx < 0) {
                sb.append(text, i, text.length)
                break
            }
            val beforeOk = idx == 0 || !isBengaliWordChar(text[idx - 1])
            val end = idx + target.length
            val afterOk = end >= text.length || !isBengaliWordChar(text[end])
            if (beforeOk && afterOk) {
                sb.append(text, i, idx).append(replacement)
                i = end
            } else {
                sb.append(text, i, idx + 1)
                i = idx + 1
            }
        }
        return sb.toString()
    }

    /** Fold NFD-decomposed Bengali letters (ড়, ঢ়, য়), split vowel signs (ো, ৌ), and strip ZWJ/ZWNJ. */
    internal fun normalizeDecomposed(text: String): String {
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val next = text.getOrNull(i + 1)
            when {
                c == '\u200C' || c == '\u200D' -> i++ // ZWNJ / ZWJ (e.g. র‍্যান্ডম -> র্যান্ডম)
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
        // 1. Exact matches in Bengali or high-frequency English dictionaries
        bengaliDictionary[word]?.let { return it }
        englishDictionary[word]?.let { return it }

        // 2. Exact English loanword + Bengali suffix (e.g. মিটিংয়ে -> meeting e, অফিসে -> office e)
        for ((bnSuffix, romanSuffix) in englishSuffixes) {
            if (word.length > bnSuffix.length + 2 && word.endsWith(bnSuffix)) {
                val stem = word.substring(0, word.length - bnSuffix.length)
                englishDictionary[stem]?.let { return "$it $romanSuffix" }
            }
        }

        // 3. Direct phonetic English lexicon lookup (handles arbitrary spoken English words)
        val rawRoman = phoneticTransliterate(word)
        EnglishPhoneticLookup.resolve(word, rawRoman)?.let { return it }

        // 4. Phonetic English lexicon lookup after Bengali clitic/case-suffix stripping
        for ((bnSuffix, romanSuffix) in englishSuffixes) {
            if (word.length > bnSuffix.length + 2 && word.endsWith(bnSuffix)) {
                val stem = word.substring(0, word.length - bnSuffix.length)
                val stemRoman = phoneticTransliterate(stem)
                EnglishPhoneticLookup.resolve(stem, stemRoman)?.let { return "$it $romanSuffix" }
            }
        }

        // 5. Fallback to native Bengali phonetic transliteration
        return rawRoman
    }

    internal fun phoneticTransliterate(word: String): String {
        val out = StringBuilder(word.length * 2)
        val n = word.length
        var i = 0
        var hadVowel = false
        var afterConjunct = false

        while (i < n) {
            val ch = word[i]
            when {
                // Bengali অ্যা (অ + ্ + য + া) represents /æ/ as in অ্যাপ, অ্যান্ড্রয়েড, অ্যাকচুয়ালি
                ch == 'অ' && i + 3 < n && word[i + 1] == HASANTA && word[i + 2] == 'য' && word[i + 3] == '\u09BE' -> {
                    out.append('a')
                    hadVowel = true
                    afterConjunct = false
                    i += 4
                }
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
                    // Special conjuncts: ক্ষ (k+্+ষ), জ্ঞ (জ+্+ঞ), ঙ্গ (ঙ+্+গ), ঙ্ক (ঙ+্+ক)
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
                                    !atStart && hasAa -> {
                                        // Mid-word ্যা (e.g. পারফরম্যান্স, ক্যানসেল, ব্র্যান্ড)
                                        out.append(baseRoman).append('a')
                                        hadVowel = true
                                        afterConjunct = false
                                        i += 4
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
        while (i < word.length && word[i] == CHANDRABINDU) i++

        if (i < word.length && word[i] in vowelSigns) {
            out.append(vowelSigns.getValue(word[i]))
            i++
            while (i < word.length && word[i] == CHANDRABINDU) i++
            return Step(i, consumedVowel = true)
        }

        if (i < word.length && word[i] == HASANTA) {
            return Step(i + 1, consumedVowel = false)
        }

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
            return !hadVowel || isConjunctEnd || base == 'হ'
        }

        val next = word[nextIndex]
        if (next == ANUSVARA || next == VISARGA) return true
        if (next == KHANDA_TA) return true
        if (!hadVowel) return true
        if (isConjunctEnd) return true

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
