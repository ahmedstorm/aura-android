package com.aura.assistant.core

import org.json.JSONObject

/**
 * AuraRouter v6.5: 120+ zero-token Egyptian Arabic + MSA + English commands
 * powered by IntentAnalyzer (filler stripping + typo tolerance + duration/alarm/volume parsing).
 */
object AuraRouter {

    private val EXIT_PHRASES = listOf(
        "خلاص", "بس كده", "كفايه", "نام", "ارجع وضع الانتظار", "اقفل الجلسه",
        "ارتاح", "وقف استماع", "done", "sleep aura", "goodbye", "stop listening"
    )
    private val APP_SWITCH_INTENT_REGEX = Regex(
        "(?:افتح|اقفل|اغلق|اخرج|اطلع|شغل تطبيق|شغل برنامج|روح ل|بدل ل|حول ل|ارجع لصفحه|ارجع لبرنامج|open|launch|close|exit|switch to|go to|home|هوم|الرئيسيه)"
    )
    private val OPEN_APP_REGEX = Regex(
        "^(?:افتح|open|launch)\\s+(?:تطبيق|برنامج|app)?\\s*(.+)$"
    )
    private val TAP_CACHED_REGEX = Regex(
        "^(?:دوس|اضغط|انقر|اختار|tap|press|click)\\s+(?:علي|على|زر|ايقونه|ال)?\\s*(.+)$"
    )
    private val DRAW_SHAPE_REGEX = Regex(
        "(?:ارسم|draw)\\s+(?:لي\\s+)?(دايره|دائره|مربع|مثلث|قلب|نجمه|خط|circle|square|triangle|heart|star|line)"
    )
    private val DRAW_PRESET_REGEX = Regex(
        "(?:ارسم|draw)\\s+(?:لي\\s+)?(مدينه|المدينه|مدينة|المدينة|قطه|قط|كلب|كلبه|بيت|منزل|عماير|عماره|مباني|شمس|city|cat|dog|house|buildings|sun)"
    )
    private val CLAUSE_BOUNDARY_REGEX = Regex(
        "\\s+(?:و(?=\\s*[\\u0621-\\u064A])|بعدين|ثم|وبعدين|وبعدها|and|then)\\s+"
    )
    private val NON_APP_WORDS = listOf(
        "تاني", "الرسمه", "الفيديو", "الرساله", "الصوره", "الاعلان",
        "الصفحه", "الاعدادات", "الملف", "الشاشه", "البحث", "المحادثه",
        "الشات", "النافذه", "القائمه", "الخصوصيه", "الزر", "البوست",
        "الدردشه", "دردشه", "ايقونه", "اغنيه", "اغنية", "موسيقي",
        "الواي فاي", "البلوتوث", "الكشاف", "الصوت", "السطوع", "دي", "ده"
    )

