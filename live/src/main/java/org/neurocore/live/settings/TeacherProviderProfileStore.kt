package org.neurocore.live.settings

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class TeacherProviderProfile(
    val id: String,
    val name: String,
    val url: String,
    val model: String,
    val billingMode: String,
    val freeConfirmed: Boolean,
    val paidConfirmed: Boolean,
    val paidBudget: String
)

/**
 * Stores multiple teacher endpoints. Profile metadata and API keys are encrypted separately
 * through ProviderCredentialsStore; no provider secret is written as plaintext JSON.
 */
class TeacherProviderProfileStore(
    private val credentials: ProviderCredentialsStore
) {
    @Synchronized
    fun list(): List<TeacherProviderProfile> = readProfiles()

    @Synchronized
    fun activeId(): String? = credentials.get(ACTIVE_PROFILE_KEY)

    @Synchronized
    fun migrateLegacyProfileIfNeeded(): TeacherProviderProfile? {
        if (readProfiles().isNotEmpty()) return null
        val url = credentials.get("teacher_url")?.takeIf { it.isNotBlank() } ?: return null
        val key = credentials.get("teacher_key").orEmpty()
        val model = credentials.get("teacher_model").orEmpty()
        if (key.isBlank() || model.isBlank()) return null
        val profile = save(
            name = "Текущее подключение",
            url = url,
            apiKey = key,
            model = model,
            billingMode = credentials.get("teacher_billing_mode") ?: "FREE",
            freeConfirmed = credentials.get("teacher_free_confirmed") == "true",
            paidConfirmed = credentials.get("teacher_paid_confirmed") == "true",
            paidBudget = credentials.get("teacher_paid_budget").orEmpty()
        )
        return profile
    }

    @Synchronized
    fun save(
        name: String,
        url: String,
        apiKey: String,
        model: String,
        billingMode: String,
        freeConfirmed: Boolean,
        paidConfirmed: Boolean,
        paidBudget: String,
        id: String? = null
    ): TeacherProviderProfile {
        require(name.isNotBlank()) { "Укажи название подключения." }
        require(url.startsWith("https://")) { "API URL должен использовать HTTPS." }
        require(apiKey.isNotBlank()) { "API-ключ не может быть пустым." }
        require(model.isNotBlank()) { "Укажи модель учителя." }
        require(billingMode == "FREE" || billingMode == "PAID") { "Неизвестный режим оплаты." }
        if (billingMode == "PAID") {
            require(paidConfirmed && (paidBudget.toDoubleOrNull() ?: 0.0) > 0.0) {
                "Для платного профиля нужно явно подтвердить оплату и указать положительный дневной лимит у провайдера."
            }
        }
        val profileId = id ?: UUID.randomUUID().toString()
        val profile = TeacherProviderProfile(
            profileId, name.trim(), url.trim(), model.trim(), billingMode,
            freeConfirmed, paidConfirmed, paidBudget.trim()
        )
        val profiles = readProfiles().filterNot { it.id == profileId } + profile
        writeProfiles(profiles)
        credentials.put(profileKey(profileId), apiKey)
        activate(profileId)
        return profile
    }

    @Synchronized
    fun activate(id: String): TeacherProviderProfile {
        val profile = readProfiles().firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("Подключение не найдено.")
        val apiKey = credentials.get(profileKey(id))
            ?: throw IllegalStateException("Ключ выбранного подключения отсутствует.")
        credentials.put(ACTIVE_PROFILE_KEY, id)
        credentials.put("teacher_url", profile.url)
        credentials.put("teacher_key", apiKey)
        credentials.put("teacher_model", profile.model)
        credentials.put("teacher_billing_mode", profile.billingMode)
        credentials.put("teacher_free_confirmed", profile.freeConfirmed.toString())
        credentials.put("teacher_paid_confirmed", profile.paidConfirmed.toString())
        credentials.put("teacher_paid_budget", profile.paidBudget)
        return profile
    }

    @Synchronized
    fun delete(id: String) {
        require(activeId() != id) { "Сначала выбери другое активное подключение." }
        val remaining = readProfiles().filterNot { it.id == id }
        credentials.put(profileKey(id), "")
        writeProfiles(remaining)
    }

    private fun readProfiles(): List<TeacherProviderProfile> = runCatching {
        val array = JSONArray(credentials.get(PROFILES_KEY) ?: "[]")
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optString("id")
                if (id.isBlank()) continue
                add(
                    TeacherProviderProfile(
                        id = id,
                        name = item.optString("name"),
                        url = item.optString("url"),
                        model = item.optString("model"),
                        billingMode = item.optString("billingMode", "FREE"),
                        freeConfirmed = item.optBoolean("freeConfirmed"),
                        paidConfirmed = item.optBoolean("paidConfirmed"),
                        paidBudget = item.optString("paidBudget")
                    )
                )
            }
        }
    }.getOrElse { emptyList() }

    private fun writeProfiles(profiles: List<TeacherProviderProfile>) {
        val array = JSONArray()
        profiles.forEach { profile ->
            array.put(
                JSONObject()
                    .put("id", profile.id)
                    .put("name", profile.name)
                    .put("url", profile.url)
                    .put("model", profile.model)
                    .put("billingMode", profile.billingMode)
                    .put("freeConfirmed", profile.freeConfirmed)
                    .put("paidConfirmed", profile.paidConfirmed)
                    .put("paidBudget", profile.paidBudget)
            )
        }
        credentials.put(PROFILES_KEY, array.toString())
    }

    private fun profileKey(id: String) = "teacher_profile_key_$id"

    private companion object {
        const val PROFILES_KEY = "teacher_profiles_json"
        const val ACTIVE_PROFILE_KEY = "teacher_active_profile_id"
    }
}
