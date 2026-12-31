package com.aura.assistant.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.aura.assistant.core.AppCatalog
import com.aura.assistant.core.AuraLog
import com.aura.assistant.core.AuraUiFilter
import com.aura.assistant.core.UiSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

class AuraAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: AuraAccessibilityService? = null
            private set

        @Volatile var currentPackage: String = ""
            private set

        @Volatile var currentActivity: String = ""
            private set

        fun currentLocation(): String {
            val app = AppCatalog.friendlyName(currentPackage)
            val act = currentActivity.substringAfterLast('.')
            return if (act.isNotEmpty()) "$app ($act)" else app
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        AuraLog.add("Accessibility جاهز (Multi-Window).")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString().orEmpty()
            val cls = event.className?.toString().orEmpty()
            if (pkg.isNotEmpty() && pkg != "com.android.systemui") {
                currentPackage = pkg
                if (cls.isNotEmpty()) currentActivity = cls
                AuraLog.setLocation(currentLocation())
            }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
    }

    /**
     * Multi-window snapshot: checks active window first, then falls back to the
     * richest overlay/popup window (great for ads, dialogs, Close/Skip buttons).
     */
    fun collectVisibleText(maxChars: Int = 1200): String {
        val sb = StringBuilder()
        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || sb.length >= maxChars) return
            if (!node.isVisibleToUser) return
            val t = node.text?.toString()?.trim().orEmpty()
            if (t.length >= 12) {
                sb.append(t).append("\n")
            }
            for (i in 0 until node.childCount) {
                if (sb.length >= maxChars) break
                val child = node.getChild(i)
                walk(child)
                @Suppress("DEPRECATION")
                child?.recycle()
            }
        }
        walk(rootInActiveWindow)
        return sb.toString().trim().take(maxChars)
    }

    fun takeSnapshot(): UiSnapshot {
        val primary = AuraUiFilter.snapshot(rootInActiveWindow)
        if (primary.items.size >= 3) return primary

        var best = primary
        try {
            val winList = windows ?: emptyList()
            for (w in winList.sortedByDescending { it.layer }) {
                val root = w.root ?: continue
                val pkg = root.packageName?.toString().orEmpty()
                if (pkg == "com.android.systemui") continue
                val snap = AuraUiFilter.snapshot(root)
                if (snap.items.size > best.items.size) {
                    best = snap
                    if (pkg.isNotEmpty() && currentPackage.isEmpty()) {
                        currentPackage = pkg
                        AuraLog.setLocation(currentLocation())
                    }
                }
            }
        } catch (_: Exception) {}
        return best
    }

    suspend fun tap(x: Float, y: Float): Boolean =
        performPathGesture(Path().apply { moveTo(x, y) }, durationMs = 55L)

    suspend fun longPress(x: Float, y: Float, durationMs: Long = 650L): Boolean =
        performPathGesture(Path().apply { moveTo(x, y) }, durationMs = durationMs.coerceIn(300L, 4000L))

    suspend fun drag(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 450L): Boolean =
        performPathGesture(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, durationMs = durationMs.coerceIn(100L, 3000L))

    suspend fun drawPath(points: List<Pair<Float, Float>>, durationMs: Long = 650L): Boolean {
        if (points.size < 2) return false
        val path = Path()
        path.moveTo(points[0].first, points[0].second)
        for (i in 1 until points.size) path.lineTo(points[i].first, points[i].second)
        val ok = performPathGesture(path, durationMs = durationMs.coerceIn(120L, 4500L))
        delay(160L)
        return ok
    }

    private fun circlePoints(cx: Float, cy: Float, r: Float, steps: Int = 28): List<Pair<Float, Float>> =
        (0..steps).map { i ->
            val a = (2.0 * PI * i) / steps.toDouble()
            (cx + r * cos(a)).toFloat() to (cy + r * sin(a)).toFloat()
        }

    private fun rectPoints(x1: Float, y1: Float, x2: Float, y2: Float): List<Pair<Float, Float>> =
        listOf(x1 to y1, x2 to y1, x2 to y2, x1 to y2, x1 to y1)

    private fun resolveCanvasCenter(pos: String): Pair<Float, Float> {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        return when (pos.lowercase()) {
            "top" -> (w * 0.50f) to (h * 0.28f)
            "bottom" -> (w * 0.50f) to (h * 0.68f)
            "left" -> (w * 0.28f) to (h * 0.48f)
            "right" -> (w * 0.72f) to (h * 0.48f)
            else -> (w * 0.50f) to (h * 0.48f)
        }
    }

    suspend fun drawPreset(preset: String, pos: String = "center"): Boolean {
        val dm = resources.displayMetrics
        val (cx, cy) = resolveCanvasCenter(pos)
        val r = dm.widthPixels * 0.22f
        var strokesDone = 0

        val strokes: List<List<Pair<Float, Float>>> = when (preset.lowercase()) {
            "city" -> {
                val list = mutableListOf<List<Pair<Float, Float>>>()
                val groundY = cy + r * 0.95f
                // Horizon road & dashed center lane
                list.add(listOf(cx - r * 1.95f to groundY, cx + r * 1.95f to groundY))
                list.add(listOf(cx - r * 1.95f to groundY + r * 0.24f, cx + r * 1.95f to groundY + r * 0.24f))
                for (i in -3..3) {
                    val dx = cx + i * r * 0.50f
                    list.add(listOf(dx - r * 0.14f to groundY + r * 0.12f, dx + r * 0.14f to groundY + r * 0.12f))
                }
                // Skyscraper helper with grid windows
                fun addTower(x1: Float, topY: Float, x2: Float, rows: Int, cols: Int, spire: Boolean = false) {
                    list.add(rectPoints(x1, topY, x2, groundY))
                    val tw = x2 - x1
                    val th = groundY - topY
                    val mx = (x1 + x2) / 2f
                    if (spire) {
                        list.add(listOf(mx to topY, mx to topY - r * 0.34f))
                        list.add(listOf(x1 + tw * 0.2f to topY, x1 + tw * 0.2f to topY - r * 0.12f, x2 - tw * 0.2f to topY - r * 0.12f, x2 - tw * 0.2f to topY))
                    }
                    val cw = tw / (cols + 1f)
                    val rh = th / (rows + 1.4f)
                    for (rr in 0 until rows) {
                        for (cc in 0 until cols) {
                            val wx = x1 + cw * (cc + 0.7f)
                            val wy = topY + rh * (rr + 0.65f)
                            list.add(rectPoints(wx, wy, wx + cw * 0.55f, wy + rh * 0.52f))
                        }
                    }
                }
                // 5 varied skyscrapers
                addTower(cx - r * 1.85f, cy - r * 0.15f, cx - r * 1.25f, rows = 4, cols = 2, spire = false)
                addTower(cx - r * 1.20f, cy - r * 0.90f, cx - r * 0.52f, rows = 5, cols = 2, spire = true)
                addTower(cx - r * 0.46f, cy - r * 1.35f, cx + r * 0.24f, rows = 6, cols = 3, spire = true)
                addTower(cx + r * 0.30f, cy - r * 0.75f, cx + r * 0.98f, rows = 5, cols = 2, spire = false)
                addTower(cx + r * 1.04f, cy - r * 0.28f, cx + r * 1.80f, rows = 4, cols = 2, spire = true)
                // Sun with rays in upper right sky
                val sx = cx + r * 1.38f
                val sy = cy - r * 1.15f
                list.add(circlePoints(sx, sy, r * 0.20f, 16))
                for (i in 0 until 8) {
                    val a = (2.0 * PI * i) / 8.0
                    list.add(listOf(
                        (sx + r * 0.26f * cos(a)).toFloat() to (sy + r * 0.26f * sin(a)).toFloat(),
                        (sx + r * 0.38f * cos(a)).toFloat() to (sy + r * 0.38f * sin(a)).toFloat()
                    ))
                }
                // Clouds + flying birds
                val clx = cx - r * 1.30f
                val cly = cy - r * 1.22f
                list.add(listOf(clx - r * 0.28f to cly, clx - r * 0.12f to cly - r * 0.14f, clx + r * 0.08f to cly - r * 0.10f, clx + r * 0.24f to cly, clx - r * 0.28f to cly))
                list.add(listOf(cx + r * 0.55f to cy - r * 1.30f, cx + r * 0.63f to cy - r * 1.23f, cx + r * 0.71f to cy - r * 1.30f))
                list.add(listOf(cx + r * 0.78f to cy - r * 1.16f, cx + r * 0.85f to cy - r * 1.10f, cx + r * 0.92f to cy - r * 1.16f))
                list
            }
            "cat" -> listOf(
                circlePoints(cx, cy - r * 0.25f, r * 0.72f), // head
                listOf(cx - r * 0.62f to cy - r * 0.70f, cx - r * 0.42f to cy - r * 1.25f, cx - r * 0.14f to cy - r * 0.88f), // left ear
                listOf(cx + r * 0.62f to cy - r * 0.70f, cx + r * 0.42f to cy - r * 1.25f, cx + r * 0.14f to cy - r * 0.88f), // right ear
                circlePoints(cx - r * 0.26f, cy - r * 0.35f, r * 0.10f, 12), // left eye
                circlePoints(cx + r * 0.26f, cy - r * 0.35f, r * 0.10f, 12), // right eye
                listOf(cx - r * 0.08f to cy - r * 0.12f, cx + r * 0.08f to cy - r * 0.12f, cx to cy - r * 0.02f, cx - r * 0.08f to cy - r * 0.12f), // nose
                listOf(cx - r * 0.16f to cy - r * 0.08f, cx - r * 0.90f to cy - r * 0.20f), // whisker L1
                listOf(cx - r * 0.16f to cy, cx - r * 0.90f to cy + r * 0.08f), // whisker L2
                listOf(cx + r * 0.16f to cy - r * 0.08f, cx + r * 0.90f to cy - r * 0.20f), // whisker R1
                listOf(cx + r * 0.16f to cy, cx + r * 0.90f to cy + r * 0.08f), // whisker R2
                circlePoints(cx, cy + r * 0.95f, r * 0.65f) // body
            )
            "dog" -> listOf(
                circlePoints(cx, cy - r * 0.2f, r * 0.72f),
                listOf(cx - r * 0.68f to cy - r * 0.45f, cx - r * 1.05f to cy + r * 0.15f, cx - r * 0.72f to cy + r * 0.25f), // floppy ear L
                listOf(cx + r * 0.68f to cy - r * 0.45f, cx + r * 1.05f to cy + r * 0.15f, cx + r * 0.72f to cy + r * 0.25f), // floppy ear R
                circlePoints(cx - r * 0.25f, cy - r * 0.30f, r * 0.09f, 12),
                circlePoints(cx + r * 0.25f, cy - r * 0.30f, r * 0.09f, 12),
                circlePoints(cx, cy, r * 0.13f, 14), // big nose
                listOf(cx - r * 0.28f to cy + r * 0.24f, cx to cy + r * 0.16f, cx + r * 0.28f to cy + r * 0.24f) // mouth
            )
            "house" -> listOf(
                rectPoints(cx - r, cy - r * 0.1f, cx + r, cy + r * 1.1f), // walls
                listOf(cx - r * 1.15f to cy - r * 0.1f, cx to cy - r * 1.1f, cx + r * 1.15f to cy - r * 0.1f), // roof
                rectPoints(cx - r * 0.25f, cy + r * 0.45f, cx + r * 0.25f, cy + r * 1.1f), // door
                rectPoints(cx - r * 0.75f, cy + r * 0.15f, cx - r * 0.35f, cy + r * 0.55f), // window L
                rectPoints(cx + r * 0.35f, cy + r * 0.15f, cx + r * 0.75f, cy + r * 0.55f)  // window R
            )
            "buildings" -> listOf(
                rectPoints(cx - r * 1.25f, cy - r * 0.3f, cx - r * 0.45f, cy + r * 1.2f),
                rectPoints(cx - r * 0.35f, cy - r * 1.15f, cx + r * 0.45f, cy + r * 1.2f),
                rectPoints(cx + r * 0.55f, cy - r * 0.6f, cx + r * 1.25f, cy + r * 1.2f),
                rectPoints(cx - r * 0.15f, cy - r * 0.85f, cx + r * 0.25f, cy - r * 0.55f),
                rectPoints(cx - r * 0.15f, cy - r * 0.35f, cx + r * 0.25f, cy - r * 0.05f),
                rectPoints(cx - r * 0.15f, cy + r * 0.15f, cx + r * 0.25f, cy + r * 0.45f)
            )
            "sun" -> {
                val list = mutableListOf(circlePoints(cx, cy, r * 0.55f))
                for (i in 0 until 8) {
                    val a = (2.0 * PI * i) / 8.0
                    list.add(
                        listOf(
                            (cx + r * 0.70f * cos(a)).toFloat() to (cy + r * 0.70f * sin(a)).toFloat(),
                            (cx + r * 1.15f * cos(a)).toFloat() to (cy + r * 1.15f * sin(a)).toFloat()
                        )
                    )
                }
                list
            }
            else -> emptyList()
        }

        for (stroke in strokes) {
            if (drawPath(stroke, durationMs = 340L)) strokesDone++
        }
        return strokesDone > 0
    }

    suspend fun drawShape(shape: String, cxIn: Float = 0f, cyIn: Float = 0f, sizeIn: Float = 0f, pos: String = "center"): Boolean {
        val dm = resources.displayMetrics
        val (defX, defY) = resolveCanvasCenter(pos)
        val cx = if (cxIn > 10f) cxIn else defX
        val cy = if (cyIn > 10f) cyIn else defY
        val r = if (sizeIn > 20f) sizeIn else dm.widthPixels * 0.24f

        val pts = mutableListOf<Pair<Float, Float>>()
        when (shape.lowercase()) {
            "circle" -> pts.addAll(circlePoints(cx, cy, r, 36))
            "square" -> pts.addAll(rectPoints(cx - r, cy - r, cx + r, cy + r))
            "triangle" -> {
                pts.add(cx to cy - r)
                pts.add(cx + r to cy + r * 0.85f)
                pts.add(cx - r to cy + r * 0.85f)
                pts.add(cx to cy - r)
            }
            "heart" -> {
                val scale = r / 17f
                for (i in 0..40) {
                    val t = (2.0 * PI * i) / 40.0
                    val hx = 16.0 * sin(t).pow(3)
                    val hy = -(13.0 * cos(t) - 5.0 * cos(2 * t) - 2.0 * cos(3 * t) - cos(4 * t))
                    pts.add((cx + hx * scale).toFloat() to (cy + hy * scale).toFloat())
                }
            }
            "star" -> {
                for (i in 0..10) {
                    val rad = if (i % 2 == 0) r else r * 0.42f
                    val a = -PI / 2.0 + (PI * i / 5.0)
                    pts.add((cx + rad * cos(a)).toFloat() to (cy + rad * sin(a)).toFloat())
                }
            }
            else -> {
                pts.add(cx - r to cy)
                pts.add(cx + r to cy)
            }
        }
        return drawPath(pts, durationMs = 700L)
    }

    suspend fun swipe(direction: String): Boolean {
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val (x1, y1, x2, y2) = when (direction) {
            "up" -> listOf(cx, h * 0.80f, cx, h * 0.22f)
            "down" -> listOf(cx, h * 0.22f, cx, h * 0.80f)
            "left" -> listOf(w * 0.85f, cy, w * 0.15f, cy)
            "right" -> listOf(w * 0.15f, cy, w * 0.85f, cy)
            else -> return false
        }
        return drag(x1, y1, x2, y2, durationMs = 240L)
    }

    private suspend fun performPathGesture(path: Path, durationMs: Long): Boolean =
        suspendCancellableCoroutine { cont ->
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val ok = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gd: GestureDescription?) { if (cont.isActive) cont.resume(true) }
                override fun onCancelled(gd: GestureDescription?) { if (cont.isActive) cont.resume(false) }
            }, null)
            if (!ok && cont.isActive) cont.resume(false)
        }

    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findFirstEditable(root)
        if (target != null) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("aura", text))
            return target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }
        return false
    }

    fun pressEnter(): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findFirstEditable(root)
        if (target != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return false
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable) return node
        for (i in 0 until node.childCount) findFirstEditable(node.getChild(i))?.let { return it }
        return null
    }

    fun performGlobalKey(keyName: String): Boolean = when (keyName) {
        "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
        "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
        "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
        "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        "power_dialog" -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
        "lock" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) else false
        "screenshot" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) else false
        else -> false
    }
}
