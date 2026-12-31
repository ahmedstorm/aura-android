package com.aura.assistant.core

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.view.KeyEvent
import com.aura.assistant.service.AuraAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class ExecResult(
    val done: List<String>,
    val shouldVerifyScreen: Boolean = false,
    val needsUiFollowup: Boolean = false,
    val snapshot: UiSnapshot? = null
)

class AuraExecutor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val memory: AuraMemory
) {
    private var scrollJob: Job? = null
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    var lastSnapshot: UiSnapshot? = null

    fun isAutoScrolling(): Boolean = scrollJob?.isActive == true

    fun stopAutoScroll(quiet: Boolean = false) {
        if (scrollJob?.isActive == true) {
            scrollJob?.cancel()
            scrollJob = null
            if (!quiet) AuraLog.add("Auto-scroll OFF")
        }
    }

    fun startAutoScroll(direction: String = "up", intervalSec: Double = 2.0) {
        stopAutoScroll(quiet = true)
        val ms = (intervalSec.coerceAtLeast(0.55) * 1000).toLong()
        scrollJob = scope.launch(Dispatchers.Main) {
            while (isActive) {
                AuraAccessibilityService.instance?.swipe(direction)
                delay(ms)
            }
        }
    }

    suspend fun launchAppByPackage(pkg: String): Boolean {
        val pm = context.packageManager
        val baseIntent = pm.getLaunchIntentForPackage(pkg) ?: return false
        baseIntent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or Intent.FLAG_ACTIVITY_CLEAR_TOP
        )
        val acc = AuraAccessibilityService.instance

        // Stage 1: Direct start via AccessibilityService context
        try { (acc ?: context).startActivity(baseIntent) } catch (_: Exception) {}
        delay(650)
        if (AuraAccessibilityService.currentPackage == pkg) return true

        // Stage 2: Android 14+ PendingIntent BAL-allowed launch
        try {
            val pi = PendingIntent.getActivity(
                acc ?: context, pkg.hashCode(), baseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val opts = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                pi.send(opts.toBundle())
            } else pi.send()
        } catch (_: Exception) {}
        delay(700)
        if (AuraAccessibilityService.currentPackage == pkg) return true

        // Stage 3: Guaranteed HyperOS background fallback — go Home & tap the app icon directly!
        val appLabel = try {
            val ai = pm.getApplicationInfo(pkg, 0)
            pm.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            AppCatalog.friendlyName(pkg)
        }
        val openedByTap = findAndOpenAppInDrawer(appLabel)
        if (openedByTap) return true
        return AuraAccessibilityService.currentPackage == pkg
    }

    suspend fun findAndOpenAppInDrawer(spokenName: String): Boolean {
        val acc = AuraAccessibilityService.instance ?: return false
        val targetNorm = ArabicNorm.norm(spokenName)
        if (targetNorm.length < 2) return false

        AuraLog.add("بحث في درج التطبيقات: $spokenName")
        val beforePkg = AuraAccessibilityService.currentPackage
        acc.performGlobalKey("home")
        delay(450)
        val homePkg = AuraAccessibilityService.currentPackage
        acc.swipe("up")
        delay(500)

        var lastHash = 0
        for (page in 0..7) {
            val snap = acc.takeSnapshot()
            val match = snap.items.firstOrNull {
                val l = ArabicNorm.norm(it.label)
                l == targetNorm || (l.length >= 2 && (l.contains(targetNorm) || targetNorm.contains(l)))
            } ?: snap.items
                .filter { it.label.length >= 2 }
                .maxByOrNull { PhoneticMatcher.scoreBonus(targetNorm, it.label) }
                ?.takeIf { PhoneticMatcher.scoreBonus(targetNorm, it.label) >= 58 }
            if (match != null) {
                acc.tap(match.x.toFloat(), match.y.toFloat())
                delay(850)
                val opened = AuraAccessibilityService.currentPackage
                if (opened.isNotEmpty() && opened != homePkg && opened != beforePkg) {
                    memory.saveAppAlias(spokenName, opened)
                }
                return true
            }
            if (snap.hash == lastHash) return false
            lastHash = snap.hash
            acc.swipe("up")
            delay(450)
        }
        return false
    }

    suspend fun tryCachedButtonTap(query: String): Boolean {
        val acc = AuraAccessibilityService.instance ?: return false
        val pkg = AuraAccessibilityService.currentPackage
        val act = AuraAccessibilityService.currentActivity
        val cached = memory.findButton(pkg, act, query) ?: return false

        val before = acc.takeSnapshot().hash
        AuraLog.add("زر محفوظ (0 توكن): ${cached.label}")
        acc.tap(cached.x.toFloat(), cached.y.toFloat())
        delay(550)
        if (acc.takeSnapshot().hash != before) {
            memory.saveButton(pkg, act, cached.label, cached.x, cached.y)
            memory.recordZeroTokenSave()
            return true
        }
        memory.forgetButton(pkg, act, cached.label)
        return false
    }

    suspend fun execute(actions: List<AuraAction>, allowAppSwitch: Boolean = true): ExecResult {
        val done = mutableListOf<String>()
        val acc = AuraAccessibilityService.instance
        var shouldVerify = false

        for (step in actions) {
            val a = step.action
            val args = step.args
            when (a) {
                "stop_auto_scroll" -> { stopAutoScroll(); done.add("stop_auto_scroll") }
                "start_auto_scroll" -> {
                    startAutoScroll(args.optString("direction", "up"), args.optDouble("interval", 2.0))
                    done.add("start_auto_scroll")
                }
                "open_app" -> {
                    // HARD GUARD: prevents exiting YouTube Music / current app when user didn't ask to switch!
                    if (!allowAppSwitch) {
                        AuraLog.add("حماية: منع الخروج من التطبيق الحالي")
                        continue
                    }
                    stopAutoScroll(quiet = true)
                    val name = args.optString("package_or_name")
                    val pkg = AppCatalog.resolvePackage(context, name, memory)
                    if (pkg != null) {
                        val ok = launchAppByPackage(pkg)
                        done.add(if (ok) "open_app_OK($name)" else "open_app_WAIT($name)")
                        shouldVerify = true
                    } else {
                        val found = findAndOpenAppInDrawer(name)
                        done.add(if (found) "open_app_DRAWER($name)" else "open_app_MISSING($name)")
                        shouldVerify = found
                    }
                }
                "open_settings" -> {
                    val page = args.optString("page", "main")
                    val actionStr = when (page) {
                        "wifi" -> android.provider.Settings.ACTION_WIFI_SETTINGS
                        "bluetooth" -> android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
                        "airplane" -> android.provider.Settings.ACTION_AIRPLANE_MODE_SETTINGS
                        "display" -> android.provider.Settings.ACTION_DISPLAY_SETTINGS
                        "sound" -> android.provider.Settings.ACTION_SOUND_SETTINGS
                        "battery" -> android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS
                        "storage" -> android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS
                        "location" -> android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS
                        "data" -> android.provider.Settings.ACTION_DATA_ROAMING_SETTINGS
                        "hotspot" -> android.provider.Settings.ACTION_WIRELESS_SETTINGS
                        "apps" -> android.provider.Settings.ACTION_APPLICATION_SETTINGS
                        "dnd" -> android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS
                        "accessibility" -> android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS
                        "security" -> android.provider.Settings.ACTION_SECURITY_SETTINGS
                        else -> android.provider.Settings.ACTION_SETTINGS
                    }
                    try {
                        val i = Intent(actionStr).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        (acc ?: context).startActivity(i)
                        AuraLog.add("إعدادات: $page")
                        done.add("open_settings($page)")
                    } catch (e: Exception) {
                        AuraLog.add("فشل فتح إعدادات $page")
                        done.add("open_settings_FAIL($page)")
                    }
                }
                "tap_send" -> {
                    if (acc == null) {
                        done.add("tap_send_FAIL_NO_ACCESSIBILITY")
                        continue
                    }
                    val pkg = AuraAccessibilityService.currentPackage
                    val act = AuraAccessibilityService.currentActivity
                    val snap = acc.takeSnapshot()
                    lastSnapshot = snap
                    val sendNode = snap.items.firstOrNull {
                        val l = ArabicNorm.norm(it.label)
                        l == "send" || l == "send message" || l == "ارسال" || l == "إرسال"
                    }
                    if (sendNode != null) {
                        acc.tap(sendNode.x.toFloat(), sendNode.y.toFloat())
                        memory.saveButton(pkg, act, sendNode.label, sendNode.x, sendNode.y)
                        AuraLog.add("إرسال (0 توكن): (${sendNode.x},${sendNode.y})")
                        done.add("tap_send_OK")
                    } else if (tryCachedButtonTap("send") || tryCachedButtonTap("ارسال")) {
                        done.add("tap_send_CACHED")
                    } else {
                        done.add("tap_send_MISS")
                    }
                }
                "tap" -> {
                    if (acc == null) {
                        AuraLog.add("تنبيه: خدمة التحكم (Accessibility) غير متصلة!")
                        done.add("tap_FAIL_NO_ACCESSIBILITY")
                        continue
                    }
                    stopAutoScroll(quiet = true)
                    val x = (if (args.has("x")) args.optDouble("x") else args.optDouble("cx", 0.0)).toInt()
                    val y = (if (args.has("y")) args.optDouble("y") else args.optDouble("cy", 0.0)).toInt()
                    if (x < 5 && y < 5) {
                        AuraLog.add("تجاهل ضغطة غير صالحة ($x,$y)")
                        done.add("tap_FAIL_INVALID_COORDS($x,$y)")
                        shouldVerify = true
                        continue
                    }
                    val explicitLabel = args.optString("label", "").trim()
                    val pkg = AuraAccessibilityService.currentPackage
                    val act = AuraAccessibilityService.currentActivity
                    acc.tap(x.toFloat(), y.toFloat())
                    val learned = explicitLabel.ifEmpty {
                        lastSnapshot?.let { AuraUiFilter.findNearestItem(it.items, x, y)?.label }.orEmpty()
                    }
                    if (learned.isNotEmpty() && pkg.isNotEmpty()) memory.saveButton(pkg, act, learned, x, y)
                    AuraLog.add("ضغط ($x,$y) $learned")
                    done.add("tap($x,$y)")
                    shouldVerify = true
                }
                "long_press" -> {
                    stopAutoScroll(quiet = true)
                    acc?.longPress(
                        args.optDouble("x").toFloat(),
                        args.optDouble("y").toFloat(),
                        args.optLong("duration_ms", 650L)
                    )
                    done.add("long_press")
                    shouldVerify = true
                }
                "drag" -> {
                    stopAutoScroll(quiet = true)
                    acc?.drag(
                        args.optDouble("x1").toFloat(),
                        args.optDouble("y1").toFloat(),
                        args.optDouble("x2").toFloat(),
                        args.optDouble("y2").toFloat(),
                        args.optLong("duration_ms", 450L)
                    )
                    done.add("drag")
                }
                "draw_preset" -> {
                    if (acc == null) {
                        AuraLog.add("تنبيه: خدمة التحكم (Accessibility) غير متصلة!")
                        done.add("draw_FAIL_NO_ACCESSIBILITY")
                        continue
                    }
                    val preset = args.optString("preset", "cat")
                    val pos = args.optString("pos", "center")
                    val ok = acc.drawPreset(preset, pos)
                    AuraLog.add(if (ok) "رسم جاهز (0 توكن): $preset [$pos]" else "فشل رسم: $preset")
                    done.add(if (ok) "draw_preset_OK($preset)" else "draw_preset_FAIL($preset)")
                }
                "draw_path" -> {
                    if (acc == null) {
                        AuraLog.add("تنبيه: خدمة التحكم (Accessibility) غير متصلة!")
                        done.add("draw_FAIL_NO_ACCESSIBILITY")
                        continue
                    }
                    val arr = args.optJSONArray("points")
                    val pts = mutableListOf<Pair<Float, Float>>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val itemArr = arr.optJSONArray(i)
                            if (itemArr != null && itemArr.length() >= 2) {
                                pts.add(itemArr.optDouble(0).toFloat() to itemArr.optDouble(1).toFloat())
                                continue
                            }
                            val itemObj = arr.optJSONObject(i)
                            if (itemObj != null && itemObj.has("x") && itemObj.has("y")) {
                                pts.add(itemObj.optDouble("x").toFloat() to itemObj.optDouble("y").toFloat())
                            }
                        }
                    }
                    if (pts.size >= 2) {
                        val ok = acc.drawPath(pts, args.optLong("duration_ms", 500L))
                        AuraLog.add(if (ok) "رسم مسار (${pts.size} نقطة)" else "إلغاء مسار")
                        done.add(if (ok) "draw_path_OK(${pts.size})" else "draw_path_FAIL")
                    } else {
                        AuraLog.add("تجاهل draw_path: نقاط غير صالحة")
                        done.add("draw_path_FAIL_POINTS")
                    }
                }
                "draw_shape" -> {
                    val shape = args.optString("shape", "circle")
                    acc?.drawShape(
                        shape,
                        args.optDouble("cx", 0.0).toFloat(),
                        args.optDouble("cy", 0.0).toFloat(),
                        args.optDouble("size", 0.0).toFloat(),
                        args.optString("pos", "center")
                    )
                    AuraLog.add("رسم شكل: $shape")
                    done.add("draw_shape($shape)")
                }
                "swipe" -> {
                    stopAutoScroll(quiet = true)
                    acc?.swipe(args.optString("direction", "up"))
                    done.add("swipe")
                }
                "type_text" -> {
                    val txt = args.optString("text")
                    val ok = acc?.typeText(txt) == true
                    AuraLog.add(if (ok) "كتب: $txt" else "فشلت الكتابة")
                    done.add(if (ok) "type_text_OK" else "type_text_FAIL")
                }
                "press_key" -> {
                    val key = args.optString("key_name")
                    if (key == "home" && !allowAppSwitch) {
                        AuraLog.add("حماية: منع العودة للهوم")
                        continue
                    }
                    stopAutoScroll(quiet = true)
                    when (key) {
                        "vol_up" -> audio.adjustVolume(AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                        "vol_down" -> audio.adjustVolume(AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                        "vol_mute" -> audio.adjustVolume(AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                        "media_play_pause" -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                        "media_next" -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                        "media_prev" -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                        "enter" -> {
                            if (acc?.pressEnter() != true) dispatchMediaKey(KeyEvent.KEYCODE_ENTER)
                            shouldVerify = true
                        }
                        else -> acc?.performGlobalKey(key)
                    }
                    done.add("press_key($key)")
                }
                "set_volume" -> {
                    val pct = args.optInt("level", 50).coerceIn(0, 100)
                    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, (max * pct) / 100, AudioManager.FLAG_SHOW_UI)
                    done.add("set_volume")
                }
                "set_flashlight" -> {
                    toggleFlashlight(args.optBoolean("enabled", false))
                    done.add("set_flashlight")
                }
                "set_alarm" -> {
                    (acc ?: context).startActivity(
                        Intent(AlarmClock.ACTION_SET_ALARM).apply {
                            putExtra(AlarmClock.EXTRA_HOUR, args.optInt("hour", 7))
                            putExtra(AlarmClock.EXTRA_MINUTES, args.optInt("minute", 0))
                            putExtra(AlarmClock.EXTRA_MESSAGE, args.optString("label", "Aura"))
                            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                    done.add("set_alarm")
                }
                "set_timer" -> {
                    (acc ?: context).startActivity(
                        Intent(AlarmClock.ACTION_SET_TIMER).apply {
                            putExtra(AlarmClock.EXTRA_LENGTH, args.optInt("seconds", 60))
                            putExtra(AlarmClock.EXTRA_MESSAGE, args.optString("label", "Aura"))
                            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                    done.add("set_timer")
                }
                "open_url" -> {
                    val url = args.optString("url")
                    if (url.isNotBlank()) {
                        (acc ?: context).startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        done.add("open_url")
                    }
                }
                "call_number" -> {
                    val num = args.optString("number")
                    if (num.isNotBlank()) {
                        (acc ?: context).startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$num")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        done.add("call_number")
                    }
                }
                "copy_clipboard" -> {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("aura", args.optString("text")))
                    done.add("copy_clipboard")
                }
                "sleep" -> {
                    delay((args.optDouble("seconds", 0.5).coerceIn(0.1, 6.0) * 1000).toLong())
                    done.add("sleep")
                }
                "dump_screen" -> {
                    val snap = acc?.takeSnapshot() ?: UiSnapshot("[]", emptyList(), 0)
                    lastSnapshot = snap
                    done.add("dump_screen")
                    return ExecResult(done, shouldVerifyScreen = true, needsUiFollowup = true, snapshot = snap)
                }
            }
        }
        return ExecResult(done, shouldVerifyScreen = shouldVerify)
    }

    private fun toggleFlashlight(enabled: Boolean) {
        try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            cm.cameraIdList.firstOrNull()?.let { cm.setTorchMode(it, enabled) }
        } catch (_: Exception) {}
    }

    private fun dispatchMediaKey(keyCode: Int) {
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }
}
