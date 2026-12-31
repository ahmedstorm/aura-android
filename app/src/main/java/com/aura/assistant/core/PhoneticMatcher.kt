package com.aura.assistant.core

/**
 * Pure-Kotlin bidirectional Arabic <-> English phonetic matcher (0 MB, 0 tokens).
 *
 * When Android's Arabic SpeechRecognizer hears the user pronounce an English app or button name
 * (e.g., "state.io" transcribed as "ستيت دون اي او" / "ستيت دوت اي او", "Spotify" as "سبوتيفاي",
 * "Settings" as "سيتينجز", "CapCut" as "كاب كات", etc.), this converts both strings into:
 *   1) a normalized rough phonetic Latin representation (preserving dots & vowel anchors)
 *   2) a collapsed consonant skeleton (equating b/p, f/v, c/k/q, g/j, t/ط, d/ض, s/ص, sh/ch/ش/تش)
 * and computes a combined similarity score using Levenshtein + Bigram Dice + containment.
 */
object PhoneticMatcher {

    private val DIACRITICS = Regex("[\\u064B-\\u065F\\u0670\\u0640]")
    private val SPACES = Regex("\\s+")
    private val NON_ALNUM_DOT = Regex("[^a-z0-9.]+")
    private val MULTI_DOT = Regex("\\.+")
    private val REPEAT_CHARS = Regex("(.)\\1+")

    // Spoken punctuation words commonly emitted by Arabic STT when dictating English names/domains
    private val SPOKEN_DOT = Regex("(?:^|\\s)(?:دوت|دون|نقطه|نقطة|بوينت|dot|point)(?=\\s|$)")
    private val SPOKEN_DASH = Regex("(?:^|\\s)(?:داش|شرطه|شرطة|هايفن|dash|hyphen)(?=\\s|$)")
    private val SPOKEN_UNDERSCORE = Regex("(?:^|\\s)(?:اندر\\s*سكور|underscore)(?=\\s|$)")

    // Spoken English letter-name pairs/words (only matched as standalone space-separated tokens)
    private val SPOKEN_LETTER_TOKENS: Map<String, String> = mapOf(
        "اي" to "i",
        "ايه" to "a",
        "او" to "o",
        "يو" to "u",
        "بي" to "b",
        "سي" to "c",
        "دي" to "d",
        "إي" to "e",
        "اف" to "f",
        "جي" to "g",
        "اتش" to "h",
        "جاي" to "j",
        "جيه" to "j",
        "كي" to "k",
        "كيه" to "k",
        "ال" to "l",
        "ام" to "m",
        "ان" to "n",
        "كيو" to "q",
        "ار" to "r",
        "اس" to "s",
        "تي" to "t",
        "في" to "v",
        "دبليو" to "w",
        "اكس" to "x",
        "واي" to "y",
        "زد" to "z",
        "زي" to "z"
    )