    // --- 120+ Intent Phrase Banks (typo-tolerant via IntentAnalyzer!) ---
    private val BACK_PHRASES = listOf(
        "back", "go back", "رجوع", "ارجع", "ورا", "خطوه لورا", "ارجع خطوه",
        "ارجع خطوه للوراء", "ارجع خطوه للخلف", "ارجع للوراء", "ارجع للخلف",
        "ارجع ورا", "رجعني", "رجعني ورا", "اضغط زر الرجوع", "دوس زر الرجوع",
        "دوس رجوع", "اضغط رجوع", "الرجوع"
    )
    private val HOME_PHRASES = listOf(
        "home", "go home", "هوم", "الرئيسيه", "الشاشه الرئيسيه", "روح الرئيسيه",
        "اطلع بره", "اخرج بره", "اخرج للشاشه الرئيسيه", "اقفل البرنامج",
        "اقفل التطبيق", "اخرج من البرنامج", "اخرج من التطبيق", "سيب التطبيق",
        "ارجع للهوم", "قفل البرنامج", "close app", "exit app"
    )
    private val RECENTS_PHRASES = listOf(
        "recents", "recent apps", "التطبيقات المفتوحه", "البرامج المفتوحه",
        "التطبيقات الاخيره", "الريسنتس", "شاشه التطبيقات", "المهام المتعدده"
    )
    private val NOTIF_PHRASES = listOf(
        "notifications", "الاشعارات", "نزل الاشعارات", "افتح الاشعارات",
        "شوف الاشعارات", "وريني الاشعارات", "شريط الاشعارات"
    )
    private val QUICK_SETTINGS_PHRASES = listOf(
        "quick settings", "control center", "مركز التحكم", "الاعدادات السريعه",
        "نزل مركز التحكم", "افتح مركز التحكم", "نزل الشريط"
    )
    private val SCREENSHOT_PHRASES = listOf(
        "screenshot", "take screenshot", "سكرين شوت", "سكرين", "صور الشاشه",
        "لقطه شاشه", "خد لقطه", "خد سكرين", "التقط صوره للشاشه"
    )
    private val LOCK_PHRASES = listOf(
        "lock", "lock screen", "اقفل الشاشه", "اقفل الموبايل", "اقفل التليفون",
        "طفي الشاشه", "اطفي الشاشه", "اقفل الجهاز"
    )
    private val VOL_UP_PHRASES = listOf(
        "vol up", "volume up", "louder", "علي الصوت", "ارفع الصوت", "زود الصوت",
        "كبر الصوت", "الصوت اعلى", "اعلى صوت", "علي", "رفع الصوت"
    )
    private val VOL_DOWN_PHRASES = listOf(
        "vol down", "volume down", "quieter", "وطي الصوت", "نزل الصوت", "قلل الصوت",
        "خفض الصوت", "اخفض الصوت", "وطي", "الصوت اقل", "قصر الصوت"
    )
    private val MUTE_PHRASES = listOf(
        "mute", "كتم", "اكتم الصوت", "اكتم", "صامت", "اعمل صامت", "وقف الصوت"
    )
    private val PLAY_PAUSE_PHRASES = listOf(
        "play", "pause", "ايقاف مؤقت", "وقف الاغنيه", "وقف الفيديو", "كمل تشغيل",
        "كمل الفيديو", "كمل الاغنيه", "شغل الفيديو", "استئناف", "resume", "toggle play"
    )
    private val NEXT_PHRASES = listOf(
        "next", "التالي", "اللي بعده", "اللي بعدها", "عدي", "فوت", "الأغنيه اللي بعدها",
        "الفيديو اللي بعده", "تخطي", "skip track", "next song"
    )
    private val PREV_PHRASES = listOf(
        "previous", "prev", "السابق", "اللي قبله", "اللي قبلها", "الاغنيه اللي قبلها",
        "رجع الاغنيه", "الفيديو السابق", "previous track"
    )
    private val TORCH_ON_PHRASES = listOf(
        "flashlight on", "torch on", "شغل الكشاف", "افتح الكشاف", "ولع الكشاف",
        "نور الكشاف", "الكشاف", "شغل الفلاش", "ولع الفلاش", "نور الفلاش", "شغل النور"
    )
    private val TORCH_OFF_PHRASES = listOf(
        "flashlight off", "torch off", "اقفل الكشاف", "اطفي الكشاف", "طفي الكشاف",
        "اقفل الفلاش", "اطفي الفلاش", "طفي الفلاش", "اطفي النور", "اقفل النور"
    )
    private val SCROLL_DOWN_PHRASES = listOf(
        "scroll", "scroll down", "swipe up", "سكرول", "سكرول تحت", "سكرول لتحت",
        "انزل تحت", "انزل", "نزل", "نزل الشاشه", "اسحب لتحت", "اسحب لفوق", "تحت شويه",
        "كمل لتحت", "مشي لتحت"
    )
    private val SCROLL_UP_PHRASES = listOf(
        "scroll up", "swipe down", "سكرول فوق", "سكرول لفوق", "اطلع فوق", "اطلع",
        "طلع", "طلع الشاشه", "فوق شويه", "ارجع لفوق", "لاعلى الشاشه"
    )
    private val SWIPE_LEFT_PHRASES = listOf(
        "swipe left", "اسحب شمال", "اسحب يسار", "شمال", "يسار", "حرك شمال", "الصفحه التانيه"
    )
    private val SWIPE_RIGHT_PHRASES = listOf(
        "swipe right", "اسحب يمين", "يمين", "حرك يمين", "الصفحه اللي قبلها"
    )
    private val AUTO_SCROLL_PHRASES = listOf(
        "auto scroll", "keep scrolling", "افضل اسكرول", "سكرول لوحدك", "كمل سكرول",
        "افضل انزل", "تمرير تلقائي", "سكرول تلقائي"
    )
    private val STOP_SCROLL_PHRASES = listOf(
        "stop", "stop scrolling", "cancel", "وقف", "وقف سكرول", "وقف التمرير",
        "الغي", "اسكت", "بس وقف"
    )
    private val SEND_PHRASES = listOf(
        "ابعت", "ابعتها", "ابعت الرساله", "ارسال", "ارسل", "ارسل الرساله",
        "دوس ارسال", "اضغط ارسال", "send", "send message"
    )
    private val SETTINGS_ROUTES: List<Pair<String, List<String>>> = listOf(
        "wifi" to listOf("واي فاي", "الواي فاي", "wifi", "الانترنت", "الشبكه", "نت"),
        "bluetooth" to listOf("بلوتوث", "البلوتوث", "bluetooth"),
        "airplane" to listOf("وضع الطيران", "الطيران", "airplane"),
        "display" to listOf("السطوع", "الشاشه", "الاضاءه", "الوضع الليلي", "display", "brightness", "dark mode"),
        "sound" to listOf("اعدادات الصوت", "النغمات", "الاهتزاز", "sound settings"),
        "battery" to listOf("البطاريه", "توفير الطاقه", "الشحن", "battery"),
        "storage" to listOf("المساحه", "التخزين", "الذاكره", "storage"),
        "location" to listOf("الموقع", "gps", "الجي بي اس", "location"),
        "data" to listOf("بيانات الهاتف", "الباقه", "الداتا", "mobile data"),
        "hotspot" to listOf("نقطه الاتصال", "هوت سبوت", "hotspot", "بث النت"),
        "apps" to listOf("التطبيقات", "اداره التطبيقات", "apps"),
        "dnd" to listOf("عدم الازعاج", "dnd"),
        "accessibility" to listOf("امكانيه الوصول", "accessibility"),
        "security" to listOf("الامان", "القفل", "البصمه", "security")
    )

