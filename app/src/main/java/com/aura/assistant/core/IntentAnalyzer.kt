package com.aura.assistant.core

/**
 * IntentAnalyzer: Makes Aura's Local Brain resilient to Egyptian Arabic phrasing,
 * politeness fillers, feminine/masculine verbs, and small Speech-to-Text typos!
 */
object IntentAnalyzer {

    private val FILLER_PHRASES = listOf(
        "لو سمحت", "من فضلك", "ممكن", "بعد اذنك", "يا اسطى", "يا اورا", "يا أورا",
        "عايزك", "عاوزك", "عايز", "عاوز", "محتاجك", "محتاج", "اريد منك", "اريد",
        "بقولك", "اسمعني", "اسمع", "بص يا", "بص", "طيب", "طب", "حالا", "دلوقتي",
        "بسرعه", "فورا", "كده", "بقى", "بقي", "شويه", "please", "can you", "could you"
    )

    private val MULTI_SPACE = Regex("\\s+")

    /**
     * Cleans conversational fillers & normalizes Egyptian Arabic verb forms
     * so "لو سمحت ممكن تطفيلي الكشاف دلوقتي" -> "اطفي الكشاف"
     */
    fun clean(raw: String): String {
        var s = ArabicNorm.norm(raw)
        s = s.replace(Regex("[،,.!؟?;:\"'()\\[\\]{}]"), " ")
        for (f in FILLER_PHRASES) {
            val nf = ArabicNorm.norm(f)
            s = s.replace(Regex("(^|\\s)${Regex.escape(nf)}(\\s|$)"), " ")
        }
        // Normalize feminine/colloquial imperatives & STT slips
        s = s.replace(Regex("\\bافتحي\\b"), "افتح")
            .replace(Regex("\\bافتحلي\\b"), "افتح")
            .replace(Regex("\\bافتح لي\\b"), "افتح")
            .replace(Regex("\\bاقفلي\\b"), "اقفل")
            .replace(Regex("\\bاقفللي\\b"), "اقفل")
            .replace(Regex("\\bاطفيلي\\b"), "اطفي")
            .replace(Regex("\\bاطفي لي\\b"), "اطفي")
            .replace(Regex("\\bشغلي\\b"), "شغل")
            .replace(Regex("\\bشغللي\\b"), "شغل")
            .replace(Regex("\\bشغل لي\\b"), "شغل")
            .replace(Regex("\\bارسمي\\b"), "ارسم")
            .replace(Regex("\\bارسملي\\b"), "ارسم")
            .replace(Regex("\\bارسم لي\\b"), "ارسم")
            .replace(Regex("\\bاسامي\\b"), "ارسم")
            .replace(Regex("\\bدوسي\\b"), "دوس")
            .replace(Regex("\\bاضغطي\\b"), "اضغط")
            .replace(Regex("\\bاختاري\\b"), "اختار")
            .replace(Regex("\\bابحثلي\\b"), "ابحث")
            .replace(Regex("\\bابحث لي\\b"), "ابحث")
            .replace(Regex("\\bابعثلي\\b"), "ابعت")
            .replace(Regex("\\bابعتلي\\b"), "ابعت")
            .replace(Regex("\\bابعث\\b"), "ابعت")
            .replace(Regex("\\bاكتبي\\b"), "اكتب")
            .replace(Regex("\\bاكتبلي\\b"), "اكتب")
            .replace(Regex("\\bقل لي\\b"), "قل")
            .replace(Regex("\\bقول لي\\b"), "قل")
            .replace(Regex("\\bقل له\\b"), "قل له")
            .replace(Regex("\\bقول له\\b"), "قل له")
            .replace(Regex("\\bالفرنس\\b"), "الاصدقاء")
            .replace(Regex("\\bالفرندز\\b"), "الاصدقاء")
            .replace(Regex("\\bوتساب\\b"), "واتساب")
            .replace(Regex("\\bالوتساب\\b"), "واتساب")
            .replace(Regex("\\bسكيتش\\b"), "سكتش")
            .replace(Regex("\\bاسكتش\\b"), "سكتش")
            .replace(Regex("\\bاسترول\\b"), "سكرول")
            .replace(Regex("\\bاسكرول\\b"), "سكرول")
            .replace(Regex("\\bكرول\\b"), "سكرول")
            .replace(Regex("\\bسكران\\b"), "سكرول")
            .replace(Regex("\\bسيكرول\\b"), "سكرول")
            .replace(Regex("\\bقالب لليمين\\b"), "اسحب يمين")
            .replace(Regex("\\bقالب يمين\\b"), "اسحب يمين")
            .replace(Regex("\\bقالب شمال\\b"), "اسحب شمال")
            .replace(Regex("\\bقالب الشاشه\\b"), "سكرول")
            .replace(Regex("\\bديسكاردو\\b"), "ديسكورد")
            .replace(Regex("\\bانسب سكرايب\\b"), "الغاء الاشتراك")
            .replace(Regex("\\bالان سبسكرايب\\b"), "الغاء الاشتراك")
            .replace(Regex("\\bان سبسكرايب\\b"), "الغاء الاشتراك")
            .replace(Regex("\\bلوطه\\b"), "نوته")
            .replace(Regex("\\bالبرنامج\\b"), "اقفل البرنامج")
            .replace(MULTI_SPACE, " ")
            .trim()
        // Deduplicate repeated 2-word phrases ("اضغط على اضغط على X" -> "اضغط على X")
        s = s.replace(Regex("(\\S+\\s+\\S+)(?:\\s+\\1)+"), "$1")
        // Deduplicate repeated single words ("اعمل اعمل اعمل" -> "اعمل")
        s = s.replace(Regex("(\\S+)(?:\\s+\\1)+"), "$1")
        // Fix accidental "اقفل اقفل البرنامج"
        s = s.replace("اقفل اقفل", "اقفل")
        return s.replace(MULTI_SPACE, " ").trim()
    }