    // Common English letter sequences mapped to the same phonetic representation as Arabic
    private fun normalizeLatinPhonetics(input: String): String {
        var s = input.lowercase()
        s = s.replace("tch", "x")
            .replace("sh", "x")
            .replace("ch", "x")
            .replace("ph", "f")
            .replace("ck", "k")
            .replace("qu", "kw")
            .replace("th", "t")
            .replace("gh", "")
            .replace("ce", "se")
            .replace("ci", "si")
            .replace("cy", "si")
            .replace("dg", "g")
        val sb = StringBuilder(s.length)
        for (ch in s) {
            when (ch) {
                'p' -> sb.append('b')
                'v' -> sb.append('f')
                'c', 'q' -> sb.append('k')
                'j' -> sb.append('g')
                'y' -> sb.append('i')
                'e' -> sb.append('i')
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun hasArabic(s: String): Boolean = s.any { it in '\u0600'..'\u06FF' }
    private fun hasLatin(s: String): Boolean = s.any { it in 'a'..'z' || it in 'A'..'Z' }

    fun isCrossScript(a: String, b: String): Boolean {
        val aAr = hasArabic(a)
        val aLa = hasLatin(a)
        val bAr = hasArabic(b)
        val bLa = hasLatin(b)
        return (aAr && bLa) || (aLa && bAr)
    }

    /**
     * Converts spoken Arabic punctuation & letter sequences into unified phonetic Latin.
     */
    fun toPhoneticLatin(raw: String): String {
        if (raw.isBlank()) return ""
        var s = ArabicNorm.norm(raw)
            .replace(DIACRITICS, "")
            .replace(SPOKEN_DOT, ".")
            .replace(SPOKEN_DASH, " ")
            .replace(SPOKEN_UNDERSCORE, " ")
            .replace(Regex("\\s*\\.\\s*"), ".")
            .replace(SPACES, " ")
            .trim()

        // Split on dots first so "ستيت.اي او" handles each segment cleanly
        val segments = s.split(".").filter { it.isNotBlank() }
        val convertedSegments = segments.map { seg ->
            val words = seg.trim().split(" ").filter { it.isNotBlank() }
            // Check if this segment looks like spelled-out single English letters (e.g. "اي او" -> "io")
            val allLetters = words.size >= 2 && words.all { SPOKEN_LETTER_TOKENS.containsKey(it) }
            if (allLetters) {
                normalizeLatinPhonetics(words.joinToString("") { SPOKEN_LETTER_TOKENS[it] ?: it })
            } else {
                val mappedWords = words.map { w ->
                    if (hasArabic(w)) transliterateWord(w)
                    else normalizeLatinPhonetics(w)
                }
                mappedWords.joinToString("")
            }
        }

        val joined = convertedSegments.joinToString(".")
            .replace(NON_ALNUM_DOT, "")
            .replace(MULTI_DOT, ".")
            .trim('.')

        return collapseRepeats(joined)
    }

    private fun transliterateWord(word: String): String {
        // Standalone single-letter word after a dot or in short acronyms
        if (word.length <= 3 && SPOKEN_LETTER_TOKENS.containsKey(word)) {
            return normalizeLatinPhonetics(SPOKEN_LETTER_TOKENS[word] ?: word)
        }
        var w = word
            .replace("تش", "x")
            .replace("دج", "g")
            .replace("كس", "x")
        val sb = StringBuilder(w.length * 2)
        for (ch in w) {
            when (ch) {
                'ا', 'أ', 'إ', 'آ', 'ع' -> sb.append('a')
                'ب', 'پ' -> sb.append('b')
                'ت', 'ط', 'ث' -> sb.append('t')
                'ج', 'چ' -> sb.append('g')
                'ح', 'ه', 'خ', 'ة' -> sb.append('h')
                'د', 'ض', 'ذ' -> sb.append('d')
                'ر' -> sb.append('r')
                'ز', 'ظ' -> sb.append('z')
                'س', 'ص' -> sb.append('s')
                'ش' -> sb.append('x')
                'ف', 'ڤ' -> sb.append('f')
                'ق', 'ك', 'گ' -> sb.append('k')
                'ل' -> sb.append('l')
                'م' -> sb.append('m')
                'ن' -> sb.append('n')
                'و', 'ؤ' -> sb.append('o')
                'ي', 'ى', 'ئ' -> sb.append('i')
                'x' -> sb.append('x')
                'g' -> sb.append('g')
                in 'a'..'z', in '0'..'9', '.' -> sb.append(ch)
                else -> {}
            }
        }
        return sb.toString()
    }

    /**
     * Consonant skeleton: drops internal vowels and collapses duplicate characters.
     * Preserves dots as word/extension separators only if needed; here strips dots for tight matching.
     */
    fun toConsonantSkeleton(raw: String): String {
        val phon = toPhoneticLatin(raw).replace(".", "")
        if (phon.isEmpty()) return ""
        val sb = StringBuilder(phon.length)
        for (i in phon.indices) {
            val ch = phon[i]
            val isVowel = ch == 'a' || ch == 'e' || ch == 'i' || ch == 'o' || ch == 'u'
            // Keep leading vowel only if the word is very short (e.g., "io", "ai", "ok")
            if (!isVowel || (phon.length <= 4 && i == 0)) {
                sb.append(ch)
            }
        }
        return collapseRepeats(sb.toString())
    }

    private fun collapseRepeats(s: String): String {
        if (s.length <= 1) return s
        val sb = StringBuilder(s.length)
        var prev = '\u0000'
        for (ch in s) {
            if (ch != prev) {
                sb.append(ch)
                prev = ch
            }
        }
        return sb.toString()
    }

    private fun levenshteinSimilarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val m = a.length
        val n = b.length
        var prev = IntArray(n + 1) { it }
        var curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i
            val ca = a[i - 1]
            for (j in 1..n) {
                val cost = if (ca == b[j - 1]) 0 else 1
                curr[j] = minOf(
                    curr[j - 1] + 1,
                    prev[j] + 1,
                    prev[j - 1] + cost
                )
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        val maxLen = maxOf(m, n)
        return 1.0 - (prev[n].toDouble() / maxLen.toDouble())
    }

    private fun diceSimilarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.length < 2 || b.length < 2) return 0.0
        val setA = HashSet<String>(a.length)
        for (i in 0 until a.length - 1) setA.add(a.substring(i, i + 2))
        val setB = HashSet<String>(b.length)
        for (i in 0 until b.length - 1) setB.add(b.substring(i, i + 2))
        var inter = 0
        for (bg in setA) if (setB.contains(bg)) inter++
        return (2.0 * inter) / (setA.size + setB.size)
    }

    /**
     * Returns a combined phonetic similarity score in [0.0, 1.0].
     */
    fun similarity(query: String, candidate: String): Double {
        val qp = toPhoneticLatin(query)
        val cp = toPhoneticLatin(candidate)
        if (qp.isEmpty() || cp.isEmpty()) return 0.0

        val qNoDot = qp.replace(".", "")
        val cNoDot = cp.replace(".", "")
        if (qNoDot == cNoDot) return 1.0

        val pLev = levenshteinSimilarity(qp, cp)
        val pNoDotLev = levenshteinSimilarity(qNoDot, cNoDot)
        val pDice = diceSimilarity(qNoDot, cNoDot)
        val bestPhon = maxOf(pLev, pNoDotLev, pDice)

        val qs = toConsonantSkeleton(query)
        val cs = toConsonantSkeleton(candidate)
        val bestSkel = if (qs.length >= 2 && cs.length >= 2) {
            maxOf(
                levenshteinSimilarity(qs, cs),
                diceSimilarity(qs, cs)
            )
        } else 0.0

        // Blend: consonant skeleton carries strong weight across Arabic<->English vowels
        var score = (bestPhon * 0.55) + (bestSkel * 0.45)

        // Exact consonant skeleton match with similar length (e.g. "سكيتش بوك" vs "sketchbook")
        if (qs.length >= 3 && qs == cs) {
            score = maxOf(score, 0.96)
        }
        // Clean containment on skeleton (e.g. "سيتينج" inside "Settings")
        if (qs.length >= 3 && cs.contains(qs) && qs.length.toDouble() / cs.length >= 0.55) {
            score = maxOf(score, 0.84)
        }
        // Both have dot extension and match at the end (e.g. ".io", ".ai", ".com")
        if (qp.contains('.') && cp.contains('.')) {
            val qExt = qp.substringAfterLast('.')
            val cExt = cp.substringAfterLast('.')
            if (qExt.isNotEmpty() && qExt == cExt) {
                score = minOf(1.0, score + 0.08)
            }
        }
        return score
    }

    /**
     * Computes a node-scoring bonus (0..115) for SemanticLexicon / AppCatalog / Drawer matching.
     */
    fun scoreBonus(query: String, candidateLabel: String): Int {
        if (query.isBlank() || candidateLabel.isBlank()) return 0
        val sim = similarity(query, candidateLabel)
        val cross = isCrossScript(query, candidateLabel)
        val threshold = if (cross) 0.58 else 0.72
        if (sim < threshold) return 0
        return when {
            sim >= 0.92 -> 115
            sim >= 0.82 -> 95
            sim >= 0.72 -> 75
            sim >= 0.64 -> 58
            else -> 46
        }
    }
}
