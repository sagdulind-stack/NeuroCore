package org.neurocore.live.ai

import android.os.Handler
import android.os.Looper
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.neurocore.live.settings.ProviderCredentialsStore
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Gemini voice adapter with a strict split of responsibilities:
 * - Gemini Live transcription models convert incoming PCM to text only.
 * - Gemini TTS models speak only the exact text supplied by the primary teacher.
 * - Gemini never receives permission to make lesson decisions.
 *
 * The allowlist intentionally contains only the currently documented transcription/TTS
 * model families. The API does not expose a reliable "this key is on Free tier" flag;
 * therefore the adapter stops on quota/free-tier eligibility errors and never retries a
 * paid model. Google account/project free-tier eligibility still has to be checked in AI Studio.
 */
class GeminiVoiceProviderGateway(
    private val credentials: ProviderCredentialsStore,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .build()
) : GeminiVoiceGateway {

    private val stopped = AtomicBoolean(true)
    @Volatile private var socket: WebSocket? = null
    @Volatile private var inputListener: GeminiVoiceGateway.InputListener? = null
    private val transcriptBuffer = StringBuilder()
    @Volatile private var ttsModelIndex = 0
    @Volatile private var cachedTtsModels: List<String>? = null
    @Volatile private var socketReady = false
    @Volatile private var lastIdleReconnectAt = 0L
    @Volatile private var sessionResumptionHandle: String? = null
    private val pendingAudioFrames = java.util.ArrayDeque<String>()

    override fun startListening(listener: GeminiVoiceGateway.InputListener) {
        stopSocketOnly()
        inputListener = listener
        transcriptBuffer.setLength(0)
        sessionResumptionHandle = null
        stopped.set(false)
        synchronized(pendingAudioFrames) { pendingAudioFrames.clear() }
        try {
            discoverTranscriptionModels { result ->
                if (stopped.get()) return@discoverTranscriptionModels
                result.fold(
                    onSuccess = { models ->
                        connectTranscriptionSafely(models, 0, listener, true)
                    },
                    onFailure = { error ->
                        val reason = error.message ?: "Нет доступной модели потоковой транскрипции Gemini"
                        val quota = isQuotaFailure(null, reason)
                        val freeQuota = quota && credentials.get("gemini_billing_mode") != "PAID"
                        listener.onFailure(
                            if (freeQuota) "Бесплатная квота Gemini исчерпана: $reason" else reason,
                            quota
                        )
                    }
                )
            }
        } catch (error: Exception) {
            val reason = error.message ?: "Не удалось получить каталог Gemini Live"
            val quota = isQuotaFailure(null, reason)
            val freeQuota = quota && credentials.get("gemini_billing_mode") != "PAID"
            listener.onFailure(if (freeQuota) "Бесплатная квота Gemini исчерпана: $reason" else reason, quota)
        }
    }

    private fun connectTranscriptionSafely(
        models: List<String>,
        index: Int,
        listener: GeminiVoiceGateway.InputListener,
        allFailuresWereQuota: Boolean
    ) {
        try {
            connectTranscriptionModel(models, index, listener, allFailuresWereQuota)
        } catch (error: Exception) {
            val reason = error.message ?: "Не удалось запустить Gemini Live transcription"
            val quota = allFailuresWereQuota && isQuotaFailure(null, reason)
            val freeQuota = quota && credentials.get("gemini_billing_mode") != "PAID"
            listener.onFailure(if (freeQuota) "Бесплатная квота Gemini исчерпана: $reason" else reason, quota)
        }
    }

    private fun connectTranscriptionModel(
        models: List<String>,
        index: Int,
        listener: GeminiVoiceGateway.InputListener,
        allFailuresWereQuota: Boolean = true
    ) {
        if (stopped.get()) return
        if (index >= models.size) {
            listener.onFailure(
                when {
                    !allFailuresWereQuota -> "Все разрешённые модели Gemini для распознавания речи недоступны по техническим причинам."
                    credentials.get("gemini_billing_mode") == "PAID" -> "Квота всех разрешённых моделей Gemini для распознавания речи исчерпана."
                    else -> "Бесплатная квота всех разрешённых моделей Gemini для распознавания речи исчерпана."
                },
                allFailuresWereQuota
            )
            return
        }
        socketReady = false
        val model = models[index]
        val wsUrl = geminiBaseUrl().replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://").trimEnd('/') +
            "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        val request = Request.Builder().url(wsUrl).header("x-goog-api-key", apiKey()).build()
        socket = http.newWebSocket(request, object : WebSocketListener() {
            private val failureHandled = AtomicBoolean(false)
            private val reconnectScheduled = AtomicBoolean(false)

            override fun onOpen(webSocket: WebSocket, response: Response) {
                val setup = JSONObject().put("setup", JSONObject()
                    .put("model", "models/$model")
                    .put("inputAudioTranscription", JSONObject().put("mode", "VERBATIM"))
                    .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("TEXT")))
                    .put("realtimeInputConfig", JSONObject().put("automaticActivityDetection", JSONObject().put("disabled", true)))
                    .put("sessionResumption", JSONObject().apply {
                        sessionResumptionHandle?.let { handle -> put("handle", handle) }
                    })
                    .put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject()))
                    .put("systemInstruction", JSONObject().put(
                        "parts",
                        JSONArray().put(JSONObject().put(
                            "text",
                            "Only transcribe incoming speech. Do not answer, teach, grade, or generate conversational content. The separate primary teacher owns all lesson decisions."
                        ))
                    ))
                )
                webSocket.send(setup.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (stopped.get()) return
                try {
                    val root = JSONObject(text)
                    root.optJSONObject("sessionResumptionUpdate")?.let { update ->
                        val handle = update.optString("newHandle").takeIf { it.isNotBlank() && it != "null" }
                        if (update.optBoolean("resumable") && handle != null) {
                            sessionResumptionHandle = handle
                        }
                    }
                    if (root.has("goAway")) {
                        if (reconnectScheduled.compareAndSet(false, true)) {
                            // Keep reading briefly after GoAway: the newest resumable handle may
                            // arrive just after this notice and must include the last completed turn.
                            socketReady = false
                            Handler(Looper.getMainLooper()).postDelayed({
                                if (!stopped.get()) {
                                    if (socket === webSocket) socket = null
                                    webSocket.close(1000, "Gemini session resumption")
                                    connectTranscriptionSafely(models, index, listener, allFailuresWereQuota)
                                }
                                reconnectScheduled.set(false)
                            }, 2_000L)
                        }
                        return
                    }
                    if (root.has("setupComplete")) {
                        socketReady = true
                        val queued = synchronized(pendingAudioFrames) {
                            pendingAudioFrames.toList().also { pendingAudioFrames.clear() }
                        }
                        queued.forEach { webSocket.send(it) }
                    }
                    val serverContent = root.optJSONObject("serverContent") ?: return
                    val interimText = serverContent.optJSONObject("interimInputTranscription")
                        ?.optString("text").orEmpty()
                    if (interimText.isNotBlank()) {
                        synchronized(transcriptBuffer) {
                            transcriptBuffer.setLength(0)
                            transcriptBuffer.append(interimText)
                        }
                        listener.onTranscript(interimText, false)
                    }
                    // Dedicated Transcribe Live models emit finalized inputTranscription events
                    // and do not guarantee turnComplete. VERBATIM keeps each utterance immutable.
                    val finalPiece = serverContent.optJSONObject("inputTranscription")
                        ?.optString("text").orEmpty().trim()
                    if (finalPiece.isNotBlank()) {
                        synchronized(transcriptBuffer) { transcriptBuffer.setLength(0) }
                        listener.onTranscript(finalPiece, true)
                    } else if (serverContent.optBoolean("turnComplete")) {
                        // Compatibility fallback for providers that do emit turnComplete.
                        val finalText = synchronized(transcriptBuffer) {
                            transcriptBuffer.toString().trim().also { transcriptBuffer.setLength(0) }
                        }
                        if (finalText.isNotBlank()) listener.onTranscript(finalText, true)
                    }
                } catch (error: Exception) {
                    listener.onFailure("Ошибка разбора транскрипции Gemini: ${error.message}", false)
                }
            }

            override fun onFailure(webSocket: WebSocket, error: Throwable, response: Response?) {
                if (stopped.get() || !failureHandled.compareAndSet(false, true)) return
                val message = response?.let {
                    val body = runCatching { it.body?.string().orEmpty() }.getOrDefault("")
                    "HTTP ${it.code}: ${it.message} $body"
                } ?: error.message.orEmpty()
                val quota = isQuotaFailure(response?.code, message)
                val modelUnavailable = response?.code == 404 || response?.code == 403 ||
                    (message.contains("model", true) &&
                        (message.contains("not found", true) || message.contains("not supported", true)))
                if ((quota || modelUnavailable || response?.code == 503) && index + 1 < models.size) {
                    connectTranscriptionSafely(models, index + 1, listener, allFailuresWereQuota && quota)
                } else {
                    listener.onFailure(message, allFailuresWereQuota && quota)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!stopped.get() && code != 1000 && failureHandled.compareAndSet(false, true)) {
                    val message = "Gemini Live отключился ($code): $reason"
                    val quota = isQuotaFailure(code, reason)
                    val modelUnavailable = code == 1008 &&
                        (reason.contains("not found", true) || reason.contains("no access", true) ||
                            reason.contains("not available", true))
                    val idleTimeout = code == 1008 && reason.contains("operation was aborted", ignoreCase = true)
                    if (idleTimeout) {
                        val now = System.currentTimeMillis()
                        if (now - lastIdleReconnectAt >= 30_000L) {
                            lastIdleReconnectAt = now
                            Handler(Looper.getMainLooper()).postDelayed({
                                if (!stopped.get()) connectTranscriptionSafely(models, index, listener, allFailuresWereQuota)
                            }, 300L)
                        } else {
                            listener.onFailure("$message (повторное подключение слишком частое)", false)
                        }
                    } else if ((quota || modelUnavailable || code == 1011) && index + 1 < models.size) {
                        connectTranscriptionSafely(models, index + 1, listener, allFailuresWereQuota && quota)
                    } else {
                        listener.onFailure(message, allFailuresWereQuota && quota)
                    }
                }
            }
        })
    }

    override fun startUserUtterance() {
        sendRealtimeControl(JSONObject().put("realtimeInput", JSONObject().put("activityStart", JSONObject())).toString())
    }

    override fun finishUserUtterance() {
        sendRealtimeControl(JSONObject().put("realtimeInput", JSONObject().put("activityEnd", JSONObject())).toString())
    }

    override fun sendUserAudio(pcm16: ByteArray, sampleRateHz: Int, channels: Int) {
        if (stopped.get() || pcm16.isEmpty() || sampleRateHz != 16_000 || channels != 1) return
        val encoded = Base64.encodeToString(pcm16, Base64.NO_WRAP)
        val message = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "audio",
                JSONObject()
                    .put("mimeType", "audio/pcm;rate=16000")
                    .put("data", encoded)
            )
        ).toString()
        sendRealtimeControl(message)
    }

    private fun sendRealtimeControl(message: String) {
        if (stopped.get()) return
        if (socketReady) {
            socket?.send(message)
        } else {
            synchronized(pendingAudioFrames) {
                if (pendingAudioFrames.size < MAX_PENDING_AUDIO_FRAMES) pendingAudioFrames.addLast(message)
            }
        }
    }

    override fun speak(
        request: VoiceExecutionRequest,
        listener: GeminiVoiceGateway.SpeechListener
    ) {
        if (request.textToSpeak.isBlank()) {
            listener.onFailure("Пустой текст для озвучивания", false)
            return
        }
        try {
            discoverTtsModels { result ->
                result.fold(
                    onSuccess = { models -> speakWithNextAllowedModelSafely(request, listener, models, 0, true) },
                    onFailure = { error ->
                        val reason = error.message ?: "Нет доступной разрешённой модели Gemini TTS"
                        val quota = isQuotaFailure(null, reason)
                        val freeQuota = quota && credentials.get("gemini_billing_mode") != "PAID"
                        listener.onFailure(
                            if (freeQuota) "Бесплатная квота Gemini исчерпана: $reason" else reason,
                            quota
                        )
                    }
                )
            }
        } catch (error: Exception) {
            val reason = error.message ?: "Не удалось получить каталог Gemini TTS"
            val quota = isQuotaFailure(null, reason)
            val freeQuota = quota && credentials.get("gemini_billing_mode") != "PAID"
            listener.onFailure(if (freeQuota) "Бесплатная квота Gemini исчерпана: $reason" else reason, quota)
        }
    }

    private fun speakWithNextAllowedModelSafely(
        request: VoiceExecutionRequest,
        listener: GeminiVoiceGateway.SpeechListener,
        models: List<String>,
        attempt: Int,
        allFailuresWereQuota: Boolean
    ) {
        try {
            speakWithNextAllowedModel(request, listener, models, attempt, allFailuresWereQuota)
        } catch (error: Exception) {
            val reason = error.message ?: "Не удалось запустить Gemini TTS"
            val quota = allFailuresWereQuota && isQuotaFailure(null, reason)
            val freeQuota = quota && credentials.get("gemini_billing_mode") != "PAID"
            listener.onFailure(if (freeQuota) "Бесплатная квота Gemini исчерпана: $reason" else reason, quota)
        }
    }

    private fun speakWithNextAllowedModel(
        request: VoiceExecutionRequest,
        listener: GeminiVoiceGateway.SpeechListener,
        models: List<String>,
        attempt: Int,
        allFailuresWereQuota: Boolean = true
    ) {
        if (attempt >= models.size) {
            listener.onFailure(
                when {
                    !allFailuresWereQuota -> "Все разрешённые модели Gemini TTS недоступны по техническим причинам."
                    credentials.get("gemini_billing_mode") == "PAID" -> "Квота всех разрешённых моделей Gemini TTS исчерпана."
                    else -> "Бесплатная квота всех разрешённых моделей Gemini TTS исчерпана."
                },
                allFailuresWereQuota
            )
            return
        }
        val model = models[(ttsModelIndex + attempt) % models.size]
        val endpoint = geminiBaseUrl().trimEnd('/') + "/v1beta/models/$model:generateContent"
        val body = JSONObject()
            .put("contents", JSONArray().put(
                JSONObject().put("parts", JSONArray().put(
                    JSONObject()
                        .put("text", request.textToSpeak)
                        .put("speechMetadata", JSONObject().put(
                            "style",
                            "Speak in the same language as the supplied text, with a warm, friendly, clear teacher's voice. Preserve the exact wording and meaning. Do not add or omit any words."
                        ))
                ))
            ))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("responseFormat", JSONObject().put(
                    "audio",
                    JSONObject()
                        .put("mimeType", "AUDIO_L16")
                        .put("sampleRate", 24_000)
                ))
                .put("speechConfig", JSONObject()
                    .put("voiceConfig", JSONObject()
                        .put("prebuiltVoiceConfig", JSONObject()
                            .put("voiceName", SELECTED_VOICE)
                        )
                    )
                )
            )
            .toString()
            .toRequestBody(JSON_MEDIA_TYPE)
        val httpRequest = Request.Builder()
            .url(endpoint)
            .header("x-goog-api-key", apiKey())
            .header("Content-Type", "application/json")
            .post(body)
            .build()

        http.newCall(httpRequest).enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, error: IOException) {
                listener.onFailure("Сеть Gemini TTS: ${error.message}", false)
            }

            override fun onResponse(call: okhttp3.Call, response: Response) {
                response.use {
                    val responseText = it.body?.string().orEmpty()
                    if (!it.isSuccessful) {
                        val quota = isQuotaFailure(it.code, responseText)
                        val modelUnavailable = it.code == 404 || it.code == 403 || it.code == 503 ||
                            (responseText.contains("model", true) &&
                                (responseText.contains("not found", true) || responseText.contains("not supported", true)))
                        if (quota || modelUnavailable) {
                            speakWithNextAllowedModelSafely(request, listener, models, attempt + 1, allFailuresWereQuota && quota)
                        } else {
                            listener.onFailure("Gemini TTS HTTP ${it.code}: ${responseText.take(300)}", allFailuresWereQuota && quota)
                        }
                        return
                    }
                    try {
                        val root = JSONObject(responseText)
                        val candidates = root.optJSONArray("candidates") ?: JSONArray()
                        if (candidates.length() == 0) throw IOException("Gemini TTS не вернул candidate")
                        val parts = candidates.getJSONObject(0)
                            .optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
                        var emitted = false
                        for (index in 0 until parts.length()) {
                            val inline = parts.getJSONObject(index).optJSONObject("inlineData") ?: continue
                            val mime = inline.optString("mimeType")
                            val bytes = Base64.decode(inline.optString("data"), Base64.DEFAULT)
                            if (bytes.isNotEmpty()) {
                                val pcm = stripWavHeaderIfPresent(bytes, mime)
                                val alignedSize = pcm.size - (pcm.size % 2)
                                if (alignedSize > 0) {
                                    listener.onAudioChunk(
                                        if (alignedSize == pcm.size) pcm else pcm.copyOf(alignedSize),
                                        24_000,
                                        1
                                    )
                                    emitted = true
                                }
                            }
                        }
                        if (!emitted) throw IOException("Gemini TTS не вернул аудиоданные")
                        ttsModelIndex = models.indexOf(model).coerceAtLeast(0)
                        listener.onCompleted()
                    } catch (error: Exception) {
                        listener.onFailure("Не удалось обработать аудио Gemini TTS: ${error.message}", false)
                    }
                }
            }
        })
    }

    private fun discoverTtsModels(callback: (Result<List<String>>) -> Unit) {
        cachedTtsModels?.let { cached ->
            callback(Result.success(cached))
            return
        }
        val key = runCatching { apiKey() }.getOrElse {
            callback(Result.failure(it))
            return
        }
        val endpoint = geminiBaseUrl().trimEnd('/') + "/v1beta/models"
        val request = Request.Builder().url(endpoint).header("x-goog-api-key", key).get().build()
        http.newCall(request).enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, error: IOException) {
                callback(Result.failure(error))
            }

            override fun onResponse(call: okhttp3.Call, response: Response) {
                response.use {
                    if (!it.isSuccessful) {
                        val responseText = it.body?.string().orEmpty()
                        callback(Result.failure(IOException("Gemini TTS model catalog HTTP ${it.code}: $responseText")))
                        return
                    }
                    try {
                        val available = HashSet<String>()
                        val list = JSONObject(it.body?.string().orEmpty()).optJSONArray("models") ?: JSONArray()
                        for (index in 0 until list.length()) {
                            val name = list.getJSONObject(index).optString("name").removePrefix("models/")
                            if (name in TTS_MODELS) available.add(name)
                        }
                        val ordered = TTS_MODELS.filter { model -> model in available }
                        if (ordered.isEmpty()) {
                            callback(Result.failure(IOException(
                                "В Gemini API не обнаружены разрешённые модели TTS."
                            )))
                        } else {
                            cachedTtsModels = ordered
                            callback(Result.success(ordered))
                        }
                    } catch (error: Exception) {
                        callback(Result.failure(error))
                    }
                }
            }
        })
    }

    private fun discoverTranscriptionModels(callback: (Result<List<String>>) -> Unit) {
        val key = runCatching { apiKey() }.getOrElse {
            callback(Result.failure(it))
            return
        }
        val endpoint = geminiBaseUrl().trimEnd('/') + "/v1beta/models"
        val request = Request.Builder().url(endpoint).header("x-goog-api-key", key).get().build()
        http.newCall(request).enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, error: IOException) {
                callback(Result.failure(error))
            }

            override fun onResponse(call: okhttp3.Call, response: Response) {
                response.use {
                    if (!it.isSuccessful) {
                        val responseText = it.body?.string().orEmpty()
                        callback(Result.failure(IOException("Gemini model catalog HTTP ${it.code}: $responseText")))
                        return
                    }
                    try {
                        val available = HashSet<String>()
                        val list = JSONObject(it.body?.string().orEmpty()).optJSONArray("models") ?: JSONArray()
                        for (index in 0 until list.length()) {
                            val name = list.getJSONObject(index).optString("name").removePrefix("models/")
                            if (name in TRANSCRIPTION_MODELS) available.add(name)
                        }
                        val ordered = TRANSCRIPTION_MODELS.filter { model -> model in available }
                        if (ordered.isEmpty()) {
                            callback(Result.failure(IOException(
                                "В каталоге Gemini нет доступной модели потоковой транскрипции из разрешённого списка."
                            )))
                        } else {
                            callback(Result.success(ordered))
                        }
                    } catch (error: Exception) {
                        callback(Result.failure(error))
                    }
                }
            }
        })
    }

    override fun stop() {
        stopped.set(true)
        sessionResumptionHandle = null
        stopSocketOnly()
    }

    private fun stopSocketOnly() {
        socketReady = false
        synchronized(pendingAudioFrames) { pendingAudioFrames.clear() }
        socket?.close(1000, "NeuroCore Live stopped")
        socket = null
    }

    private fun apiKey(): String {
        val billingMode = credentials.get("gemini_billing_mode")?.uppercase() ?: "FREE"
        when (billingMode) {
            "FREE" -> if (credentials.get("gemini_free_confirmed") != "true") {
                throw IllegalStateException(
                    "Подтверди, что Gemini API project имеет доступ к Free tier и в нём не включён платный биллинг."
                )
            }
            "PAID" -> {
                val dailyBudget = credentials.get("gemini_paid_budget")?.toDoubleOrNull()
                if (credentials.get("gemini_paid_confirmed") != "true" || dailyBudget == null || dailyBudget <= 0.0) {
                    throw IllegalStateException(
                        "Платный режим Gemini не подтверждён: включи его вручную и укажи положительный дневной лимит расходов в Google Cloud."
                    )
                }
            }
            else -> throw IllegalStateException("Неизвестный режим оплаты Gemini: $billingMode")
        }
        return credentials.get("gemini_key")?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Не введён Gemini API-ключ")
    }

    private fun geminiBaseUrl(): String {
        val configured = credentials.get("gemini_url")?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "https://generativelanguage.googleapis.com"
        require(configured.startsWith("https://")) { "Gemini API URL должен использовать HTTPS." }
        return configured.trimEnd('/').removeSuffix("/v1beta").trimEnd('/')
    }

    private fun isQuotaFailure(code: Int?, message: String): Boolean {
        val lower = message.lowercase()
        // Do not classify a generic billing-account or permission error as exhausted quota.
        // Only explicit quota/rate-limit signals (or an explicit Free-tier rejection) may
        // offer the user a paid-mode decision.
        val explicitQuotaSignal = "quota" in lower ||
            "rate limit" in lower ||
            "rate_limit" in lower ||
            "resource has been exhausted" in lower ||
            "exceeded your current quota" in lower ||
            "resource_exhausted" in lower ||
            "free tier is not available" in lower
        return explicitQuotaSignal || (code == 403 && "free tier" in lower)
    }

    private fun stripWavHeaderIfPresent(bytes: ByteArray, mime: String): ByteArray {
        if (!mime.contains("wav", ignoreCase = true) || bytes.size < 44) return bytes
        val riff = bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte()
        if (!riff) return bytes
        var offset = 12
        while (offset + 8 <= bytes.size) {
            val chunkSize = (bytes[offset + 4].toInt() and 0xff) or
                ((bytes[offset + 5].toInt() and 0xff) shl 8) or
                ((bytes[offset + 6].toInt() and 0xff) shl 16) or
                ((bytes[offset + 7].toInt() and 0xff) shl 24)
            if (bytes[offset] == 'd'.code.toByte() && bytes[offset + 1] == 'a'.code.toByte() &&
                bytes[offset + 2] == 't'.code.toByte() && bytes[offset + 3] == 'a'.code.toByte()
            ) return bytes.copyOfRange(offset + 8, minOf(bytes.size, offset + 8 + chunkSize))
            offset += 8 + chunkSize + (chunkSize and 1)
        }
        return bytes.copyOfRange(44, bytes.size)
    }

    private companion object {
        const val SELECTED_VOICE = "Fenrir"
        const val MAX_PENDING_AUDIO_FRAMES = 75
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        // Dedicated transcription Live models support TEXT response modality.
        // Conversational Live models such as gemini-3.8-live accept AUDIO only,
        // so they must not be used by this transcript-only adapter.
        val TRANSCRIPTION_MODELS = listOf("gemini-transcribe-live-1", "gemini-3.5-transcribe-live")
        val TTS_MODELS = listOf("gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts")
    }
}
