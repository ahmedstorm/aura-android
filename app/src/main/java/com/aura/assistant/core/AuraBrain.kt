package com.aura.assistant.core

import com.aura.assistant.data.AuraPrefs
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class AuraBrain(private val prefs: AuraPrefs) {

    companion object {
        private val cooldowns = ConcurrentHashMap<String, Long>()
        private val THINK_REGEX = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private val systemPrompt = """
You are Aura, an elite autonomous Android phone agent (HyperOS, no root).
You deeply understand Egyptian Arabic colloquial commands and English.

OUTPUT ONLY ONE valid JSON object (no prose, no markdown):
{"status":"continue|done|failed","actions":[{"action":"...","args":{}}]}

Tools:
- open_app: {"package_or_name":"str"} (ONLY when user explicitly asked to open/switch apps!)
- tap: {"x":int,"y":int,"label":"short_label"}
- long_press: {"x":int,"y":int,"duration_ms":650}
- swipe: {"direction":"up|down|left|right"}
- drag: {"x1":int,"y1":int,"x2":int,"y2":int,"duration_ms":450}
- draw_path: {"points":[[x,y],[x,y],...],"duration_ms":600}
- draw_shape: {"shape":"circle|square|triangle|heart|star|line","cx":int,"cy":int,"size":int}
- type_text: {"text":"str"}
- press_key: {"key_name":"home|back|recents|notifications|quick_settings|screenshot|lock|enter|vol_up|vol_down|vol_mute|media_play_pause|media_next|media_prev"}
- set_flashlight: {"enabled":bool}
- set_volume: {"level":0..100}
- set_alarm: {"hour":0..23,"minute":0..59,"label":"str"}
- set_timer: {"seconds":int,"label":"str"}
- open_url: {"url":"https://..."}
- call_number: {"number":"str"}
- copy_clipboard: {"text":"str"}
- sleep: {"seconds":float}
- start_auto_scroll: {"direction":"up|down|left|right","interval":float}
- stop_auto_scroll: {}
- dump_screen: {}

EXPERT RULES:
1. NEVER emit open_app or home when the user asks to search/type/tap/scroll/draw INSIDE the current app!
1b. SMART NAVIGATION: If you are currently INSIDE a chat/thread/detail page and the user asks to open a chat with ANOTHER person or search for someone/something NOT visible on screen, press_key("back") (or tap the Back arrow) FIRST and set status="continue" so you return to the previous list, then open the requested item!
2. NEVER repeat an action already listed in DONE (especially type_text, Send, or draw_shape!).
   - After type_text_OK when sending a message: tap the Send button (إرسال/Send) or press_key("enter") — do NOT type the text again!
3. Dismissing popups/ads: tap X/Close/Skip/تخطي/إغلاق if visible; otherwise press_key("back") ONCE.
4. Complex drawings (cat/قطة, dog, buildings/عماير, house, face, etc.):
   - ALWAYS use multiple draw_path strokes (polygons, ears, eyes, whiskers, rectangles, roofs) centered in the middle canvas area.
   - NEVER just spam draw_shape("circle") repeatedly!
5. Always verify results on screen. Always include a short "label" in tap(x,y,label).
6. Return minimal atomic actions only. If goal is already achieved, return {"status":"done","actions":[]}.
""".trimIndent()

    fun hasAvailableProvider(): Boolean =
        (prefs.geminiKeys + prefs.groqKeys + prefs.openRouterKeys).any { !isCoolingDown(it) }

    private fun isCoolingDown(key: String): Boolean =
        (cooldowns[key] ?: 0L) > System.currentTimeMillis()

    private fun markCooldown(key: String, code: Int, retryAfterSec: Long = 0L) {
        val ms = when {
            code == 401 || code == 403 -> 10 * 60_000L
            code == 402 -> 30 * 60_000L
            code == 429 -> if (retryAfterSec > 0L) (retryAfterSec.coerceIn(8L, 45L) * 1000L) else 20_000L
            code == 503 -> 5_000L
            code >= 500 -> 10_000L
            else -> 0L
        }
        if (ms > 0L) cooldowns[key] = System.currentTimeMillis() + ms
    }

    private fun providerSequence(): List<String> = when (prefs.providerOrder) {
        "groq_first" -> listOf("groq", "gemini", "openrouter")
        "openrouter_first" -> listOf("openrouter", "groq", "gemini")
        else -> listOf("gemini", "groq", "openrouter")
    }

    fun plan(
        command: String,
        location: String,
        screenSize: String = "1080x2400",
        memoryHint: String = "",
        uiDump: String? = null,
        doneHistory: List<String> = emptyList(),
        lastResultNote: String = "",
        isVerificationStep: Boolean = false
    ): AuraPlan {
        val prompt = buildString {
            appendLine("SCR: $screenSize | LOC: $location")
            if (isVerificationStep) appendLine("MODE: VERIFY_GOAL_ON_SCREEN")
            if (doneHistory.isNotEmpty()) appendLine("DONE: ${doneHistory.joinToString(" -> ")}")
            if (lastResultNote.isNotBlank()) appendLine("LAST_RESULT: $lastResultNote")
            if (memoryHint.isNotBlank()) appendLine("MEM: $memoryHint")
            if (!uiDump.isNullOrBlank()) appendLine("UI: $uiDump")
            append("CMD: $command")
        }

        val errors = mutableListOf<String>()

        for (provider in providerSequence()) {
            val keys = when (provider) {
                "gemini" -> prefs.geminiKeys
                "groq" -> prefs.groqKeys
                else -> prefs.openRouterKeys
            }
            if (keys.isEmpty()) continue

            for ((idx, key) in keys.withIndex()) {
                val tag = "${provider}#${idx + 1}"
                if (isCoolingDown(key)) {
                    val left = (((cooldowns[key] ?: 0L) - System.currentTimeMillis()) / 1000L).coerceAtLeast(1L)
                    errors.add("$tag(cd ${left}s)")
                    continue
                }
                val t0 = System.currentTimeMillis()
                var retried503 = false
                while (true) try {
                    val raw = when (provider) {
                        "gemini" -> callGemini(key, prefs.geminiModel, prompt)
                        "groq" -> callOpenAiCompatible(
                            url = "https://api.groq.com/openai/v1/chat/completions",
                            apiKey = key,
                            model = prefs.groqModel,
                            prompt = prompt,
                            extraHeaders = emptyMap()
                        )
                        else -> callOpenAiCompatible(
                            url = "https://openrouter.ai/api/v1/chat/completions",
                            apiKey = key,
                            model = prefs.openRouterModel,
                            prompt = prompt,
                            extraHeaders = mapOf(
                                "HTTP-Referer" to "https://github.com/aura",
                                "X-Title" to "Aura"
                            )
                        )
                    }
                    val dt = System.currentTimeMillis() - t0
                    AuraLog.setActiveProvider("Active: $tag (${dt}ms)")
                    return parsePlan(raw, "$tag ${dt}ms")
                } catch (e: HttpCodeException) {
                    if (e.code == 503 && !retried503) {
                        retried503 = true
                        try { Thread.sleep(700L) } catch (_: Exception) {}
                        continue
                    }
                    markCooldown(key, e.code, e.retryAfterSec)
                    errors.add("$tag(${e.code})")
                    AuraLog.add("تبديل من $tag (HTTP ${e.code})")
                    break
                } catch (e: Exception) {
                    errors.add("$tag(${e.message?.take(28)})")
                    AuraLog.add("خطأ في $tag: ${e.message?.take(60)}")
                    break
                }
            }
        }

        throw RuntimeException("كل المزودين/المفاتيح غير متاحين: ${errors.joinToString(", ")}")
    }

    private fun callGemini(apiKey: String, model: String, userPrompt: String): String {
        val bodyJson = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))))
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.0)
                    .put("maxOutputTokens", 380)
                    .put("responseMimeType", "application/json")
            )

        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .addHeader("Content-Type", "application/json")
            .addHeader("x-goog-api-key", apiKey)
            .post(bodyJson.toString().toRequestBody(jsonType))
            .build()

        client.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val ra = resp.header("Retry-After")?.toLongOrNull() ?: 0L
                throw HttpCodeException(resp.code, raw, ra)
            }
            val root = JSONObject(raw)
            val parts = root.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts") ?: return ""
            return buildString {
                for (i in 0 until parts.length()) append(parts.getJSONObject(i).optString("text", ""))
            }.trim()
        }
    }

    private fun callOpenAiCompatible(
        url: String,
        apiKey: String,
        model: String,
        prompt: String,
        extraHeaders: Map<String, String>
    ): String {
        return try {
            executeOpenAiRequest(url, apiKey, model, prompt, extraHeaders, useJsonFormat = true)
        } catch (e: HttpCodeException) {
            if (e.code == 400) {
                executeOpenAiRequest(url, apiKey, model, prompt, extraHeaders, useJsonFormat = false)
            } else {
                throw e
            }
        }
    }

    private fun executeOpenAiRequest(
        url: String,
        apiKey: String,
        model: String,
        prompt: String,
        extraHeaders: Map<String, String>,
        useJsonFormat: Boolean
    ): String {
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", systemPrompt))
            .put(JSONObject().put("role", "user").put("content", prompt))

        val bodyJson = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.0)
            .put("max_tokens", 380)
        if (useJsonFormat) {
            bodyJson.put("response_format", JSONObject().put("type", "json_object"))
        }

        val builder = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .addHeader("Authorization", "Bearer $apiKey")
        extraHeaders.forEach { (k, v) -> builder.addHeader(k, v) }

        client.newCall(builder.post(bodyJson.toString().toRequestBody(jsonType)).build()).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val ra = resp.header("Retry-After")?.toLongOrNull() ?: 0L
                throw HttpCodeException(resp.code, raw, ra)
            }
            val root = JSONObject(raw)
            return root.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content", "")
                ?.trim()
                .orEmpty()
        }
    }

    private fun parsePlan(rawText: String, sourceTag: String): AuraPlan {
        val cleaned = rawText
            .replace(THINK_REGEX, "")
            .replace("```json", "")
            .replace("```", "")
            .trim()

        val jsonSlice = extractBalancedJson(cleaned)
            ?: return AuraPlan("failed", emptyList(), sourceTag)

        val parsed = try {
            JSONObject(jsonSlice)
        } catch (_: Exception) {
            return AuraPlan("failed", emptyList(), sourceTag)
        }

        val status = parsed.optString("status", "done").lowercase().trim()
        val actionsArr = parsed.optJSONArray("actions") ?: JSONArray()
        val actions = mutableListOf<AuraAction>()
        for (i in 0 until actionsArr.length()) {
            val obj = actionsArr.optJSONObject(i) ?: continue
            val act = obj.optString("action", "").trim()
            if (act.isNotEmpty()) actions.add(AuraAction(act, obj.optJSONObject("args") ?: JSONObject()))
        }
        return AuraPlan(status, actions, sourceTag)
    }

    private fun extractBalancedJson(text: String): String? {
        val start = text.indexOf('{')
        if (start == -1) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val ch = text[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        val fallbackEnd = text.lastIndexOf('}')
        return if (fallbackEnd > start) text.substring(start, fallbackEnd + 1) else null
    }

    private class HttpCodeException(val code: Int, message: String, val retryAfterSec: Long = 0L) :
        RuntimeException(message)
}