    /**
     * Character bigram Dice similarity (0.0 .. 1.0) for typo-tolerant matching.
     */
    fun similarity(aRaw: String, bRaw: String): Double {
        val a = ArabicNorm.norm(aRaw).replace(" ", "")
        val b = ArabicNorm.norm(bRaw).replace(" ", "")
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        if (a.length < 2 || b.length < 2) return if (a == b) 1.0 else 0.0

        val bigA = mutableMapOf<String, Int>()
        for (i in 0 until a.length - 1) {
            val g = a.substring(i, i + 2)
            bigA[g] = (bigA[g] ?: 0) + 1
        }
        var overlap = 0
        for (i in 0 until b.length - 1) {
            val g = b.substring(i, i + 2)
            val cnt = bigA[g] ?: 0
            if (cnt > 0) {
                overlap++
                bigA[g] = cnt - 1
            }
        }
        return (2.0 * overlap) / ((a.length - 1) + (b.length - 1)).toDouble()
    }

    fun matchesAnyPhrase(input: String, phrases: List<String>, threshold: Double = 0.80): Boolean {
        val cleaned = clean(input)
        if (cleaned.isEmpty()) return false
        for (p in phrases) {
            val np = ArabicNorm.norm(p)
            if (cleaned == np) return true
            if (cleaned.length >= 3 && np.length >= 4 && similarity(cleaned, np) >= threshold) return true
        }
        return false
    }

