package com.aura.assistant.core

import android.content.Context
import android.content.Intent

object AppCatalog {

    val KNOWN_PACKAGES: Map<String, String> = mapOf(
        "youtube music" to "com.google.android.apps.youtube.music",
        "يوتيوب ميوزك" to "com.google.android.apps.youtube.music",
        "يوتيوب موسيقى" to "com.google.android.apps.youtube.music",
        "youtube" to "com.google.android.youtube",
        "يوتيوب" to "com.google.android.youtube",
        "وتساب" to "com.whatsapp",
        "الوتساب" to "com.whatsapp",
        "الواتساب" to "com.whatsapp",
        "جيمناي" to "com.google.android.apps.bard",
        "جميناي" to "com.google.android.apps.bard",
        "جيميناي" to "com.google.android.apps.bard",
        "gemini" to "com.google.android.apps.bard",
        "chatgpt" to "com.openai.chatgpt",
        "شات جي بي تي" to "com.openai.chatgpt",
        "claude" to "com.anthropic.claude",
        "كلود" to "com.anthropic.claude",
        "ادوبي" to "com.adobe.reader",
        "adobe" to "com.adobe.reader",
        "adobe acrobat" to "com.adobe.reader",
        "whatsapp" to "com.whatsapp",
        "واتساب" to "com.whatsapp",
        "واتس" to "com.whatsapp",
        "messenger" to "com.facebook.orca",
        "ماسنجر" to "com.facebook.orca",
        "مسنجر" to "com.facebook.orca",
        "الماسنجر" to "com.facebook.orca",
        "chrome" to "com.android.chrome",
        "كروم" to "com.android.chrome",
        "instagram" to "com.instagram.android",
        "انستجرام" to "com.instagram.android",
        "انستا" to "com.instagram.android",
        "tiktok" to "com.zhiliaoapp.musically",
        "تيك توك" to "com.zhiliaoapp.musically",
        "تيكتوك" to "com.zhiliaoapp.musically",
        "telegram" to "org.telegram.messenger",
        "تيليجرام" to "org.telegram.messenger",
        "تليجرام" to "org.telegram.messenger",
        "facebook" to "com.facebook.katana",
        "فيسبوك" to "com.facebook.katana",
        "فيس" to "com.facebook.katana",
        "maps" to "com.google.android.apps.maps",
        "خرائط" to "com.google.android.apps.maps",
        "gmail" to "com.google.android.gm",
        "جيميل" to "com.google.android.gm",
        "spotify" to "com.spotify.music",
        "سبوتيفاي" to "com.spotify.music",
        "google" to "com.google.android.googlequicksearchbox",
        "جوجل" to "com.google.android.googlequicksearchbox",
        "google play" to "com.android.vending",
        "جوجل بلاي" to "com.android.vending",
        "بلاي ستور" to "com.android.vending",
        "discord" to "com.discord",
        "ديسكورد" to "com.discord",
        "ديسكاردو" to "com.discord",
        "calendar" to "com.google.android.calendar",
        "كالندر" to "com.google.android.calendar",
        "التقويم" to "com.google.android.calendar",
        "play store" to "com.android.vending",
        "متجر" to "com.android.vending",
        "notes" to "com.miui.notes",
        "ملاحظات" to "com.miui.notes",
        "نوتس" to "com.miui.notes",
        "نوته" to "com.miui.notes",
        "settings" to "com.android.settings",
        "اعدادات" to "com.android.settings",
        "camera" to "com.android.camera",
        "كاميرا" to "com.android.camera",
        "gallery" to "com.miui.gallery",
        "معرض" to "com.miui.gallery",
        "calculator" to "com.miui.calculator",
        "حاسبه" to "com.miui.calculator",
        "clock" to "com.android.deskclock",
        "ساعه" to "com.android.deskclock",
        "files" to "com.mi.android.globalFileexplorer",
        "ملفات" to "com.mi.android.globalFileexplorer",
        "weather" to "com.miui.weather2",
        "طقس" to "com.miui.weather2",
        "recorder" to "com.android.soundrecorder",
        "مسجل" to "com.android.soundrecorder",
        "phone" to "com.google.android.dialer",
        "تليفون" to "com.google.android.dialer",
        "messages" to "com.google.android.apps.messaging",
        "رسائل" to "com.google.android.apps.messaging",
        "pubg" to "com.tencent.ig",
        "pubg mobile" to "com.tencent.ig",
        "ببجي" to "com.tencent.ig",
        "ببجي موبايل" to "com.tencent.ig",
        "بابجي" to "com.tencent.ig",
        "sketchbook" to "com.adsk.sketchbook",
        "سكتش بوك" to "com.adsk.sketchbook",
        "سكيتش بوك" to "com.adsk.sketchbook",
        "اسكتش بوك" to "com.adsk.sketchbook",
        "الاسكتش بوك" to "com.adsk.sketchbook"
    )