    fun detectDrawPosition(command: String): String {
        val c = ArabicNorm.norm(command)
        return when {
            c.contains("اعلي") || c.contains("اعلى") || c.contains("فوق") || c.contains("قمه") || c.contains("top") -> "top"
            c.contains("اسفل") || c.contains("تحت") || c.contains("قاع") || c.contains("bottom") -> "bottom"
            c.contains("يمين") || c.contains("right") -> "right"
            c.contains("شمال") || c.contains("يسار") || c.contains("left") -> "left"
            else -> "center"
        }
    }

    fun allowAppSwitch(command: String): Boolean {
        val n = IntentAnalyzer.clean(command)
        return APP_SWITCH_INTENT_REGEX.containsMatchIn(n)
    }

    fun matchWakeWord(text: String, wakeWords: List<String>): Pair<Boolean, String> {
        val cleaned = ArabicNorm.norm(text)
        if (cleaned.isEmpty()) return false to ""
        for (wake in wakeWords.map { ArabicNorm.norm(it) }.sortedByDescending { it.length }) {
            if (cleaned == wake) return true to ""
            val prefixRegex = Regex("^${Regex.escape(wake)}[\\s،,.:!-]+(.+)$")
            prefixRegex.find(cleaned)?.let { return true to it.groupValues[1].trim() }
            if (cleaned.split(" ").contains(wake)) {
                val remainder = cleaned.replace(wake, "").trim(' ', '،', ',', '.', ':', '!', '-')
                return true to remainder
            }
        }
        return false to ""
    }

