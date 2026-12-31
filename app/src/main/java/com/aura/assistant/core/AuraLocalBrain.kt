package com.aura.assistant.core

import android.content.Context
import android.net.Uri
import com.aura.assistant.service.AuraAccessibilityService
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * Aura v6.4 Local-First Hybrid Brain:
 * Runs multi-step phone automation locally in 10-50ms with ZERO API calls / ZERO 429 errors:
 *  - Chained commands ("افتح X و/بعدين Y")
 *  - Google Research -> open top N links -> extract text -> paste into Notes
 *  - Smart chat open/switch (presses BACK automatically if inside another chat!)
 *  - In-app Search + optional Play first result
 *  - Direct Arabic message typing & sending (skips creative writing -> Cloud AI)
 *  - Smart Ad/Popup closer across all windows (getWindows())
 *  - Bilingual Fuzzy Button Tap ("اوكي" == "OK", "انشاء ملف" == "+")
 */
class AuraLocalBrain(
    private val context: Context,
    private val executor: AuraExecutor,
    private val memory: AuraMemory
) {
    private val CREATIVE_REGEX = Regex(
        "(?:اشرح|اكتب مقاله|مقال|قصه|شعر|لخص|بالتفصيل|كلمه|كلمتين|فقره|عرف نفسك|طويله|اسلوب|ترجم|اعمل جدول|explain|essay|story|poem|summarize|article|100)"
    )
    private val RESEARCH_NOTES_REGEX = Regex(
        "(?:ابحث|ابحثلي|دور)\\s+(?:لي\\s+)?(?:على|علي|في)?\\s*(?:جوجل|google)\\s+(?:عن\\s+)?(.+?)\\s+(?:و|بعدين|ثم).*(?:نوته|نقطه|لوطه|ملاحظه|ملاحظات|note)"
    )
    private val COUNT_REGEX = Regex("(?:اول|أول)\\s+(\\d+|واحد|اتنين|اثنين|ثلاثه|تلاته|اربعه|خمسه)")
    private val SEND_MSG_REGEX = Regex(
        "^(?:اكتب له|اكتب لها|اكتب|قل له|قل لها|قل|قول له|قول لها|قول|ابعت له|ابعت لها|ابعت|ابعث له|ابعث لها|ابعث)\\s+(?:لي\\s+|له\\s+|لها\\s+)?(?:رساله\\s+)?(?:مضمونها\\s+|قول له\\s+|قول لها\\s+|تقول\\s+|ان\\s+)?(.+)$"
    )
    private val IN_APP_SEARCH_REGEX = Regex(
        "^(?:ابحث|ابحثلي|دور|اكتب في البحث|ابحث عن)\\s+(?:لي\\s+)?(?:عن\\s+|في\\s+)?(.+)$"
    )
    private val OPEN_CHAT_REGEX = Regex(
        "^(?:ادخل|خش|افتح|اختار|روح)\\s+(?:علي|على|ل|عند)?\\s*(?:المحادثه|الدردشه|الشات|شات|محادثه|دردشه)?\\s*(?:مع|بتاع|بتاعت|عند|ايقونه)?\\s*(.+)$"
    )
    private val DISMISS_REGEX = Regex(
        "^(?:اقفل|اقفلي|تخطي|تخطى|اعمل تخطي|الغاء|الغي)\\s*(?:الاعلان|اعلان|الرساله|رساله|النافذه|نافذه|اللي ظاهر.*|علامه الاكس.*)?$"
    )
    private val CHAIN_SPLIT_REGEX = Regex("\\s+(?:بعدها|وبعدها|بعدين|وبعدين|ثم|then|and then|و(?=\\s*(?:اعمل|ابحث|اكتب|دوس|اضغط|ارسم|افتح|اقفل)))\\s+")

    /**
     * Returns true if handled completely locally (0 tokens), false if Cloud AI should handle it.
     */
    suspend fun tryHandle(command: String): Boolean {
        val norm = IntentAnalyzer.clean(command)
        val acc = AuraAccessibilityService.instance ?: return false
        val dm = context.resources.displayMetrics
        val sw = dm.widthPixels
        val sh = dm.heightPixels

        // 0. If the user asks for creative/long writing, send straight to Cloud AI!
        if (CREATIVE_REGEX.containsMatchIn(norm)) return false

        // 1. Multi-step Google Research -> Extract N Links -> Save to Notes (0 tokens!)
        RESEARCH_NOTES_REGEX.find(norm)?.let { m ->
            val topic = m.groupValues[1].trim()
            val count = parseRequestedCount(norm).coerceIn(1, 5)
            AuraLog.add("محلي (0 توكن): بحث جوجل '$topic' ($count روابط) -> نوتة")
            return runGoogleResearchToNotes(topic, count, acc)
        }

        // 2. Chained multi-step commands ("افتح X بعدين Y")
        val parts = CHAIN_SPLIT_REGEX.split(command).map { it.trim() }.filter { it.length >= 2 }
        if (parts.size >= 2) {
            var anyHandled = false
            for (part in parts) {
                if (handleSingleStep(part, acc, sw, sh)) {
                    anyHandled = true
                    delay(450L)
                } else {
                    // Unhandled complex tail -> let Cloud AI finish if needed
                    return false
                }
            }
            return anyHandled
        }

        return handleSingleStep(command, acc, sw, sh)
    }

    private suspend fun handleSingleStep(command: String, acc: AuraAccessibilityService, sw: Int, sh: Int): Boolean {
        val norm = IntentAnalyzer.clean(command)

        // A) Fast-Path (0-token keys, drawing presets/shapes, scroll, flashlight, volume, send)
        AuraRouter.route(command)?.let { plan ->
            executor.execute(plan.actions, allowAppSwitch = true)
            memory.recordZeroTokenSave()
            AuraLog.add("محلي (0 توكن): $command")
            return true
        }

        // B) Pure open app OR bare app name ("يوتيوب ميوزك", "تيك توك", "وتساب")
        val directAppCandidate = AuraRouter.extractPureOpenApp(command) ?: norm
        if (directAppCandidate.length in 3..25 && !directAppCandidate.contains("ابحث") && !directAppCandidate.contains("اكتب")) {
            val isKnown = AppCatalog.KNOWN_PACKAGES.keys.any { ArabicNorm.norm(it) == directAppCandidate }
            if (AuraRouter.extractPureOpenApp(command) != null || isKnown) {
                val pkg = AppCatalog.resolvePackage(context, directAppCandidate, memory)
                if (pkg != null) {
                    executor.launchAppByPackage(pkg)
                    memory.recordZeroTokenSave()
                    AuraLog.add("محلي (0 توكن): فتح $directAppCandidate")
                    return true
                }
            }
        }

        // B2) Positional tap ("افتح الفيديو اللي فوق", "اول فيديو", "اول نتيجه")
        if (Regex("(?:اول فيديو|الفيديو اللي فوق|اول نتيجه|النتيجه الاولى|الفيديو الاول)").containsMatchIn(norm)) {
            val snap = acc.takeSnapshot()
            val candidate = snap.items.firstOrNull {
                it.isClickable && it.y in (sh * 0.22).toInt()..(sh * 0.58).toInt() && it.label.length >= 10
            }
            if (candidate != null) {
                acc.tap(candidate.x.toFloat(), candidate.y.toFloat())
                memory.recordZeroTokenSave()
                AuraLog.add("محلي (0 توكن): فتح أول نتيجة '${candidate.label.take(30)}'")
                return true
            }
        }

        // C) Dismiss ad / popup / dialog ("اقفل الاعلان", "تخطي الاعلان", "اقفل الرساله دي")
        if (DISMISS_REGEX.matches(norm)) {
            val snap = acc.takeSnapshot()
            executor.lastSnapshot = snap
            val closeNode = SemanticLexicon.findBestNode(snap.items, "close", sw, sh, minScore = 60)
            if (closeNode != null) {
                acc.tap(closeNode.x.toFloat(), closeNode.y.toFloat())
                memory.saveButton(AuraAccessibilityService.currentPackage, AuraAccessibilityService.currentActivity, closeNode.label, closeNode.x, closeNode.y)
                memory.recordZeroTokenSave()
                AuraLog.add("محلي (0 توكن): إغلاق '${closeNode.label}' (${closeNode.x},${closeNode.y})")
                return true
            }
            acc.performGlobalKey("back")
            memory.recordZeroTokenSave()
            AuraLog.add("محلي (0 توكن): إغلاق عبر رجوع")
            return true
        }

        // D) Direct chat reply ("اكتب له ...", "قل له ...")
        SEND_MSG_REGEX.find(norm)?.let { m ->
            val rawMsg = m.groupValues[1].trim()
            if (rawMsg.isNotEmpty() && !CREATIVE_REGEX.containsMatchIn(rawMsg)) {
                val dontSend = norm.contains("ما تبعتش") || norm.contains("لا ترسل") || norm.contains("متبعتش")
                val cleanMsg = rawMsg
                    .replace(Regex("(?:بس\\s+)?(?:ما تبعتش|لا ترسل|متبعتش).*"), "")
                    .trim()
                if (cleanMsg.isEmpty()) return false
                val ok = typeAndOptionallySend(acc, sw, sh, cleanMsg, sendAfter = !dontSend)
                if (ok) {
                    memory.recordZeroTokenSave()
                    return true
                }
            }
        }

        // E) In-app Search ("ابحث عن ...", "اكتب في البحث ...")
        IN_APP_SEARCH_REGEX.find(norm)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.length >= 2 && !q.contains("نوته") && !q.contains("جوجل")) {
                val ok = runInAppSearch(acc, sw, sh, q)
                if (ok) {
                    memory.recordZeroTokenSave()
                    AuraLog.add("محلي (0 توكن): بحث '$q'")
                    return true
                }
            }
        }

        // E2) Local Long-Press ("اضغط ضغطه مطوله على X")
        Regex("^(?:اضغط|دوس)?\\s*ضغطه مطوله\\s+(?:على|علي)?\\s*(.+)$").find(norm)?.let { m ->
            val target = m.groupValues[1].trim()
            val snap = acc.takeSnapshot()
            val match = SemanticLexicon.findBestNode(snap.items, target, sw, sh, minScore = 48)
            if (match != null) {
                acc.longPress(match.x.toFloat(), match.y.toFloat(), 750L)
                memory.recordZeroTokenSave()
                AuraLog.add("محلي (0 توكن): ضغطة مطولة '${match.label}'")
                return true
            }
        }

        // F) Semantic Fuzzy Button Tap (+ smart fallback to launch app if user said "اضغط على سكيتش بوك / وتساب")
        AuraRouter.extractCachedButtonQuery(command)?.let { btnQuery ->
            if (executor.tryCachedButtonTap(btnQuery)) return true
            val snap = acc.takeSnapshot()
            executor.lastSnapshot = snap
            val match = SemanticLexicon.findBestNode(snap.items, btnQuery, sw, sh, minScore = 40)
            if (match != null) {
                acc.tap(match.x.toFloat(), match.y.toFloat())
                memory.saveButton(AuraAccessibilityService.currentPackage, AuraAccessibilityService.currentActivity, match.label, match.x, match.y)
                memory.recordZeroTokenSave()
                AuraLog.add("محلي (0 توكن): ضغط ذكي '${match.label}' (${match.x},${match.y})")
                return true
            }
            AppCatalog.resolvePackage(context, btnQuery, memory)?.let { pkg ->
                executor.launchAppByPackage(pkg)
                memory.recordZeroTokenSave()
                AuraLog.add("محلي (0 توكن): فتح '$btnQuery'")
                return true
            }
        }

        // G) Smart Chat / Item Open (with auto-BACK if currently inside another chat!)
        OPEN_CHAT_REGEX.find(norm)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.length >= 2 && !target.contains(" و") && !target.contains("ابحث") && !target.contains("اكتب")) {
                if (tryOpenItemWithAutoBack(acc, sw, sh, target)) {
                    memory.recordZeroTokenSave()
                    return true
                }
            }
        }

        return false
    }

    private suspend fun typeAndOptionallySend(
        acc: AuraAccessibilityService,
        sw: Int,
        sh: Int,
        text: String,
        sendAfter: Boolean
    ): Boolean {
        val snap = acc.takeSnapshot()
        executor.lastSnapshot = snap
        val inputNode = snap.items.firstOrNull { it.isInput }
        if (inputNode != null) {
            acc.tap(inputNode.x.toFloat(), inputNode.y.toFloat())
            delay(180L)
        }
        val typed = acc.typeText(text)
        if (!typed) return false
        AuraLog.add("محلي كتب: $text")
        if (sendAfter) {
            delay(250L)
            val snap2 = acc.takeSnapshot()
            val sendBtn = SemanticLexicon.findBestNode(snap2.items, "send", sw, sh, minScore = 60)
            if (sendBtn != null) {
                acc.tap(sendBtn.x.toFloat(), sendBtn.y.toFloat())
                AuraLog.add("محلي إرسال: (${sendBtn.x},${sendBtn.y})")
            } else {
                acc.pressEnter()
            }
        }
        return true
    }

    private suspend fun runInAppSearch(acc: AuraAccessibilityService, sw: Int, sh: Int, query: String): Boolean {
        var snap = acc.takeSnapshot()
        var input = snap.items.firstOrNull { it.isInput }
        if (input == null) {
            val searchBtn = SemanticLexicon.findBestNode(snap.items, "search", sw, sh, minScore = 58)
                ?: return false
            acc.tap(searchBtn.x.toFloat(), searchBtn.y.toFloat())
            delay(600L)
            snap = acc.takeSnapshot()
            input = snap.items.firstOrNull { it.isInput } ?: return false
        }
        acc.tap(input.x.toFloat(), input.y.toFloat())
        delay(200L)
        if (!acc.typeText(query)) return false
        delay(220L)
        acc.pressEnter()
        return true
    }

    private suspend fun tryOpenItemWithAutoBack(
        acc: AuraAccessibilityService,
        sw: Int,
        sh: Int,
        target: String
    ): Boolean {
        var snap = acc.takeSnapshot()
        var match = SemanticLexicon.findBestNode(snap.items, target, sw, sh, minScore = 45)
        if (match != null) {
            acc.tap(match.x.toFloat(), match.y.toFloat())
            AuraLog.add("محلي (0 توكن): فتح '${match.label}'")
            return true
        }

        // If inside a chat (has input field or Send button), press BACK once and retry!
        val insideDetail = snap.items.any { it.isInput } ||
            SemanticLexicon.findBestNode(snap.items, "send", sw, sh, minScore = 75) != null
        if (insideDetail) {
            AuraLog.add("محلي ذكي: خروج من الدردشة الحالية للبحث عن '$target'")
            acc.performGlobalKey("back")
            delay(700L)
            snap = acc.takeSnapshot()
            match = SemanticLexicon.findBestNode(snap.items, target, sw, sh, minScore = 55)
            if (match != null) {
                acc.tap(match.x.toFloat(), match.y.toFloat())
                AuraLog.add("محلي (0 توكن): فتح '${match.label}' بعد الرجوع")
                return true
            }
        }
        return false
    }

    private suspend fun runGoogleResearchToNotes(topic: String, maxLinks: Int, acc: AuraAccessibilityService): Boolean {
        val url = "https://www.google.com/search?q=" + Uri.encode(topic)
        executor.execute(listOf(AuraAction("open_url", JSONObject().put("url", url))), allowAppSwitch = true)
        delay(2400L)

        val collected = StringBuilder("بحث: $topic\n\n")
        val snap = acc.takeSnapshot()
        val candidates = snap.items
            .filter { it.isClickable && it.label.length in 14..120 && !it.label.contains("Google") }
            .take(maxLinks)

        if (candidates.isEmpty()) {
            val fallbackText = acc.collectVisibleText(maxChars = 1500)
            collected.append(fallbackText)
        } else {
            for ((idx, item) in candidates.withIndex()) {
                acc.tap(item.x.toFloat(), item.y.toFloat())
                delay(2000L)
                val pageText = acc.collectVisibleText(maxChars = 900)
                collected.append("${idx + 1}) ${item.label}\n$pageText\n\n")
                acc.performGlobalKey("back")
                delay(1100L)
            }
        }

        // Open Notes app & paste collected research!
        val notesPkg = AppCatalog.resolvePackage(context, "notes", memory) ?: "com.miui.notes"
        executor.launchAppByPackage(notesPkg)
        delay(1200L)
        val dm = context.resources.displayMetrics
        val noteSnap = acc.takeSnapshot()
        val createBtn = SemanticLexicon.findBestNode(noteSnap.items, "create", dm.widthPixels, dm.heightPixels, minScore = 52)
        if (createBtn != null) {
            acc.tap(createBtn.x.toFloat(), createBtn.y.toFloat())
            delay(700L)
        }
        val typed = acc.typeText(collected.toString().trim())
        AuraLog.add(if (typed) "محلي (0 توكن): تم حفظ البحث في الملاحظات!" else "محلي: فشل اللصق في الملاحظات")
        memory.recordZeroTokenSave()
        return typed
    }

    private fun parseRequestedCount(norm: String): Int {
        val m = COUNT_REGEX.find(norm)?.groupValues?.get(1) ?: return 3
        return when (m) {
            "واحد" -> 1
            "اتنين", "اثنين" -> 2
            "ثلاثه", "تلاته" -> 3
            "اربعه" -> 4
            "خمسه" -> 5
            else -> m.toIntOrNull() ?: 3
        }
    }
}
