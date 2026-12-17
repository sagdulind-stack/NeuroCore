package org.neurocore.live.ai

import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.math.BigDecimal
import java.net.URI
import java.util.concurrent.TimeUnit

data class ProviderModelOption(
    val id: String,
    val promptPrice: BigDecimal?,
    val completionPrice: BigDecimal?,
    val isTrustedZeroPrice: Boolean
) {
    fun priceLabel(): String = when {
        isTrustedZeroPrice -> "Бесплатная модель · подтверждённая цена $0"
        promptPrice?.compareTo(BigDecimal.ZERO) == 0 && completionPrice?.compareTo(BigDecimal.ZERO) == 0 ->
            "Цена $0, но доступность free-tier не подтверждена; может требоваться пополнение аккаунта"
        promptPrice != null && completionPrice != null ->
            "Цена из каталога: вход $promptPrice / выход $completionPrice"
        else -> "Цена не подтверждена каталогом"
    }
}

/**
 * Reads an OpenAI-compatible /models catalogue. A zero price is trusted only for
 * OpenRouter's own HTTPS catalogue; arbitrary endpoints can return fabricated metadata.
 */
class ProviderModelCatalogClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(25, TimeUnit.SECONDS)
        .build()
) {
    fun fetch(
        baseUrl: String,
        apiKey: String,
        callback: (Result<List<ProviderModelOption>>) -> Unit
    ) {
        val endpoint = try {
            normalizeModelsUrl(baseUrl)
        } catch (error: Exception) {
            callback(Result.failure(error))
            return
        }
        if (apiKey.isBlank()) {
            callback(Result.failure(IllegalArgumentException("Сначала введи API-ключ учителя.")))
            return
        }
        val trustedOpenRouter = runCatching {
            val host = URI(endpoint).host.orEmpty().lowercase()
            host == "openrouter.ai" || host.endsWith(".openrouter.ai")
        }.getOrDefault(false)
        val request = try {
            Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer $apiKey")
                .get()
                .build()
        } catch (error: Exception) {
            callback(Result.failure(error))
            return
        }
        http.newCall(request).enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, error: IOException) {
                deliver(callback, Result.failure(error))
            }

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                response.use {
                    if (!it.isSuccessful) {
                        deliver(callback, Result.failure(
                            IOException("Каталог моделей вернул HTTP ${it.code}: ${it.message}")
                        ))
                        return
                    }
                    try {
                        val root = JSONObject(it.body?.string().orEmpty())
                        val data = root.optJSONArray("data") ?: root.optJSONArray("models")
                            ?: throw IOException("API не вернул массив data/models.")
                        val models = ArrayList<ProviderModelOption>(data.length())
                        for (index in 0 until data.length()) {
                            val item = data.optJSONObject(index) ?: continue
                            val id = item.optString("id").ifBlank {
                                item.optString("name").removePrefix("models/")
                            }
                            if (id.isBlank()) continue
                            val pricing = item.optJSONObject("pricing")
                            val prompt = pricing?.let {
                                parsePrice(it.opt("prompt") ?: it.opt("input"))
                            }
                            val completion = pricing?.let {
                                parsePrice(it.opt("completion") ?: it.opt("output"))
                            }
                            val verifiedFree = trustedOpenRouter &&
                                (id == "openrouter/free" || id.endsWith(":free")) &&
                                prompt?.compareTo(BigDecimal.ZERO) == 0 &&
                                completion?.compareTo(BigDecimal.ZERO) == 0
                            models += ProviderModelOption(id, prompt, completion, verifiedFree)
                        }
                        if (models.isEmpty()) throw IOException("В каталоге не найдено ни одной модели.")
                        deliver(callback, Result.success(models.distinctBy { it.id }.sortedWith(compareByDescending<ProviderModelOption> { it.isTrustedZeroPrice }.thenBy { it.id })))
                    } catch (error: Exception) {
                        deliver(callback, Result.failure(error))
                    }
                }
            }
        })
    }

    private fun normalizeModelsUrl(value: String): String {
        val clean = value.trim().trimEnd('/')
        require(clean.startsWith("https://")) { "API URL должен использовать HTTPS." }
        val base = clean.removeSuffix("/chat/completions").removeSuffix("/models").trimEnd('/')
        require(base.isNotBlank()) { "Не указан базовый API URL." }
        return "$base/models"
    }

    private fun parsePrice(value: Any?): BigDecimal? = runCatching {
        when (value) {
            null, JSONObject.NULL -> null
            is Number -> value.toString().toBigDecimal()
            is String -> value.toBigDecimal()
            else -> null
        }
    }.getOrNull()

    private fun deliver(
        callback: (Result<List<ProviderModelOption>>) -> Unit,
        result: Result<List<ProviderModelOption>>
    ) {
        Handler(Looper.getMainLooper()).post { callback(result) }
    }
}
