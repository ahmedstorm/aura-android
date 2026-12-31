package com.aura.assistant.core

object ArabicNorm {
    private val DIACRITICS = Regex("[\\u064B-\\u065F\\u0670\\u0640]")
    private val SPACES = Regex("\\s+")

    fun norm(text: String): String =
        text.trim()
            .lowercase()
            .replace(DIACRITICS, "")
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ى', 'ي')
            .replace('ة', 'ه')
            .replace(SPACES, " ")
}