    fun isSessionExit(text: String): Boolean = IntentAnalyzer.matchesAnyPhrase(text, EXIT_PHRASES, 0.85)

    fun extractPureOpenApp(text: String): String? {
        val n = IntentAnalyzer.clean(text)
        if (n.contains(" و") || n.contains(" and ") ||
            n.contains("ابحث") || n.contains("اكتب") ||
            n.contains("search") || n.contains("دوس") ||
            n.contains("اضغط") || n.contains("اختار") ||
            n.contains("اغنيه")
        ) return null
        val target = OPEN_APP_REGEX.find(n)?.groupValues?.get(1)?.trim() ?: return null
        if (target.length < 2) return null
        if (NON_APP_WORDS.any { target == it || target.startsWith("$it ") || target.contains(" $it") }) {
            return null
        }
        return target
    }

    fun extractCachedButtonQuery(text: String): String? {
        val n = IntentAnalyzer.clean(text)
        if (n.contains(" و") || n.contains(" and ")) return null
        return TAP_CACHED_REGEX.find(n)?.groupValues?.get(1)?.trim()?.takeIf { it.length >= 2 }
    }

    fun extractReadyStreamingClause(fullPartial: String, alreadyHandledLen: Int): Pair<String, Int>? {
        if (fullPartial.length <= alreadyHandledLen) return null
        val remaining = fullPartial.substring(alreadyHandledLen).trimStart(' ', '،', ',', 'و')
        val startOffset = fullPartial.length - remaining.length
        if (remaining.length < 5) return null

        val boundary = CLAUSE_BOUNDARY_REGEX.find(remaining) ?: return null
        val clause = remaining.substring(0, boundary.range.first).trim()
        if (clause.length >= 4 && isSafeStreamingClause(clause)) {
            return clause to (startOffset + boundary.range.last)
        }
        return null
    }

    private fun isSafeStreamingClause(clause: String): Boolean {
        val n = IntentAnalyzer.clean(clause)
        if (n.endsWith("ابحث") || n.endsWith("اكتب") || n.endsWith("علي") || n.endsWith("عن") || n.endsWith("في")) {
            return false
        }
        if (extractPureOpenApp(clause) != null) return true
        return n.split(" ").size >= 2
    }

