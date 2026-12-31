package com.aura.assistant.core

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

object AuraUiFilter {

    private const val MAX_ELEMENTS = 75
    private const val MAX_TEXT_LEN = 42
    private val MULTI_SPACE = Regex("\\s+")

    fun snapshot(root: AccessibilityNodeInfo?): UiSnapshot {
        if (root == null) return UiSnapshot("[]", emptyList(), 0)

        val outText = mutableListOf<String>()
        val items = mutableListOf<UiNodeItem>()
        val seen = mutableSetOf<String>()
        val rect = Rect()

        fun traverse(node: AccessibilityNodeInfo?) {
            if (node == null || items.size >= MAX_ELEMENTS) return
            if (!node.isVisibleToUser) return

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val hint = node.hintText?.toString()?.trim().orEmpty()
            val className = node.className?.toString().orEmpty()
            val resId = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
            val isClickable = node.isClickable
            val isInput = node.isEditable ||
                className.contains("EditText") ||
                className.contains("AutoCompleteTextView")
            val isFocused = node.isFocused
            val isSelected = node.isSelected

            val labelRaw = when {
                text.isNotEmpty() -> text
                desc.isNotEmpty() -> desc
                isInput && hint.isNotEmpty() -> hint
                isInput -> resId.ifEmpty { "input" }
                isClickable && resId.isNotEmpty() -> resId
                else -> ""
            }

            if (labelRaw.isNotEmpty() && (isClickable || isInput || text.isNotEmpty() || desc.isNotEmpty())) {
                node.getBoundsInScreen(rect)
                if (rect.width() > 6 && rect.height() > 6) {
                    val cx = rect.centerX()
                    val cy = rect.centerY()
                    val clean = labelRaw.replace(MULTI_SPACE, " ").trim()
                    val short = if (clean.length > MAX_TEXT_LEN) clean.take(MAX_TEXT_LEN - 1) + "…" else clean
                    val key = "${short.lowercase()}@$cx,$cy"
                    if (seen.add(key)) {
                        val tags = buildString {
                            if (isInput) append("in")
                            else if (isClickable) append("btn")
                            else append("txt")
                            if (isFocused) append(",foc")
                            if (isSelected) append(",sel")
                        }
                        items.add(UiNodeItem(short, cx, cy, isInput, isClickable))
                        outText.add("${items.size}[$tags] \"$short\" @$cx,$cy")
                    }
                }
            }

            for (i in 0 until node.childCount) {
                if (items.size >= MAX_ELEMENTS) break
                val child = node.getChild(i)
                traverse(child)
                @Suppress("DEPRECATION")
                child?.recycle()
            }
        }

        traverse(root)
        val compact = outText.joinToString(" | ")
        return UiSnapshot(compact, items, compact.hashCode())
    }

    fun findNearestItem(items: List<UiNodeItem>, x: Int, y: Int, maxDistPx: Int = 95): UiNodeItem? {
        var best: UiNodeItem? = null
        var bestDist = maxDistPx * maxDistPx
        for (item in items) {
            val dx = item.x - x
            val dy = item.y - y
            val d2 = dx * dx + dy * dy
            if (d2 <= bestDist) {
                bestDist = d2
                best = item
            }
        }
        return best
    }
}
