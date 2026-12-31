package com.aura.assistant.core

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

data class CachedButton(val label: String, val x: Int, val y: Int, val hits: Int)

class AuraMemory(context: Context) {

    companion object {
        @Volatile private var singleton: AuraMemory? = null
        fun get(context: Context): AuraMemory =
            singleton ?: synchronized(this) {
                singleton ?: AuraMemory(context.applicationContext).also { singleton = it }
            }
    }


    private val prefs: SharedPreferences =
        context.getSharedPreferences("aura_memory_v5", Context.MODE_PRIVATE)

    private val buttonsRoot: JSONObject = loadJson("buttons_json")
    private val appsRoot: JSONObject = loadJson("apps_json")
    private val macrosRoot: JSONObject = loadJson("macros_json")

    private val _buttonCount = MutableStateFlow(countAllButtons())
    val buttonCount: StateFlow<Int> = _buttonCount

    private val _appCount = MutableStateFlow(appsRoot.length())
    val appCount: StateFlow<Int> = _appCount

    private val _macroCount = MutableStateFlow(macrosRoot.length())
    val macroCount: StateFlow<Int> = _macroCount

    private val _savedCalls = MutableStateFlow(prefs.getInt("saved_calls", 0))
    val savedCalls: StateFlow<Int> = _savedCalls

    private fun loadJson(key: String): JSONObject = try {
        JSONObject(prefs.getString(key, "{}") ?: "{}")
    } catch (_: Exception) {
        JSONObject()
    }

    private fun pageKey(pkg: String, activity: String): String =
        "$pkg|${activity.substringAfterLast('.').ifEmpty { "main" }}"

    private fun countAllButtons(): Int {
        var total = 0
        val keys = buttonsRoot.keys()
        while (keys.hasNext()) total += buttonsRoot.optJSONObject(keys.next())?.length() ?: 0
        return total
    }

    @Synchronized
    fun recordZeroTokenSave() {
        val next = _savedCalls.value + 1
        _savedCalls.value = next
        prefs.edit().putInt("saved_calls", next).apply()
    }

    // ---------------- Button Memory ----------------
    @Synchronized
    fun saveButton(pkg: String, activity: String, label: String, x: Int, y: Int) {
        if (pkg.isBlank() || label.isBlank() || x <= 0 || y <= 0) return
        val pk = pageKey(pkg, activity)
        val normLabel = ArabicNorm.norm(label).take(36)
        if (normLabel.length < 2) return
        val pageObj = buttonsRoot.optJSONObject(pk) ?: JSONObject()
        val hits = (pageObj.optJSONObject(normLabel)?.optInt("hits", 0) ?: 0) + 1
        pageObj.put(normLabel, JSONObject().put("x", x).put("y", y).put("hits", hits))
        buttonsRoot.put(pk, pageObj)
        prefs.edit().putString("buttons_json", buttonsRoot.toString()).apply()
        _buttonCount.value = countAllButtons()
    }

    @Synchronized
    fun findButton(pkg: String, activity: String, query: String): CachedButton? {
        val pageObj = buttonsRoot.optJSONObject(pageKey(pkg, activity)) ?: return null
        val q = ArabicNorm.norm(query)
        pageObj.optJSONObject(q)?.let {
            return CachedButton(q, it.optInt("x"), it.optInt("y"), it.optInt("hits"))
        }
        val keys = pageObj.keys()
        var best: CachedButton? = null
        while (keys.hasNext()) {
            val k = keys.next()
            if (k.contains(q) || q.contains(k)) {
                val o = pageObj.optJSONObject(k) ?: continue
                val c = CachedButton(k, o.optInt("x"), o.optInt("y"), o.optInt("hits"))
                if (best == null || c.hits > best.hits) best = c
            }
        }
        return best
    }

    @Synchronized
    fun forgetButton(pkg: String, activity: String, label: String) {
        val pk = pageKey(pkg, activity)
        val pageObj = buttonsRoot.optJSONObject(pk) ?: return
        if (pageObj.remove(ArabicNorm.norm(label)) != null) {
            buttonsRoot.put(pk, pageObj)
            prefs.edit().putString("buttons_json", buttonsRoot.toString()).apply()
            _buttonCount.value = countAllButtons()
        }
    }