    fun route(command: String): AuraPlan? {
        val rawNorm = ArabicNorm.norm(command)
        val c = IntentAnalyzer.clean(command)
        val pos = detectDrawPosition(rawNorm)

        // 1. Built-in 0-token vector drawings (city, cat, dog, house, buildings, sun) with position support!
        DRAW_PRESET_REGEX.find(c)?.let { m ->
            val preset = when (m.groupValues[1]) {
                "مدينه", "المدينه", "مدينة", "المدينة", "city" -> "city"
                "قطه", "قط", "cat" -> "cat"
                "كلب", "كلبه", "dog" -> "dog"
                "بيت", "منزل", "house" -> "house"
                "عماير", "عماره", "مباني", "buildings" -> "buildings"
                "شمس", "sun" -> "sun"
                else -> "cat"
            }
            return AuraPlan("done", listOf(AuraAction("draw_preset", JSONObject().put("preset", preset).put("pos", pos))))
        }

        // 2. Single-shape 0-token drawing with position support
        DRAW_SHAPE_REGEX.find(c)?.let { m ->
            val shape = when (m.groupValues[1]) {
                "دايره", "دائره", "circle" -> "circle"
                "مربع", "square" -> "square"
                "مثلث", "triangle" -> "triangle"
                "قلب", "heart" -> "heart"
                "نجمه", "star" -> "star"
                else -> "line"
            }
            return AuraPlan("done", listOf(AuraAction("draw_shape", JSONObject().put("shape", shape).put("pos", pos))))
        }

        // 3. Phone calls ("اتصل ب 010...", "كلم 012...")
        Regex("^(?:اتصل|كلم|رن على|call|dial)\\s*(?:ب|على|رقم)?\\s*(\\+?[0-9][0-9\\s-]{5,})$").find(c)?.let { m ->
            val num = m.groupValues[1].replace(" ", "").replace("-", "")
            return AuraPlan("done", listOf(AuraAction("call_number", JSONObject().put("number", num))))
        }

        // 4. Timers ("اعمل تايمر 5 دقايق", "مؤقت دقيقتين", "timer 30 sec")
        if (c.contains("تايمر") || c.contains("مؤقت") || c.contains("timer")) {
            IntentAnalyzer.parseDurationSeconds(c)?.let { secs ->
                return AuraPlan("done", listOf(AuraAction("set_timer", JSONObject().put("seconds", secs).put("label", "Aura"))))
            }
        }

        // 5. Alarms ("اعمل منبه الساعه 7 الصبح", "منبه 8 ونص", "alarm 6")
        if (c.contains("منبه") || c.contains("alarm")) {
            IntentAnalyzer.parseAlarmTime(c)?.let { (hr, min) ->
                return AuraPlan(
                    "done",
                    listOf(AuraAction("set_alarm", JSONObject().put("hour", hr).put("minute", min).put("label", "Aura")))
                )
            }
        }

        // 6. Exact Volume Percentage ("خلي الصوت 60", "الصوت على النص", "الصوت فل")
        if (c.contains("الصوت") || c.contains("صوت") || c.contains("volume")) {
            if (!c.contains("علي") && !c.contains("ارفع") && !c.contains("وطي") && !c.contains("نزل") && !c.contains("قلل") && !c.contains("زود")) {
                IntentAnalyzer.parsePercent(c)?.let { lvl ->
                    return AuraPlan("done", listOf(AuraAction("set_volume", JSONObject().put("level", lvl))))
                }
            }
        }

        // 7. Direct System Settings Intents (Wi-Fi, Bluetooth, Airplane, Battery, Display, Storage, etc.)
        if (c.contains("افتح") || c.contains("اعدادات") || c.contains("اقفل") || c.contains("شغل") || c.contains("اطفي")) {
            for ((page, keywords) in SETTINGS_ROUTES) {
                if (keywords.any { c.contains(ArabicNorm.norm(it)) }) {
                    // Don't intercept pure app names or flashlight
                    if (!c.contains("كشاف") && !c.contains("فلاش") && !c.contains("اعدادات الخصوصيه")) {
                        return AuraPlan("done", listOf(AuraAction("open_settings", JSONObject().put("page", page))))
                    }
                }
            }
        }

        // 8. Typo-tolerant Fast-Path Phrases
        return when {
            IntentAnalyzer.matchesAnyPhrase(command, SEND_PHRASES, 0.85) ->
                AuraPlan("done", listOf(AuraAction("tap_send", JSONObject())))
            IntentAnalyzer.matchesAnyPhrase(command, STOP_SCROLL_PHRASES, 0.82) ->
                AuraPlan("done", listOf(AuraAction("stop_auto_scroll")))
            IntentAnalyzer.matchesAnyPhrase(command, AUTO_SCROLL_PHRASES, 0.78) ->
                AuraPlan("done", listOf(AuraAction("start_auto_scroll", JSONObject().put("direction", "up").put("interval", 2.0))))
            IntentAnalyzer.matchesAnyPhrase(command, HOME_PHRASES, 0.80) || c.startsWith("اقفل ") && (c.contains("وتساب") || c.contains("واتساب") || c.contains("ماسنجر") || c.contains("تيك توك") || c.contains("يوتيوب") || c.contains("انستا") || c.contains("فيس") || c.contains("البرنامج") || c.contains("التطبيق")) ->
                AuraPlan("done", listOf(AuraAction("press_key", JSONObject().put("key_name", "home"))))
            IntentAnalyzer.matchesAnyPhrase(command, BACK_PHRASES, 0.80) ->
                AuraPlan("done", listOf(AuraAction("press_key", JSONObject().put("key_name", "back"))))
            IntentAnalyzer.matchesAnyPhrase(command, RECENTS_PHRASES, 0.78) ->
                AuraPlan("done", listOf(AuraAction("press_key", JSONObject().put("key_name", "recents"))))
            IntentAnalyzer.matchesAnyPhrase(command, NOTIF_PHRASES, 0.78) ->
                AuraPlan("done", listOf(AuraAction("press_key", JSONObject().put("key_name", "notifications"))))
            IntentAnalyzer.matchesAnyPhrase(command, QUICK_SETTINGS_PHRASES, 0.78) ->
                AuraPlan("done", listOf(AuraAction("press_key", JSONObject().put("key_name", "quick_settings"))))
            IntentAnalyzer.matchesAnyPhrase(command, SCREENSHOT_PHRASES, 0.78) ->
                AuraPlan("done", listOf(AuraAction("press_key", JSONObject().put("key_name", "screenshot"))))
            IntentAnalyzer.matchesAnyPhrase(command, LOCK_PHRASES, 0.80) ->
                AuraPlan("done", listOf(AuraAction("press_key", JSONObject().put("key_name", "lock"))))
            IntentAnalyzer.matchesAnyPhrase(command, VOL_UP_PHRASES, 0.80) ->
                AuraPlan("done", listOf(AuraAction("press_key", JSONObject().put("key_name", "vol_up"))))
            IntentAnalyzer.matchesAnyPhrase(command, VOL_DOWN_PHRASES, 0.80) ->
                AuraPlan("done", listOf(AuraAction("press_key", JSONObject().put("key_name", "vol_down"))))
            IntentAnalyzer.matchesAnyPhrase(command, MUTE_PHRASES, 0.82) ->
                AuraPlan("done", listOf(AuraAction("press_key", JSONObject().put("key_name", "vol_mute"))))
            IntentAnalyzer.matchesAnyPhrase(command, PLAY_PAUSE_PHRASES, 0.80) ->
                AuraPlan("done", listOf(AuraAction("press_key", JSONObject().put("key_name", "media_play_pause"))))
            IntentAnalyzer.matchesAnyPhrase(command, NEXT_PHRASES, 0.82) ->
                AuraPlan("done", listOf(AuraAction("press_key", JSONObject().put("key_name", "media_next"))))
            IntentAnalyzer.matchesAnyPhrase(command, PREV_PHRASES, 0.82) ->
                AuraPlan("done", listOf(AuraAction("press_key", JSONObject().put("key_name", "media_prev"))))
            IntentAnalyzer.matchesAnyPhrase(command, TORCH_ON_PHRASES, 0.78) ->
                AuraPlan("done", listOf(AuraAction("set_flashlight", JSONObject().put("enabled", true))))
            IntentAnalyzer.matchesAnyPhrase(command, TORCH_OFF_PHRASES, 0.78) ->
                AuraPlan("done", listOf(AuraAction("set_flashlight", JSONObject().put("enabled", false))))
            IntentAnalyzer.matchesAnyPhrase(command, SCROLL_DOWN_PHRASES, 0.80) ->
                AuraPlan("done", listOf(AuraAction("swipe", JSONObject().put("direction", "up"))))
            IntentAnalyzer.matchesAnyPhrase(command, SCROLL_UP_PHRASES, 0.80) ->
                AuraPlan("done", listOf(AuraAction("swipe", JSONObject().put("direction", "down"))))
            IntentAnalyzer.matchesAnyPhrase(command, SWIPE_LEFT_PHRASES, 0.82) ->
                AuraPlan("done", listOf(AuraAction("swipe", JSONObject().put("direction", "left"))))
            IntentAnalyzer.matchesAnyPhrase(command, SWIPE_RIGHT_PHRASES, 0.82) ->
                AuraPlan("done", listOf(AuraAction("swipe", JSONObject().put("direction", "right"))))
            else -> null
        }
    }
}
