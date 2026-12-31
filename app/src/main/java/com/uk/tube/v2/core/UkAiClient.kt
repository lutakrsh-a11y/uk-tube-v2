package com.uk.tube.v2.core

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

object UkAiClient {
    private const val PREF_NAME = "uk_ai_keys_enc"
    private const val KEY_LIST = "keys"
    private const val DEADLINE_MS = 85_000L

    private fun securePrefs(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                PREF_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Exception) {
            context.getSharedPreferences(PREF_NAME + "_fallback", Context.MODE_PRIVATE)
        }
    }

    fun getKeys(context: Context): List<String> {
        val raw = securePrefs(context).getString(KEY_LIST, "") ?: ""
        return raw.lines().map { it.trim() }.filter { it.length > 20 }.distinct()
    }

    fun addKeys(context: Context, pass: String, rawText: String, replace: Boolean): Int {
        if (!RustCore.nativeAiVerifyOrSetPass(pass)) return -1
        val set = LinkedHashSet<String>()
        if (!replace) set.addAll(getKeys(context))
        val before = set.size
        for (token in rawText.split(Regex("[\\s,;]+"))) {
            val k = token.trim().trim('"', '\'')
            if (k.length in 21..199) set.add(k)
        }
        securePrefs(context).edit().putString(KEY_LIST, set.joinToString("\n")).apply()
        RustCore.nativeAiResetKeyCooldowns()
        return if (replace) set.size else (set.size - before)
    }

    suspend fun ask(
        context: Context,
        messages: List<AiChatMessage>,
        videoUrl: String?,
        videoContext: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val keys = getKeys(context)
        if (keys.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No API keys configured. Tap 'UK-AI 1.2 Neon' badge 7 times to add keys."))
        }

        val cfg = try {
            JSONObject(RustCore.nativeAiConfigJson())
        } catch (_: Exception) {
            JSONObject()
        }
        val sysPrompt = cfg.optString("system_prompt", "You are UK-AI 1.2 Neon, a text-only Class 12 study assistant.")
        val deadline = System.currentTimeMillis() + DEADLINE_MS
        var useVideo = !videoUrl.isNullOrBlank()
        var lastError = "Could not reach UK-AI. Please try again."

        repeat(2) {
            while (System.currentTimeMillis() < deadline) {
                val candJson = RustCore.nativeAiNextCandidate(keys.size)
                val cand = try { JSONObject(candJson) } catch (_: Exception) { return@withContext Result.failure(RuntimeException(lastError)) }
                if (cand.optBoolean("exhausted", true)) break

                val model = cand.optString("model")
                val keyIdx = cand.optInt("key_index", 0).coerceIn(0, keys.lastIndex)
                val apiKey = keys[keyIdx]

                val body = buildRequestBody(sysPrompt, messages, if (useVideo) videoUrl else null, videoContext)
                val req = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .header("x-goog-api-key", apiKey)
                    .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                var code = 0
                var respText = ""
                try {
                    OkHttpProvider.client.newCall(req).execute().use { resp ->
                        code = resp.code
                        respText = resp.body?.string() ?: ""
                    }
                } catch (_: Exception) {
                    code = 0
                }

                if (code == 200) {
                    RustCore.nativeAiReportStatus(model, keyIdx, 200, keys.size)
                    val answer = extractText(respText)
                    return@withContext if (answer.isNotBlank()) {
                        Result.success(answer)
                    } else {
                        Result.failure(RuntimeException("UK-AI returned an empty answer. Try rephrasing."))
                    }
                }

                if (code == 400 && useVideo && !respText.contains("API_KEY")) {
                    useVideo = false
                    continue
                }
                if (code == 0 && useVideo) {
                    useVideo = false
                    continue
                }
                if (code == 0) {
                    lastError = "No internet connection or request timed out."
                }
                RustCore.nativeAiReportStatus(model, keyIdx, code, keys.size)
            }
            RustCore.nativeAiResetKeyCooldowns()
        }
        Result.failure(RuntimeException(lastError))
    }

    private fun buildRequestBody(
        sysPrompt: String,
        messages: List<AiChatMessage>,
        videoUrl: String?,
        ctx: String
    ): String {
        val sysText = if (ctx.isNotBlank()) "$sysPrompt\n\nCurrent video context:\n$ctx" else sysPrompt
        val root = JSONObject()
        root.put(
            "systemInstruction",
            JSONObject().put("parts", JSONArray().put(JSONObject().put("text", sysText)))
        )

        val recent = messages.filter { !it.isError }.takeLast(20)
        val contents = JSONArray()
        recent.forEachIndexed { i, m ->
            val parts = JSONArray()
            if (i == recent.lastIndex && !videoUrl.isNullOrBlank()) {
                parts.put(
                    JSONObject().put(
                        "fileData",
                        JSONObject().put("fileUri", videoUrl).put("mimeType", "video/*")
                    )
                )
            }
            parts.put(JSONObject().put("text", m.text))
            contents.put(
                JSONObject()
                    .put("role", if (m.role == "model") "model" else "user")
                    .put("parts", parts)
            )
        }
        root.put("contents", contents)

        val genCfg = JSONObject()
            .put("temperature", 0.6)
            .put("maxOutputTokens", 4096)
            .put("responseModalities", JSONArray().put("TEXT"))
        if (!videoUrl.isNullOrBlank()) {
            genCfg.put("mediaResolution", "MEDIA_RESOLUTION_LOW")
        }
        root.put("generationConfig", genCfg)
        return root.toString()
    }

    private fun extractText(raw: String): String {
        return try {
            val parts = JSONObject(raw)
                .getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
            buildString {
                for (i in 0 until parts.length()) {
                    val p = parts.getJSONObject(i)
                    if (!p.optBoolean("thought", false)) {
                        append(p.optString("text", ""))
                    }
                }
            }.trim()
        } catch (_: Exception) {
            ""
        }
    }
}
