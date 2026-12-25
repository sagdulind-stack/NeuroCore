package org.neurocore.app

import android.content.Context
import android.util.Base64
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Cloud teacher router. The cloud is preferred when configured; a failed request
 * falls back to the installed local Qwen runtime. The native NeuroCore brain is
 * never replaced by either teacher.
 */
object CloudTeacher {
    data class Config(val provider: String, val endpoint: String, val model: String, val apiKey: String)

    private fun prefs(context: Context) = EncryptedSharedPreferences.create(
        context,
        "cloud_teacher_secure",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    fun load(context: Context): Config {
        val p = prefs(context)
        return Config(
            p.getString("provider", "gemini") ?: "gemini",
            p.getString("endpoint", "https://generativelanguage.googleapis.com/v1beta/models") ?: "",
            p.getString("model", "gemini-2.5-flash") ?: "",
            p.getString("api_key", "") ?: ""
        )
    }

    fun save(context: Context, config: Config) {
        require(config.endpoint.startsWith("https://")) { "Для облачного учителя разрешён только HTTPS URL." }
        require(config.model.isNotBlank()) { "Укажи название модели." }
        prefs(context).edit()
            .putString("provider", config.provider)
            .putString("endpoint", config.endpoint.trim().trimEnd('/'))
            .putString("model", config.model.trim())
            .putString("api_key", config.apiKey)
            .apply()
    }

    suspend fun generate(context: Context, prompt: String, maxTokens: Int): String =
        withContext(Dispatchers.IO) {
            val cfg = load(context)
            if (cfg.apiKey.isNotBlank()) {
                runCatching { request(cfg, prompt, maxTokens) }.getOrNull()
                    ?.takeIf { it.isNotBlank() }?.let { return@withContext it }
            }
            // Offline fallback is used only if the local Qwen model is ready.
            if (OfflineTeacherModelManager.get(context).state.value.ready) {
                return@withContext OfflineTeacherRuntime.generate(prompt, maxTokens)
            }
            throw IllegalStateException(
                if (cfg.apiKey.isBlank()) "Облачный API не настроен, а локальный Qwen не загружен."
                else "Облачный учитель недоступен, а локальный Qwen не загружен."
            )
        }

    private fun request(c: Config, prompt: String, maxTokens: Int): String {
        val gemini = c.provider.equals("gemini", true)
        val endpoint = if (gemini) {
            val base = if (c.endpoint.endsWith("/models")) c.endpoint else c.endpoint + "/models"
            "$base/${c.model}:generateContent?key=${URLEncoder.encode(c.apiKey, "UTF-8")}"
        } else {
            val base = c.endpoint
            if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
        }
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 12_000
            readTimeout = 45_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            if (!gemini) setRequestProperty("Authorization", "Bearer ${c.apiKey}")
        }
        try {
            val body = if (gemini) {
                JSONObject().put("contents", JSONArray().put(JSONObject().put(
                    "parts", JSONArray().put(JSONObject().put("text", prompt))
                ))).put("generationConfig", JSONObject().put("maxOutputTokens", maxTokens))
            } else {
                JSONObject().put("model", c.model)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                    .put("max_tokens", maxTokens)
            }
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            check(code in 200..299) { "Cloud API HTTP $code: ${response.take(500)}" }
            val json = JSONObject(response)
            return if (gemini) {
                json.optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                    ?.optJSONObject(0)?.optString("text").orEmpty()
            } else {
                json.optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")?.optString("content").orEmpty()
            }
        } finally {
            connection.disconnect()
        }
    }
}
