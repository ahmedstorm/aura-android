package com.aura.assistant.core

object SemanticLexicon {

    val CONCEPTS: Map<String, List<String>> = mapOf(
        "ok" to listOf(
            "اوكي", "اوك", "موافق", "تمام", "حسنا", "نعم", "ايوه", "تاكيد", "تأكيد",
            "متابعه", "استمرار", "موافقه", "اكيد", "ok", "okay", "yes", "confirm",
            "accept", "allow", "done", "agree", "got it", "continue", "sure"
        ),
        "close" to listOf(
            "اقفل", "اغلاق", "اغلق", "الغاء", "تخطي", "ليس الان", "مش مهتم",
            "بعدين", "لاحقا", "لا شكرا", "لا", "علامه الاكس", "الاكس", "اكس",
            "الاعلان", "اعلان", "الرساله", "النافذه", "close", "cancel", "dismiss",
            "skip", "no", "no thanks", "not now", "maybe later", "not interested",
            "close sheet", "×", "✕", "✖", "x"
        ),
        "create" to listOf(
            "انشاء", "جديد", "اضافه", "اضف", "زائد", "علامه الزائد", "بلس", "انشاء ملف",
            "انشاء نقطه", "ملف جديد", "سكتش جديد", "نوته جديده", "ملاحظه جديده",
            "صفحه جديده", "رسمه جديده", "create", "new", "add", "plus", "fab",
            "compose", "add_sketch", "add_sketch_button", "new note", "new sketch",
            "create pdf", "new tab", "+"
        ),
        "search" to listOf(
            "بحث", "ابحث", "دور", "علامه البحث", "ايقونه البحث", "خانه البحث",
            "search", "find", "lookup", "explore", "discover", "query"
        ),
        "send" to listOf(
            "ارسال", "ارسل", "ابعت", "ابعتها", "ارسلها", "send", "send message", "submit"
        ),
        "back" to listOf(
            "رجوع", "ارجع", "للخلف", "للوراء", "ورا", "خطوه", "back", "navigate up", "previous", "←", "<"
        ),
        "more" to listOf(
            "ثلاث نقاط", "التلات نقط", "تلات نقط", "القائمه", "قائمه", "مزيد", "المزيد", "خيارات",
            "more", "more options", "menu", "options", "⋮", "⋯", "..."
        ),
        "inbox" to listOf(
            "الرسائل", "رسائل", "دردشه", "شات", "البريد", "الوارد", "صندوق الوارد",
            "inbox", "messages", "chats", "chat", "dm", "direct"
        ),
        "profile" to listOf(
            "الملف الشخصي", "حسابي", "بروفايل", "صفحتي", "الشخصي", "profile", "me", "account"
        ),
        "friends" to listOf(
            "الاصدقاء", "الفرندز", "الفرنس", "اصدقاء", "friends", "contacts", "following"
        ),
        "home" to listOf("الرئيسيه", "هوم", "home"),
        "start" to listOf("ابدا", "ابدأ", "بدايه", "انطلاق", "start", "begin", "go", "play"),
        "save" to listOf("سيف", "حفظ", "احفظ", "export", "save", "done"),
        "share" to listOf("مشاركه", "شير", "share"),
        "delete" to listOf("حذف", "احذف", "امسح", "مسح", "delete", "remove", "trash"),
        "upload" to listOf("ابلود", "رفع", "ارفع", "نشر", "upload", "post", "publish"),
        "privacy" to listOf("الخصوصيه", "خاص", "لك فقط", "privacy", "only me", "private"),
        "like" to listOf("لايك", "اعجاب", "احببت", "قلب", "like", "love"),
        "comment" to listOf("تعليق", "كومنت", "تعليقات", "comment", "comments"),
        "unsubscribe" to listOf("الغاء الاشتراك", "انسب سكرايب", "unsubscribe", "subscribed"),
        "follow" to listOf("متابعه", "فولو", "اشتراك", "سبسكرايب", "follow", "subscribe"),
        "settings" to listOf("اعدادات", "الاعدادات", "ضبط", "settings", "preferences"),
        "edit" to listOf("تعديل", "عدل", "edit", "modify"),
        "download" to listOf("تحميل", "تنزيل", "download"),
        "refresh" to listOf("تحديث", "اعاده تحميل", "ريفريش", "refresh", "reload"),
        "copy" to listOf("نسخ", "انسخ", "كوبي", "copy"),
        "paste" to listOf("لصق", "الصق", "بيست", "paste"),
        "play" to listOf("بلاي", "تشغيل", "شغل", "ابدا", "play", "watch", "listen", "resume", "continue"),
        "whatsapp" to listOf("وتساب", "واتساب", "واتس", "whatsapp"),
        "sketchbook" to listOf("سكتش بوك", "سكيتش بوك", "سكتش", "sketchbook"),
        "discord" to listOf("ديسكورد", "ديسكاردو", "discord"),
        "calendar" to listOf("كالندر", "التقويم", "calendar")
    )