    @Synchronized
    fun formatPageMemory(pkg: String, activity: String, limit: Int = 8): String {
        val pageObj = buttonsRoot.optJSONObject(pageKey(pkg, activity)) ?: return ""
        val list = mutableListOf<CachedButton>()
        val keys = pageObj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val o = pageObj.optJSONObject(k) ?: continue
            list.add(CachedButton(k, o.optInt("x"), o.optInt("y"), o.optInt("hits")))
        }
        return list.sortedByDescending { it.hits }.take(limit)
            .joinToString(", ") { "${it.label}=(${it.x},${it.y})" }
    }

    // ---------------- Learned App Aliases ----------------
    @Synchronized
    fun saveAppAlias(spokenName: String, packageName: String) {
        val key = ArabicNorm.norm(spokenName)
        if (key.length < 2 || packageName.isBlank()) return
        appsRoot.put(key, packageName)
        prefs.edit().putString("apps_json", appsRoot.toString()).apply()
        _appCount.value = appsRoot.length()
        AuraLog.add("تعلّم تطبيق: [$key] -> $packageName")
    }

    @Synchronized
    fun resolveAppAlias(spokenName: String): String? {
        val key = ArabicNorm.norm(spokenName)
        if (appsRoot.has(key)) return appsRoot.optString(key)
        val keys = appsRoot.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k.length >= 3 && (key.contains(k) || k.contains(key))) return appsRoot.optString(k)
        }
        return null
    }

    // ---------------- Learned Command Macros (0-token replay!) ----------------
    @Synchronized
    fun saveMacro(pkg: String, command: String, actions: List<AuraAction>) {
        if (actions.isEmpty() || actions.size > 6) return
        // Skip storing dump_screen-only or draw-random sequences
        val clean = actions.filter { it.action != "dump_screen" }
        if (clean.isEmpty()) return

        val key = "${pkg.ifEmpty { "global" }}|${ArabicNorm.norm(command)}"
        val arr = JSONArray()
        clean.forEach { a ->
            arr.put(JSONObject().put("action", a.action).put("args", a.args))
        }
        macrosRoot.put(key, arr)
        prefs.edit().putString("macros_json", macrosRoot.toString()).apply()
        _macroCount.value = macrosRoot.length()
    }

    @Synchronized
    fun findMacro(pkg: String, command: String): List<AuraAction>? {
        val nc = ArabicNorm.norm(command)
        val arr = macrosRoot.optJSONArray("$pkg|$nc")
            ?: macrosRoot.optJSONArray("global|$nc")
            ?: return null

        val out = mutableListOf<AuraAction>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val act = obj.optString("action", "")
            if (act.isNotEmpty()) out.add(AuraAction(act, obj.optJSONObject("args") ?: JSONObject()))
        }
        return out.ifEmpty { null }
    }

    @Synchronized
    fun forgetMacro(pkg: String, command: String) {
        val nc = ArabicNorm.norm(command)
        val removed = macrosRoot.remove("$pkg|$nc") != null || macrosRoot.remove("global|$nc") != null
        if (removed) {
            prefs.edit().putString("macros_json", macrosRoot.toString()).apply()
            _macroCount.value = macrosRoot.length()
        }
    }

    @Synchronized
    fun clearAll() {
        buttonsRoot.keys().asSequence().toList().forEach { buttonsRoot.remove(it) }
        appsRoot.keys().asSequence().toList().forEach { appsRoot.remove(it) }
        macrosRoot.keys().asSequence().toList().forEach { macrosRoot.remove(it) }
        prefs.edit()
            .putString("buttons_json", "{}")
            .putString("apps_json", "{}")
            .putString("macros_json", "{}")
            .putInt("saved_calls", 0)
            .apply()
        _buttonCount.value = 0
        _appCount.value = 0
        _macroCount.value = 0
        _savedCalls.value = 0
    }
}
