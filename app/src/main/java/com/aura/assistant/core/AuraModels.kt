package com.aura.assistant.core

import org.json.JSONObject

data class UiNodeItem(
    val label: String,
    val x: Int,
    val y: Int,
    val isInput: Boolean,
    val isClickable: Boolean
)

data class UiSnapshot(
    val compact: String,
    val items: List<UiNodeItem>,
    val hash: Int
)

data class AuraAction(
    val action: String,
    val args: JSONObject = JSONObject()
)

data class AuraPlan(
    val status: String,
    val actions: List<AuraAction>,
    val source: String = ""
)