    private val PACKAGE_TO_ALIAS: Map<String, String> by lazy {
        KNOWN_PACKAGES.entries
            .filter { it.key.all { c -> c.code < 128 } }
            .associate { it.value to it.key }
    }

    fun friendlyName(packageName: String): String {
        PACKAGE_TO_ALIAS[packageName]?.let { return it }
        val lower = packageName.lowercase()
        if ("launcher" in lower || "home" in lower) return "home_screen"
        if (lower.contains("aura")) return "Aura"
        return packageName.substringAfterLast('.').ifEmpty { "unknown" }
    }

    fun resolvePackage(context: Context, nameOrPackage: String, memory: AuraMemory? = null): String? {
        val raw = nameOrPackage.trim()
        val key = ArabicNorm.norm(raw)
        if (key.isEmpty()) return null

        // Direct self-match for Aura
        if (key == "اورا" || key == "aura" || key.contains("برنامج اورا") || key.contains("صفحه اورا")) {
            return context.packageName
        }

        memory?.resolveAppAlias(key)?.let { return it }
        KNOWN_PACKAGES[key]?.let { pkg ->
            if (context.packageManager.getLaunchIntentForPackage(pkg) != null) return pkg
        }

        for ((alias, pkg) in KNOWN_PACKAGES.entries.sortedByDescending { it.key.length }) {
            val na = ArabicNorm.norm(alias)
            if (na.length >= 3 && key.contains(na)) {
                if (context.packageManager.getLaunchIntentForPackage(pkg) != null) return pkg
            }
        }

        if (key.contains('.') && !key.contains(' ')) {
            if (context.packageManager.getLaunchIntentForPackage(raw) != null) return raw
        }

        // Token-based search against installed launcher apps
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = context.packageManager.queryIntentActivities(mainIntent, 0)
        val compactKey = key.replace(" ", "")
        val tokens = key.split(" ").filter { it.length >= 2 }

        for (info in apps) {
            val label = ArabicNorm.norm(info.loadLabel(context.packageManager).toString())
            val pkg = info.activityInfo.packageName
            val pkgLow = pkg.lowercase()
            if (label == key || label.contains(key) || pkgLow.contains(compactKey)) {
                return pkg
            }
            if (key.contains("ببجي") && (label.contains("pubg") || pkgLow.contains("tencent.ig") || pkgLow.contains("pubg"))) {
                return pkg
            }
            if ((key.contains("سكتش") || key.contains("سكيتش")) && (label.contains("sketch") || pkgLow.contains("sketch"))) {
                return pkg
            }
            if (tokens.size >= 2 && tokens.all { label.contains(it) }) {
                return pkg
            }
        }

        // Phonetic Arabic <-> English fallback across all installed launcher apps
        var bestPkg: String? = null
        var bestSim = 0.65
        for (info in apps) {
            val rawLabel = info.loadLabel(context.packageManager).toString()
            val pkg = info.activityInfo.packageName
            val sim = PhoneticMatcher.similarity(key, rawLabel)
            if (sim > bestSim) {
                bestSim = sim
                bestPkg = pkg
            }
        }
        return bestPkg
    }
}
