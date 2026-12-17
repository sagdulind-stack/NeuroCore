package org.neurocore.live.ai

import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import org.neurocore.live.settings.ProviderCredentialsStore
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * OpenAI Chat-Completions-compatible primary teacher.
 *
 * The endpoint is supplied by the user. It is intentionally NOT defaulted to OpenAI's paid
 * endpoint. The app cannot infer billing from an API key, so only an endpoint the user has
 * independently verified as free should be entered while FREE_ONLY is enabled.
 */
class OpenAiCompatibleTeacherGateway(
    private val credentials: ProviderCredentialsStore,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(90, TimeUnit.SECONDS)
        .build()
) : PrimaryTeacherGateway {

    private val lessonHistory = runCatching {
        JSONArray(credentials.get("lesson_history_json") ?: "[]")
    }.getOrElse { JSONArray() }

    override fun submitLearnerTurn(
        turn: LearnerTurn,
        callback: (Result<TeacherDecision>) -> Unit
    ) {
        val baseUrl = credentials.get("teacher_url")?.trim().orEmpty()
        val apiKey = credentials.get("teacher_key")?.trim().orEmpty()
        val model = credentials.get("teacher_model")?.trim().orEmpty()
        val billingMode = credentials.get("teacher_billing_mode")?.uppercase() ?: "FREE"
        when (billingMode) {
            "FREE" -> if (credentials.get("teacher_free_confirmed") != "true") {
                callback(Result.failure(IllegalStateException(
                    "Для бесплатного режима подтверди, что endpoint действительно бесплатный и не использует платный fallback."
                )))
                return
            }
            "PAID" -> {
                val dailyBudget = credentials.get("teacher_paid_budget")?.toDoubleOrNull()
                if (credentials.get("teacher_paid_confirmed") != "true" || dailyBudget == null || dailyBudget <= 0.0) {
                    callback(Result.failure(IllegalStateException(
                        "Платный режим учителя не подтверждён: включи его вручную и укажи положительный дневной лимит расходов у провайдера."
                    )))
                    return
                }
            }
            else -> {
                callback(Result.failure(IllegalStateException("Неизвестный режим оплаты главного учителя: $billingMode")))
                return
            }
        }
        if (billingMode != "PAID" && baseUrl.contains("api.openai.com", ignoreCase = true)) {
            callback(Result.failure(IllegalStateException(
                "Официальный OpenAI API оплачивается отдельно. Он заблокирован в бесплатном режиме."
            )))
            return
        }
        if (baseUrl.isBlank() || apiKey.isBlank() || model.isBlank()) {
            callback(Result.failure(IllegalStateException(
                "Заполни API URL, ключ и модель главного учителя. Бесплатный endpoint нужно указать самостоятельно."
            )))
            return
        }
        val endpoint = runCatching { normalizeChatCompletionsUrl(baseUrl) }.getOrElse {
            callback(Result.failure(it))
            return
        }
        val system = """
Ты — единственный главный учитель NeuroCore. Твоя задача — обучать самостоятельный искусственный мозг NeuroCore, а не просто вести обычную беседу.
Ты единственный принимаешь педагогические решения: определяешь цель урока, объясняешь, задаёшь вопросы, исправляешь ошибки, оцениваешь ответ и выбираешь следующий шаг.
Gemini — только голосовой посредник: он распознаёт речь и дословно озвучивает твой текст. Не поручай Gemini преподавать, оценивать или менять твои инструкции.
Учитывай историю урока и ответы ученика. NeuroCore — экспериментальный ассоциативный/импульсный ученик, а не предобученная языковая модель: он может отвечать фрагментами или пока не иметь нужных связей. Не приписывай ему понимание, которого не видно в его реальном ответе. Начинай с небольших заданий, меняй по одному условию, повторяй и постепенно усложняй. Давай NeuroCore конкретные учебные примеры и пошаговые задания. В neuroCoreTask помещай задание, которое должен выполнить собственный генератор мозга. В expectedAnswer помещай точный целевой текст только если он однозначен; иначе верни пустую строку. Не утверждай, что обучение завершено, если нет подтверждения от NeuroCore. Текст для озвучивания обычно делай коротким — несколько предложений за один ход.
Верни только корректный JSON без Markdown:
{"type":"EXPLAIN|ASK_QUESTION|CORRECT|ENCOURAGE|WAIT_FOR_LEARNER|END_LESSON","textForLearner":"текст, который Gemini должен произнести дословно","neuroCoreTask":"конкретный вопрос или задание, которое должен выполнить сам мозг NeuroCore","expectedAnswer":"правильный целевой ответ для supervised learning или пустая строка, если нельзя задать однозначный ответ","internalReason":"краткое объяснение решения для журнала","expectsLearnerResponse":true}
Не включай секретные ключи, URL и скрытые chain-of-thought. internalReason должен быть кратким итогом, а не внутренними рассуждениями.
""".trimIndent()
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
        synchronized(lessonHistory) {
            for (index in 0 until lessonHistory.length()) messages.put(lessonHistory.getJSONObject(index))
        }
        messages.put(JSONObject().put("role", "user").put(
            "content",
            "${if (turn.isNeuroCoreResponse) "Ответ, самостоятельно сформированный ядром NeuroCore" else "Сообщение пользователя"} (язык ${turn.languageTag}, ход ${turn.sequence}):\n${turn.text}"
        ))

        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .toString()
            .toRequestBody(JSON_MEDIA_TYPE)
        val request = try {
            Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .post(body)
                .build()
        } catch (error: Exception) {
            callback(Result.failure(error))
            return
        }

        http.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) {
                callback(Result.failure(error))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (!it.isSuccessful) {
                        callback(Result.failure(
                            ProviderHttpException(it.code, it.body?.string().orEmpty(), billingMode)
                        ))
                        return
                    }
                    try {
                        val root = JSONObject(it.body?.string().orEmpty())
                        val content = root.getJSONArray("choices")
                            .getJSONObject(0).getJSONObject("message")
                            .optString("content")
                        val decisionJson = JSONObject(extractJsonObject(content))
                        val type = runCatching {
                            TeacherDecisionType.valueOf(decisionJson.optString("type"))
                        }.getOrDefault(TeacherDecisionType.EXPLAIN)
                        val text = decisionJson.optString("textForLearner").trim()
                        require(text.isNotBlank()) { "Учитель вернул пустой текст" }
                        val decision = TeacherDecision(
                            type = type,
                            textForLearner = text,
                            internalReason = decisionJson.optString("internalReason").takeIf { value -> value.isNotBlank() },
                            expectsLearnerResponse = decisionJson.optBoolean("expectsLearnerResponse", true),
                            neuroCoreTask = decisionJson.optString("neuroCoreTask").ifBlank { text },
                            expectedAnswer = decisionJson.optString("expectedAnswer").takeIf { value -> value.isNotBlank() }
                        )
                        synchronized(lessonHistory) {
                            lessonHistory.put(JSONObject().put("role", "user").put("content", turn.text))
                            lessonHistory.put(JSONObject().put("role", "assistant").put("content", content))
                            while (lessonHistory.length() > MAX_HISTORY_MESSAGES) {
                                lessonHistory.remove(0)
                            }
                            runCatching { credentials.put("lesson_history_json", lessonHistory.toString()) }
                        }
                        callback(Result.success(decision))
                    } catch (error: Exception) {
                        callback(Result.failure(error))
                    }
                }
            }
        })
    }

    private fun extractJsonObject(value: String): String {
        val start = value.indexOf('{')
        val end = value.lastIndexOf('}')
        require(start >= 0 && end > start) { "Учитель не вернул JSON-объект решения" }
        return value.substring(start, end + 1)
    }

    private fun normalizeChatCompletionsUrl(value: String): String {
        val clean = value.trim().trimEnd('/')
        require(clean.startsWith("https://")) { "API URL должен использовать HTTPS" }
        return if (clean.endsWith("/chat/completions")) clean else "$clean/chat/completions"
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val MAX_HISTORY_MESSAGES = 24
    }
}

class ProviderHttpException(
    val statusCode: Int,
    responseBody: String,
    val billingMode: String = "FREE"
) : IOException("HTTP $statusCode: ${responseBody.take(400)}")