    /**
     * Parses Arabic spoken number words/digits (e.g. "دقيقتين" -> 120s, "5 دقايق" -> 300s, "نص ساعه" -> 1800s).
     */
    fun parseDurationSeconds(text: String): Int? {
        val n = ArabicNorm.norm(text)
        if (n.contains("نص ساعه") || n.contains("نصف ساعه")) return 1800
        if (n.contains("ربع ساعه")) return 900
        if (n.contains("ساعتين")) return 7200
        if (n.contains("دقيقتين")) return 120
        if (n.contains("ثانيتين")) return 2
        if (n.contains("دقيقه") && Regex("\\d").find(n) == null) return 60
        if (n.contains("ساعه") && Regex("\\d").find(n) == null) return 3600

        val num = Regex("(\\d+)").find(n)?.groupValues?.get(1)?.toIntOrNull()
            ?: when {
                n.contains("خمس") -> 5
                n.contains("عشر") -> 10
                n.contains("تلات") || n.contains("ثلاث") -> 3
                n.contains("اربع") -> 4
                n.contains("ست") -> 6
                n.contains("سبع") -> 7
                n.contains("تمن") || n.contains("ثمان") -> 8
                n.contains("تسع") -> 9
                n.contains("اتنين") || n.contains("اثنين") -> 2
                n.contains("واحد") -> 1
                else -> return null
            }

        return when {
            n.contains("ساع") || n.contains("hour") || n.contains("hr") -> num * 3600
            n.contains("دقيق") || n.contains("دقايق") || n.contains("min") -> num * 60
            n.contains("ثاني") || n.contains("ثوان") || n.contains("sec") -> num
            else -> num * 60
        }
    }

    /**
     * Parses alarm hour/minute from Egyptian Arabic (e.g. "منبه الساعه 7 الصبح", "منبه 8 ونص بليل").
     */
    fun parseAlarmTime(text: String): Pair<Int, Int>? {
        val n = ArabicNorm.norm(text)
        val nums = Regex("(\\d{1,2})").findAll(n).mapNotNull { it.groupValues[1].toIntOrNull() }.toList()
        if (nums.isEmpty()) return null
        var hour = nums[0].coerceIn(0, 23)
        val minute = when {
            nums.size >= 2 -> nums[1].coerceIn(0, 59)
            n.contains("ونص") || n.contains("ونصف") -> 30
            n.contains("وربع") -> 15
            n.contains("الا ربع") -> {
                hour = if (hour == 0) 23 else hour - 1
                45
            }
            else -> 0
        }
        val isPm = n.contains("بليل") || n.contains("بالليل") || n.contains("مساء") ||
            n.contains("العصر") || n.contains("الظهر") || n.contains("المغرب") || n.contains("pm")
        val isAm = n.contains("الصبح") || n.contains("صباحا") || n.contains("الفجر") || n.contains("am")
        if (isPm && hour in 1..11) hour += 12
        if (isAm && hour == 12) hour = 0
        return hour to minute
    }

    /**
     * Extracts a percentage/volume level from commands like "خلي الصوت 70" or "الصوت على النص".
     */
    fun parsePercent(text: String): Int? {
        val n = ArabicNorm.norm(text)
        Regex("(\\d{1,3})").find(n)?.groupValues?.get(1)?.toIntOrNull()?.let {
            return it.coerceIn(0, 100)
        }
        return when {
            n.contains("اخر") || n.contains("فل") || n.contains("اعلى حاجه") || n.contains("100") || n.contains("max") -> 100
            n.contains("نص") || n.contains("نصف") || n.contains("متوسط") || n.contains("half") -> 50
            n.contains("ربع") -> 25
            n.contains("صفر") || n.contains("اقفل الصوت") -> 0
            else -> null
        }
    }

    /**
     * Extracts repeat count from commands like "اضغط زر الرجوع 30 مره" or "سكرول 5 مرات".
     * Returns Pair(cleanedCommandWithoutMultiplier, repeatCount).
     */
    fun extractRepeatCount(raw: String): Pair<String, Int> {
        val n = ArabicNorm.norm(raw)
        val m = Regex("(?:\\s+(?:عدد\\s+)?(\\d{1,2}|مرتين|تلات مرات|ثلاث مرات|اربع مرات|خمس مرات|عشر مرات)(?:\\s*(?:مره|مرات|times))?)$").find(n)
            ?: return raw to 1
        val token = m.groupValues[1]
        val count = when {
            token.contains("مرتين") -> 2
            token.contains("تلات") || token.contains("ثلاث") -> 3
            token.contains("اربع") -> 4
            token.contains("خمس") -> 5
            token.contains("عشر") -> 10
            else -> token.toIntOrNull() ?: 1
        }.coerceIn(1, 30)
        val stripped = n.removeRange(m.range).trim()
        return stripped to count
    }
}