    fun detectConcepts(query: String): Set<String> {
        val n = ArabicNorm.norm(query)
        val found = mutableSetOf<String>()
        for ((concept, words) in CONCEPTS) {
            for (w in words) {
                val nw = ArabicNorm.norm(w)
                if (nw.length == 1) {
                    if (n == nw || n.split(" ").contains(nw)) { found.add(concept); break }
                } else if (n == nw || n.contains(nw)) {
                    found.add(concept)
                    break
                }
            }
        }
        return found
    }

    fun scoreNode(item: UiNodeItem, rawQuery: String, screenW: Int, screenH: Int): Int {
        val q = IntentAnalyzer.clean(rawQuery)
        val label = ArabicNorm.norm(item.label)
        if (label.isEmpty()) return 0

        var score = 0
        val queryConcepts = detectConcepts(q)

        // Exact & substring match
        if (label == q) score += 130
        else if (label.contains(q) && q.length >= 2) score += 90
        else if (q.contains(label) && label.length >= 2) score += 70

        // Bigram typo-tolerance (e.g. "سكتش" <-> "sketch", "براء" <-> "براءة")
        val sim = IntentAnalyzer.similarity(q, label)
        if (sim >= 0.72) score += (sim * 80).toInt()

        // Cross-script Arabic <-> English phonetic matching (e.g. "ستيت دون اي او" <-> "state.io")
        val phonBonus = PhoneticMatcher.scoreBonus(q, item.label)
        if (phonBonus > 0) score += phonBonus

        // Concept equivalence match
        for (concept in queryConcepts) {
            val synonyms = CONCEPTS[concept].orEmpty()
            for (syn in synonyms) {
                val ns = ArabicNorm.norm(syn)
                if (ns.length == 1) {
                    if (label == ns) { score += 110; break }
                } else if (label == ns) {
                    score += 108; break
                } else if (label.contains(ns)) {
                    score += 78; break
                }
            }
        }

        // Token overlap
        val qTokens = q.split(" ").filter { it.length >= 2 }
        if (qTokens.isNotEmpty()) {
            val matched = qTokens.count { label.contains(it) }
            score += matched * 32
        }

        // --- CRITICAL SAFETY PENALTIES (Fixes real v6.5 bugs!) ---
        // Never tap "Close New tab" when user asked to CREATE a new tab/file/note!
        if (!queryConcepts.contains("close") &&
            (label == "cancel" || label == "الغاء" || label == "لا" || label.startsWith("close ") || label.contains("close new") || label.contains("اغلاق") || label == "dismiss")
        ) {
            score -= 150
        }
        // Never tap "دردشة جديدة" / "New chat" when user asked for a specific person's chat!
        if (!queryConcepts.contains("create") &&
            (label.contains("دردشه جديده") || label.contains("محادثه جديده") || label.contains("new chat"))
        ) {
            score -= 120
        }
        // Never tap "Voice search" when user asked for the search box/icon (unless they said "صوت")!
        if (queryConcepts.contains("search") && !q.contains("صوت") && !q.contains("voice") &&
            (label.contains("voice search") || label.contains("بحث صوتي") || label.contains("microphone"))
        ) {
            score -= 95
        }
        // Never tap channel stat text ("371 thousand subscribers • 1.7K videos") for Subscribe!
        if ((queryConcepts.contains("follow") || queryConcepts.contains("unsubscribe")) &&
            (label.contains("subscribers") || label.contains("views") || label.contains("مشترك") || label.contains("مشاهده") || label.contains("•"))
        ) {
            score -= 90
        }

        // Spatial bias for icon-only FAB / Close buttons
        if (item.isClickable && queryConcepts.contains("create")) {
            val bottomRight = item.x >= (screenW * 0.62) && item.y >= (screenH * 0.70)
            val bottomCenter = item.x in (screenW * 0.35).toInt()..(screenW * 0.65).toInt() && item.y >= (screenH * 0.75)
            if (bottomRight || bottomCenter) score += 28
        }
        if (item.isClickable && queryConcepts.contains("close")) {
            val topCorners = item.y <= (screenH * 0.25) && (item.x >= (screenW * 0.75) || item.x <= (screenW * 0.25))
            if (topCorners && label.length <= 4) score += 25
        }
        if (item.isClickable) score += 16
        if (item.isInput && queryConcepts.contains("search")) score += 24

        return score
    }

    fun findBestNode(items: List<UiNodeItem>, query: String, screenW: Int, screenH: Int, minScore: Int = 50): UiNodeItem? {
        var best: UiNodeItem? = null
        var bestScore = minScore - 1
        for (it in items) {
            val s = scoreNode(it, query, screenW, screenH)
            if (s > bestScore) {
                bestScore = s
                best = it
            }
        }
        return best
    }
}
