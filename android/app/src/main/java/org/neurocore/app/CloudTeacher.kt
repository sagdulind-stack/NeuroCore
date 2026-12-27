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
import java.util.UUID
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

/**
 * Cloud teacher router. Several encrypted provider profiles can be stored.
 * The selected primary provider is tried first, then the optional cloud fallback,
 * and finally the installed local Qwen runtime. The native NeuroCore brain is
 * never replaced by either teacher.
 */
object CloudTeacher {
    data class Config(
        val provider: String,
        val endpoint: String,
        val model: String,
        val apiKey: String,
        val id: String = UUID.randomUUID().toString(),
        val name: String = "Мой провайдер"
    )

    private fun prefs(context: Context) = EncryptedSharedPreferences.create(
        context,
        "cloud_teacher_secure",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    private fun defaultConfig() = Config(
        provider = "openai",
        endpoint = "https://api.openai.com/v1",
        model = "gpt-4o",
        apiKey = "",
        id = "default-gpt",
        name = "GPT"
    )

    private fun decodeProfiles(raw: String?): MutableList<Config> {
        if (raw.isNullOrBlank()) return mutableListOf()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                val provider = item.optString("provider", "openai")
                if (provider !in setOf("gemini", "openai", "nodul")) return@mapNotNull null
                Config(
                    provider = provider,
                    endpoint = item.optString("endpoint"),
                    model = item.optString("model"),
                    apiKey = item.optString("apiKey"),
                    id = id,
                    name = item.optString("name").ifBlank { "Мой провайдер" }
                )
            }.toMutableList()
        }.getOrDefault(mutableListOf())
    }

    private fun encodeProfiles(profiles: List<Config>): String {
        val array = JSONArray()
        profiles.forEach { config ->
            array.put(JSONObject()
                .put("id", config.id)
                .put("name", config.name)
                .put("provider", config.provider)
                .put("endpoint", config.endpoint)
                .put("model", config.model)
                .put("apiKey", config.apiKey))
        }
        return array.toString()
    }

    private fun persistProfiles(context: Context, profiles: List<Config>) {
        prefs(context).edit().putString("profiles_json", encodeProfiles(profiles)).apply()
    }

    /** Reads encrypted profiles and migrates the original single-provider settings in place. */
    fun loadProfiles(context: Context): List<Config> {
        val p = prefs(context)
        val stored = decodeProfiles(p.getString("profiles_json", null))
        if (stored.isNotEmpty()) return stored
        val legacyKey = p.getString("api_key", "") ?: ""
        val migrated = if (legacyKey.isNotBlank()) {
            mutableListOf(Config(
                provider = p.getString("provider", "gemini") ?: "gemini",
                endpoint = p.getString("endpoint", defaultConfig().endpoint) ?: defaultConfig().endpoint,
                model = p.getString("model", defaultConfig().model) ?: defaultConfig().model,
                apiKey = legacyKey,
                id = "migrated-primary",
                name = if ((p.getString("provider", "gemini") ?: "gemini") == "gemini") "Gemini (старые настройки)" else "Старый провайдер"
            ))
        } else {
            mutableListOf(defaultConfig())
        }
        persistProfiles(context, migrated)
        p.edit().putString("primary_profile_id", migrated.first().id).apply()
        return migrated
    }

    fun load(context: Context): Config {
        val profiles = loadProfiles(context)
        val selectedId = prefs(context).getString("primary_profile_id", null)
        return profiles.firstOrNull { it.id == selectedId }
            ?: profiles.firstOrNull { it.apiKey.isNotBlank() }
            ?: profiles.first()
    }

    fun fallback(context: Context): Config? {
        val id = prefs(context).getString("fallback_profile_id", null) ?: return null
        return loadProfiles(context).firstOrNull { it.id == id && it.id != load(context).id }
    }

    fun isConfigured(context: Context): Boolean =
        load(context).apiKey.isNotBlank() || (fallback(context)?.apiKey?.isNotBlank() == true)

    fun saveProfile(context: Context, config: Config) {
        validate(config)
        val clean = config.copy(
            id = config.id.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
            name = config.name.trim().ifBlank { "Мой провайдер" },
            endpoint = config.endpoint.trim().trimEnd('/'),
            model = config.model.trim(),
            apiKey = config.apiKey.trim()
        )
        val profiles = loadProfiles(context).toMutableList()
        val index = profiles.indexOfFirst { it.id == clean.id }
        if (index >= 0) profiles[index] = clean else profiles.add(clean)
        require(profiles.size <= 30) { "Можно сохранить не больше 30 провайдеров." }
        persistProfiles(context, profiles)
        prefs(context).edit().putString("primary_profile_id", clean.id).apply()
    }

    fun setPrimaryProfile(context: Context, id: String) {
        require(loadProfiles(context).any { it.id == id }) { "Провайдер не найден." }
        prefs(context).edit().putString("primary_profile_id", id).apply()
    }

    fun setFallbackProfile(context: Context, id: String?) {
        if (id == null) {
            prefs(context).edit().remove("fallback_profile_id").apply()
        } else {
            require(loadProfiles(context).any { it.id == id && it.id != load(context).id }) {
                "Выбери другой провайдер для резерва."
            }
            prefs(context).edit().putString("fallback_profile_id", id).apply()
        }
    }

    fun deleteProfile(context: Context, id: String) {
        val profiles = loadProfiles(context).toMutableList()
        require(profiles.size > 1) { "Нельзя удалить последний профиль. Его можно очистить и настроить заново." }
        profiles.removeAll { it.id == id }
        persistProfiles(context, profiles)
        val p = prefs(context)
        if (p.getString("primary_profile_id", null) == id) {
            p.edit().putString("primary_profile_id", profiles.first().id).apply()
        }
        if (p.getString("fallback_profile_id", null) == id) {
            p.edit().remove("fallback_profile_id").apply()
        }
    }

    private fun validate(config: Config) {
        require(config.provider in setOf("gemini", "openai", "nodul")) {
            "Выбери GPT, Gemini или Nodul Router."
        }
        val url = URL(config.endpoint.trim())
        require(url.protocol.equals("https", true) && !url.host.isNullOrBlank() &&
            url.userInfo == null && url.query == null && url.ref == null) {
            "Укажи базовый HTTPS-адрес API без логина, пароля, параметров и якоря."
        }
        require(config.model.isNotBlank()) { "Укажи название модели." }
        require(config.apiKey.isNotBlank()) { "Укажи API-ключ." }
    }

    /** Lists only models visible to this API key. Nodul exposes this as GET /api/v1/models. */
    suspend fun listModels(config: Config): List<String> = withContext(Dispatchers.IO) {
        require(config.provider != "gemini") { "Список Gemini-моделей загружается через отдельный каталог Google." }
        require(config.apiKey.isNotBlank()) { "Сначала укажи API-ключ." }
        val base = config.endpoint.trimEnd('/')
        val endpoint = if (base.endsWith("/models")) base else "$base/models"
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 25_000
            setRequestProperty("Authorization", "Bearer ${config.apiKey}")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText().take(512 * 1024) }.orEmpty()
            if (code !in 200..299) {
                val detail = runCatching {
                    val root = JSONObject(raw)
                    root.optJSONObject("error")?.optString("message").orEmpty().ifBlank { raw }
                }.getOrDefault(raw)
                throw IllegalStateException("Каталог моделей вернул HTTP $code: ${detail.take(900)}")
            }
            val data = JSONObject(raw).optJSONArray("data")
                ?: throw IllegalStateException("Сервер не вернул массив data со списком моделей.")
            (0 until data.length()).mapNotNull { i ->
                data.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }
            }.distinct().sorted()
        } finally {
            connection.disconnect()
        }
    }

    suspend fun testActiveConnection(context: Context): String {
        val candidates = listOfNotNull(load(context), fallback(context))
            .distinctBy { it.id }
            .filter { it.apiKey.isNotBlank() }
        if (candidates.isEmpty()) throw IllegalStateException("Не найден провайдер с сохранённым API-ключом.")
        val failures = mutableListOf<String>()
        for (candidate in candidates) {
            try {
                val answer = testConnection(candidate)
                return "${candidate.name}: ${answer.take(100)}"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failures += "${candidate.name}: ${error.message ?: "ошибка подключения"}"
            }
        }
        throw IllegalStateException(failures.joinToString(" | ").take(1500))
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
            throw IllegalStateException(safeError(error, config) ?: "Не удалось проверить подключение.")
        }
    }

    suspend fun generate(context: Context, prompt: String, maxTokens: Int, systemPrompt: String? = null): String =
        withContext(Dispatchers.IO) {
            val primary = load(context)
            val backup = fallback(context)
            val candidates = listOfNotNull(primary, backup).distinctBy { it.id }
            val learningMemory = LearningContextMemory.build(context)
            val effectiveSystemPrompt = listOfNotNull(
                systemPrompt?.takeIf { it.isNotBlank() },
                learningMemory
            ).joinToString("\n\n")
            var cloudFailure: Exception? = null
            for (candidate in candidates) {
                if (candidate.apiKey.isBlank()) continue
                try {
                    val answer = request(candidate, prompt, maxTokens, effectiveSystemPrompt).trim()
                    if (answer.isNotBlank()) return@withContext answer
                    cloudFailure = IllegalStateException("Провайдер «${candidate.name}» вернул пустой ответ.")
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    val detail = safeError(error, candidate) ?: "ошибка запроса"
                    cloudFailure = IllegalStateException("Провайдер «${candidate.name}»: $detail")
                }
            }
            val offlineManager = OfflineTeacherModelManager.get(context)
            if (!offlineManager.state.value.ready && offlineManager.state.value.installed) {
                // Load the already-downloaded fallback only after cloud failure, subject to
                // the existing RAM, battery and thermal checks in loadTeacher().
                runCatching { offlineManager.loadTeacher() }
            }
            if (offlineManager.state.value.ready) {
                val offlinePrompt = if (effectiveSystemPrompt.isBlank()) prompt else effectiveSystemPrompt + "\n\nЗАПРОС:\n" + prompt
                val offlineAnswer = OfflineTeacherRuntime.generate(offlinePrompt, maxTokens).trim()
                if (offlineAnswer.isNotBlank()) return@withContext offlineAnswer
                val detail = cloudFailure?.message.orEmpty()
                throw IllegalStateException("Облачные провайдеры не ответили, а локальный Qwen вернул пустой ответ." +
                    if (detail.isBlank()) "" else " $detail")
            }
            throw IllegalStateException(cloudFailure?.message ?: "Облачный учитель не настроен, а локальный Qwen не загружен.")
        }

    /** Generates only NCIP-1 machine payloads; NCUL rules are sent as a system instruction. */
    suspend fun generateImpulseCode(
        context: Context,
        protocolRules: String,
        task: String,
        trainingGoal: String,
        targetLabel: String,
        referenceJson: String = "",
        validationError: String = ""
    ): String {
        require(protocolRules.isNotBlank() && protocolRules.length <= 65_536) { "Правила NCIP отсутствуют или слишком велики." }
        require(task in setOf("teach_sound", "teach_pattern", "test_recall")) { "Недопустимая задача NCIP." }
        val systemPrompt = """
            Ты — специализированный компилятор импульсных последовательностей NeuroCore.
            Ты не обычный чат-учитель, не генератор текста и не TTS. Твоя задача — сформировать машинный пакет NCIP-1.
            Считай правила установленной программы NCUL ниже единственным источником истины. Не придумывай поля, каналы, пределы или операции.
            Верни ровно один JSON-объект со схемой:
            {"protocol":"NCIP-1","task":"${task}","label":"метка","frames":[{"time_ms":0,"impulses":[{"channel":0,"strength":0.5}]}]}
            protocol, task, label и frames обязательны. У кадра обязательны time_ms и impulses. У импульса обязательны channel и strength.
            Не добавляй неизвестные поля. time_ms и channel должны быть целыми числами; strength — конечным числом.
            label — только метаданные ассоциации. Никогда не кодируй текст метки отдельными импульсами и не выдавай метку за входной сигнал.
            Используй только сенсорные входные каналы, указанные в NCUL. Никогда не адресуй скрытые нейроны или выходные нейроны.
            Не заявляй, что номер канала означает букву, фонему или акустический признак: в NCIP-1 каналы — только входные порты.
            Для текстового учебного образца используй teach_pattern. teach_sound допустим только при наличии реальных измеренных акустических признаков и утверждённого преобразования этих признаков в каналы; не выдумывай такое преобразование.
            Для test_recall метка нужна только проверяющему приложению и не должна поступать в мозг. Следуй политике проверки из NCUL.
            Если task=teach_sound, но запрос не содержит измеренных акустических признаков и утверждённого энкодера, не выдумывай кодировку и верни только {"error":"missing_acoustic_features"}; приложение обязано отклонить такой ответ до JNI. Для teach_pattern сформируй допустимую последовательность по правилам NCUL.
            Выводи только JSON, без Markdown, комментариев, пояснений или текста до/после.
            ПРАВИЛА УСТАНОВЛЕННОЙ ПРОГРАММЫ NCUL:
            $protocolRules
        """.trimIndent()
        val userPrompt = buildString {
            append("Задача: ").append(task).append("\n")
            append("Цель обучения: ").append(trainingGoal.take(1800)).append("\n")
            append("Целевая метка: ").append(targetLabel.take(128)).append("\n")
            if (referenceJson.isNotBlank()) append("Принятый ранее NCIP-1 для ориентира: ").append(referenceJson.take(5000)).append("\n")
            if (validationError.isNotBlank()) append("Отчёт валидатора о предыдущем отказе: ").append(validationError.take(1200)).append("\nИсправь все перечисленные ошибки.\n")
            append("Сформируй полный NCIP-1 для указанной задачи.")
        }
        return generate(context, userPrompt, 1800, systemPrompt).trim()
    }
    private fun safeError(error: Exception?, config: Config): String? {
        val message = error?.message?.takeIf { it.isNotBlank() } ?: return null
        val secrets = listOf(config.apiKey, runCatching { URLEncoder.encode(config.apiKey, "UTF-8") }.getOrDefault(""))
        return secrets.filter { it.isNotBlank() }.fold(message) { text, secret -> text.replace(secret, "[скрытый ключ]") }.take(1600)
    }

    private fun request(c: Config, prompt: String, maxTokens: Int, systemPrompt: String? = null): String {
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
                val requestBody = JSONObject().put("contents", JSONArray().put(JSONObject().put(
                    "parts", JSONArray().put(JSONObject().put("text", prompt))
                ))).put("generationConfig", JSONObject().put("maxOutputTokens", maxTokens.coerceIn(1, 8192)))
                if (!systemPrompt.isNullOrBlank()) {
                    requestBody.put("systemInstruction", JSONObject().put(
                        "parts", JSONArray().put(JSONObject().put("text", systemPrompt))
                    ))
                }
                requestBody
            } else {
                val messages = JSONArray()
                if (!systemPrompt.isNullOrBlank()) {
                    messages.put(JSONObject().put("role", "system").put("content", systemPrompt))
                }
                messages.put(JSONObject().put("role", "user").put("content", prompt))
                JSONObject().put("model", c.model)
                    .put("messages", messages)
                    .put("max_tokens", maxTokens.coerceIn(1, 8192))
            }
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val errorBody = runCatching {
                    connection.errorStream?.use { input ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(1024)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            val accepted = minOf(count, 4096 - total)
                            if (accepted > 0) output.write(buffer, 0, accepted)
                            total += count
                            if (total >= 4096) break
                        }
                        output.toString(Charsets.UTF_8.name())
                    }.orEmpty()
                }.getOrDefault("")
                val serverMessage = runCatching {
                    val root = JSONObject(errorBody)
                    val error = root.optJSONObject("error") ?: root
                    buildList {
                        error.optString("message").takeIf { it.isNotBlank() }?.let(::add)
                        error.optString("type").takeIf { it.isNotBlank() }?.let { add("тип: $it") }
                        error.optString("code").takeIf { it.isNotBlank() }?.let { add("код: $it") }
                        error.optJSONObject("metadata")?.optString("provider_name")
                            ?.takeIf { it.isNotBlank() }?.let { add("поставщик: $it") }
                    }.distinct().joinToString("; ")
                }.getOrDefault(errorBody.trim())
                val retryAfter = connection.getHeaderField("Retry-After")
                    ?.takeIf { it.isNotBlank() }?.let { " Повторить можно через: $it." }.orEmpty()
                val requestId = sequenceOf("X-Request-Id", "x-request-id", "X-OpenRouter-Request-Id")
                    .mapNotNull { connection.getHeaderField(it)?.takeIf(String::isNotBlank) }
                    .firstOrNull()?.let { " ID запроса: ${it.take(160)}." }.orEmpty()
                val detail = serverMessage.take(1100).ifBlank { "Сервер не передал описание ошибки." }
                throw IllegalStateException("Ошибка облачного API: HTTP $code. $detail$retryAfter$requestId")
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
                    is JSONArray -> (0 until content.length()).mapNotNull { i ->
                        val part = content.opt(i)
                        when (part) {
                            is JSONObject -> part.optString("text").takeIf { it.isNotBlank() }
                            is String -> part.takeIf { it.isNotBlank() }
                            else -> null
                        }
                    }.joinToString("\n")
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
    var profiles by remember { mutableStateOf(CloudTeacher.loadProfiles(context)) }
    var config by remember { mutableStateOf(CloudTeacher.load(context)) }
    var fallbackId by remember { mutableStateOf(CloudTeacher.fallback(context)?.id) }
    var status by remember { mutableStateOf("Основной провайдер используется первым. Затем проверяется резервный, после него — локальный Qwen.") }
    var testing by remember { mutableStateOf(false) }
    var loadingModels by remember { mutableStateOf(false) }
    var availableModels by remember(config.id) { mutableStateOf(emptyList<String>()) }
    var showModels by remember { mutableStateOf(false) }
    var showPrimaryMenu by remember { mutableStateOf(false) }
    var showFallbackMenu by remember { mutableStateOf(false) }

    fun refresh(selectedId: String? = null) {
        profiles = CloudTeacher.loadProfiles(context)
        config = profiles.firstOrNull { it.id == (selectedId ?: CloudTeacher.load(context).id) }
            ?: CloudTeacher.load(context)
        fallbackId = CloudTeacher.fallback(context)?.id
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Облачные провайдеры ИИ", style = MaterialTheme.typography.titleMedium)
            Text(
                "GPT, Gemini и Nodul Router настраиваются отдельно. Для Nodul приложение может загрузить список моделей, доступных именно вашему API-ключу.",
                style = MaterialTheme.typography.bodySmall
            )
            Text("Основной провайдер", style = MaterialTheme.typography.labelLarge)
            Box {
                OutlinedButton(onClick = { showPrimaryMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(profiles.firstOrNull { it.id == CloudTeacher.load(context).id }?.name ?: "Выбрать провайдера")
                }
                DropdownMenu(expanded = showPrimaryMenu, onDismissRequest = { showPrimaryMenu = false }) {
                    profiles.forEach { item ->
                        DropdownMenuItem(
                            text = { Text(item.name) },
                            onClick = {
                                CloudTeacher.setPrimaryProfile(context, item.id)
                                showPrimaryMenu = false
                                refresh(item.id)
                                status = "Основной провайдер: ${item.name}."
                            }
                        )
                    }
                }
            }

            Text("Резервный облачный провайдер", style = MaterialTheme.typography.labelLarge)
            Box {
                OutlinedButton(onClick = { showFallbackMenu = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (fallbackId == null) "Не выбран (после ошибки будет Qwen)" else profiles.firstOrNull { it.id == fallbackId }?.name ?: "Не выбран")
                }
                DropdownMenu(expanded = showFallbackMenu, onDismissRequest = { showFallbackMenu = false }) {
                    DropdownMenuItem(text = { Text("Без облачного резерва") }, onClick = {
                        CloudTeacher.setFallbackProfile(context, null)
                        fallbackId = null
                        showFallbackMenu = false
                    })
                    profiles.filter { it.id != CloudTeacher.load(context).id }.forEach { item ->
                        DropdownMenuItem(text = { Text(item.name) }, onClick = {
                            CloudTeacher.setFallbackProfile(context, item.id)
                            fallbackId = item.id
                            showFallbackMenu = false
                        })
                    }
                }
            }

            OutlinedTextField(
                value = config.name,
                onValueChange = { config = config.copy(name = it) },
                label = { Text("Название провайдера") },
                placeholder = { Text("Например, DeepSeek или Мой сервер") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Text("Тип облачного провайдера", style = MaterialTheme.typography.labelLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = config.provider == "openai",
                    onClick = {
                        config = config.copy(
                            provider = "openai",
                            endpoint = "https://api.openai.com/v1",
                            model = config.model.takeIf { config.provider == "openai" && it.isNotBlank() } ?: "gpt-4o",
                            name = if (config.provider == "openai") config.name else "GPT"
                        )
                    },
                    shape = SegmentedButtonDefaults.itemShape(0, 3)
                ) { Text("GPT") }
                SegmentedButton(
                    selected = config.provider == "gemini",
                    onClick = {
                        config = config.copy(
                            provider = "gemini",
                            endpoint = "https://generativelanguage.googleapis.com/v1beta/models",
                            model = config.model.takeIf { config.provider == "gemini" && it.isNotBlank() } ?: "gemini-2.5-flash",
                            name = if (config.provider == "gemini") config.name else "Gemini"
                        )
                    },
                    shape = SegmentedButtonDefaults.itemShape(1, 3)
                ) { Text("Gemini") }
                SegmentedButton(
                    selected = config.provider == "nodul",
                    onClick = {
                        config = config.copy(
                            provider = "nodul",
                            endpoint = "https://router.nodul.ru/api/v1",
                            model = config.model.takeIf { config.provider == "nodul" && it.isNotBlank() } ?: "global-1/~z-ai/glm-latest",
                            name = if (config.provider == "nodul") config.name else "Nodul Router"
                        )
                    },
                    shape = SegmentedButtonDefaults.itemShape(2, 3)
                ) { Text("Nodul") }
            }
            if (config.provider == "nodul") {
                Text(
                    "Отдельный профиль Nodul Router. Base URL: https://router.nodul.ru/api/v1. Запросы идут на /chat/completions с Bearer API-ключом; ID модели должен быть доступен вашему ключу.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            OutlinedTextField(
                value = config.endpoint,
                onValueChange = { config = config.copy(endpoint = it) },
                label = { Text("Адрес API (HTTPS)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            OutlinedTextField(
                value = config.model,
                onValueChange = { config = config.copy(model = it) },
                label = { Text("Название модели") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            if (config.provider != "gemini") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = !loadingModels && config.apiKey.isNotBlank(),
                        onClick = {
                            loadingModels = true
                            status = "Загружаю модели, доступные этому API-ключу…"
                            scope.launch {
                                try {
                                    availableModels = CloudTeacher.listModels(config)
                                    status = if (availableModels.isEmpty()) {
                                        "Провайдер ответил, но список доступных моделей пуст."
                                    } else {
                                        "Получено моделей: ${availableModels.size}. Выбери нужную модель."
                                    }
                                    showModels = availableModels.isNotEmpty()
                                } catch (error: Exception) {
                                    status = error.message ?: "Не удалось получить список моделей."
                                } finally {
                                    loadingModels = false
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text(if (loadingModels) "Загрузка…" else "Загрузить модели") }
                    OutlinedButton(
                        enabled = availableModels.isNotEmpty(),
                        onClick = { showModels = true }
                    ) { Text("Выбрать") }
                }
                DropdownMenu(expanded = showModels, onDismissRequest = { showModels = false }) {
                    availableModels.forEach { modelId ->
                        DropdownMenuItem(
                            text = { Text(modelId) },
                            onClick = {
                                config = config.copy(model = modelId)
                                showModels = false
                                status = "Выбрана модель $modelId. Сохрани профиль и проверь подключение."
                            }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = config.apiKey,
                onValueChange = { config = config.copy(apiKey = it) },
                label = { Text("API-ключ") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )

            Button(onClick = {
                try {
                    CloudTeacher.saveProfile(context, config)
                    refresh(config.id)
                    status = "Профиль сохранён и выбран основным. Ключ хранится в зашифрованном хранилище Android."
                } catch (error: Exception) {
                    status = error.message ?: "Не удалось сохранить профиль."
                }
            }, modifier = Modifier.fillMaxWidth()) { Text("Сохранить профиль как основной") }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        config = CloudTeacher.Config(
                            provider = "nodul",
                            endpoint = "https://router.nodul.ru/api/v1",
                            model = "global-1/~z-ai/glm-latest",
                            apiKey = "",
                            id = UUID.randomUUID().toString(),
                            name = "Nodul Router"
                        )
                        status = "Заполни данные нового подключения и сохрани профиль."
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Добавить") }
                OutlinedButton(
                    enabled = profiles.size > 1,
                    onClick = {
                        try {
                            CloudTeacher.deleteProfile(context, config.id)
                            refresh()
                            status = "Профиль удалён."
                        } catch (error: Exception) {
                            status = error.message ?: "Не удалось удалить профиль."
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("Удалить") }
            }

            OutlinedButton(
                enabled = !testing,
                onClick = {
                    testing = true
                    status = "Проверяю подключение к ${config.name}…"
                    scope.launch {
                        try {
                            val answer = CloudTeacher.testConnection(config)
                            status = "Подключение работает. Ответ модели: ${answer.take(120)}"
                        } catch (error: Exception) {
                            status = error.message ?: "Не удалось подключиться к облачному провайдеру."
                        } finally {
                            testing = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text(if (testing) "Проверка…" else "Проверить подключение") }
            Text(status, style = MaterialTheme.typography.bodySmall)
            Text(
                "Порядок работы: основной облачный ИИ → выбранный резервный облачный ИИ → локальный Qwen. Нативное импульсное ядро NeuroCore остаётся главным мозгом.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
