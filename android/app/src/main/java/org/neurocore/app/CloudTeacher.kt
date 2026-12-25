package org.neurocore.app

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.io.ByteArrayOutputStream
import java.net.URL
import java.net.URLEncoder
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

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

    fun isConfigured(context: Context): Boolean = load(context).apiKey.isNotBlank()

    fun save(context: Context, config: Config) {
        validate(config)
        prefs(context).edit()
            .putString("provider", config.provider)
            .putString("endpoint", config.endpoint.trim().trimEnd('/'))
            .putString("model", config.model.trim())
            .putString("api_key", config.apiKey.trim())
            .apply()
    }

    private fun validate(config: Config) {
        require(config.provider == "gemini" || config.provider == "openai") {
            "Выбери поддерживаемый тип облачного API."
        }
        val url = URL(config.endpoint.trim())
        require(url.protocol.equals("https", true) && !url.host.isNullOrBlank() && url.userInfo == null && url.query == null && url.ref == null) {
            "Укажи базовый HTTPS-адрес API без логина, пароля, параметров и якоря."
        }
        require(config.model.isNotBlank()) { "Укажи название модели." }
        require(config.apiKey.isNotBlank()) { "Укажи API-ключ." }
    }

    suspend fun testConnection(config: Config): String = withContext(Dispatchers.IO) {
        validate(config)
        try {
            request(config, "Ответь одним коротким словом: подключено.", 32)
                .takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Сервер ответил, но не вернул текст модели.")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw IllegalStateException(safeError(error, config) ?: "Не удалось проверить облачное подключение.")
        }
    }

    suspend fun generate(context: Context, prompt: String, maxTokens: Int): String =
        withContext(Dispatchers.IO) {
            val cfg = load(context)
            var cloudFailure: Exception? = null
            if (cfg.apiKey.isNotBlank()) {
                try {
                    val answer = request(cfg, prompt, maxTokens)
                    if (answer.isNotBlank()) return@withContext answer
                    cloudFailure = IllegalStateException("Облачная модель вернула пустой ответ.")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    cloudFailure = error
                }
            }
            // Offline fallback is used only if the local Qwen model is ready.
            if (OfflineTeacherModelManager.get(context).state.value.ready) {
                val offlineAnswer = OfflineTeacherRuntime.generate(prompt, maxTokens).trim()
                if (offlineAnswer.isNotBlank()) return@withContext offlineAnswer
                val detail = safeError(cloudFailure, cfg).orEmpty()
                throw IllegalStateException("Облачный API не ответил, а локальный Qwen вернул пустой ответ." + if (detail.isBlank()) "" else " $detail")
            }
            throw IllegalStateException(safeError(cloudFailure, cfg) ?: "Облачный API не настроен, а локальный Qwen не загружен.")
        }

    private fun safeError(error: Exception?, config: Config): String? {
        val message = error?.message?.takeIf { it.isNotBlank() } ?: return null
        val secrets = listOf(config.apiKey, runCatching { URLEncoder.encode(config.apiKey, "UTF-8") }.getOrDefault(""))
        return secrets.filter { it.isNotBlank() }.fold(message) { text, secret -> text.replace(secret, "[скрытый ключ]") }.take(240)
    }

    private fun request(c: Config, prompt: String, maxTokens: Int): String {
        val gemini = c.provider.equals("gemini", true)
        val endpoint = if (gemini) {
            val supplied = c.endpoint.trimEnd('/')
            val actionUrl = if (supplied.endsWith(":generateContent")) {
                supplied
            } else {
                val base = if (supplied.endsWith("/models")) supplied else "$supplied/models"
                val modelPath = URLEncoder.encode(c.model, "UTF-8").replace("+", "%20")
                "$base/$modelPath:generateContent"
            }
            actionUrl + "?key=" + URLEncoder.encode(c.apiKey, "UTF-8")
        } else {
            val base = c.endpoint.trimEnd('/')
            if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
        }
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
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
                ))).put("generationConfig", JSONObject().put("maxOutputTokens", maxTokens.coerceIn(1, 8192)))
            } else {
                JSONObject().put("model", c.model)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                    .put("max_tokens", maxTokens.coerceIn(1, 8192))
            }
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                // Do not expose response bodies: gateways sometimes echo request metadata.
                throw IllegalStateException("Ошибка облачного API: HTTP $code.")
            }
            val responseBytes = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > 2 * 1024 * 1024) throw IllegalStateException("Ответ облачного API превышает допустимый размер 2 МБ.")
                    responseBytes.write(buffer, 0, count)
                }
            }
            val json = JSONObject(responseBytes.toString(Charsets.UTF_8.name()))
            return if (gemini) {
                json.optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                    ?.let { parts -> (0 until parts.length()).mapNotNull { parts.optJSONObject(it)?.optString("text") }
                        .joinToString("\n") { it } }.orEmpty()
            } else {
                val content = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.opt("content")
                when (content) {
                    is String -> content
                    is JSONArray -> (0 until content.length()).mapNotNull { i -> content.optJSONObject(i)?.optString("text")?.takeIf { it.isNotBlank() } }.joinToString("\n")
                    else -> ""
                }
            }
        } finally {
            connection.disconnect()
        }
    }
}

@Composable
fun CloudTeacherSettingsSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var config by remember { mutableStateOf(CloudTeacher.load(context)) }
    var provider by remember { mutableStateOf(config.provider) }
    var status by remember { mutableStateOf("Облачный учитель используется первым, локальный Qwen — резервным.") }
    var testing by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Облачный учитель", style = MaterialTheme.typography.titleMedium)
            Text("API-ключ хранится в зашифрованном хранилище Android. Он не сохраняется в репозитории.")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(selected = provider == "gemini", onClick = { provider = "gemini" }, shape = SegmentedButtonDefaults.itemShape(0, 2)) { Text("Gemini") }
                SegmentedButton(selected = provider == "openai", onClick = { provider = "openai" }, shape = SegmentedButtonDefaults.itemShape(1, 2)) { Text("Совместимый API") }
            }
            OutlinedTextField(value = config.endpoint, onValueChange = { config = config.copy(endpoint = it) }, label = { Text("URL API") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(value = config.model, onValueChange = { config = config.copy(model = it) }, label = { Text("Модель") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(value = config.apiKey, onValueChange = { config = config.copy(apiKey = it) }, label = { Text("API-ключ") }, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(), singleLine = true)
            Button(onClick = {
                try {
                    CloudTeacher.save(context, config.copy(provider = provider))
                    status = "Настройки сохранены. Облачный учитель будет основным, Qwen — резервным."
                } catch (e: Exception) { status = e.message ?: "Не удалось сохранить настройки." }
            }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить настройки учителя") }
            OutlinedButton(
                enabled = !testing,
                onClick = {
                    testing = true
                    status = "Проверяю подключение к облачной модели…"
                    scope.launch {
                        try {
                            val testConfig = config.copy(provider = provider)
                            val answer = CloudTeacher.testConnection(testConfig)
                            status = "Подключение работает. Ответ модели: ${answer.take(120)}"
                        } catch (e: Exception) {
                            status = e.message ?: "Не удалось подключиться к облачному учителю."
                        } finally {
                            testing = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (testing) "Проверка…" else "Проверить подключение") }
            Text(status, style = MaterialTheme.typography.bodySmall)
        }
    }
}
