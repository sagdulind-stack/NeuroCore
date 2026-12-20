package org.neurocore.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** User-owned, isolated neural model profiles. The default profile keeps legacy file paths. */
object ModelProfileStore {
    data class Profile(val id: String, val name: String, val groupId: String? = null)
    data class Group(val id: String, val name: String)
    private const val PREFS = "neurocore_model_profiles"
    private const val PROFILES = "profiles"
    private const val GROUPS = "groups"
    private const val ACTIVE = "active_model"
    const val DEFAULT_ID = "default"
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized fun profiles(context: Context): List<Profile> {
        val p = prefs(context)
        val raw = p.getString(PROFILES, null)
        val parsed = runCatching {
            val array = JSONArray(raw ?: "[]")
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id").takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,64}")) } ?: return@mapNotNull null
                Profile(id, item.optString("name", "Модель").take(64),
                    item.optString("groupId").takeIf { it.isNotBlank() && it != "null" })
            }
        }.getOrDefault(emptyList()).toMutableList()
        if (parsed.none { it.id == DEFAULT_ID }) parsed.add(0, Profile(DEFAULT_ID, "Основная модель"))
        if (raw == null || parsed.size != runCatching { JSONArray(raw).length() }.getOrDefault(-1)) saveProfiles(context, parsed)
        return parsed
    }

    @Synchronized fun groups(context: Context): List<Group> {
        val raw = prefs(context).getString(GROUPS, "[]")
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id")
                if (!id.matches(Regex("[a-zA-Z0-9_-]{1,64}"))) null else Group(id, item.optString("name", "Группа").take(64))
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized fun activeId(context: Context): String {
        val id = prefs(context).getString(ACTIVE, DEFAULT_ID) ?: DEFAULT_ID
        return if (profiles(context).any { it.id == id }) id else DEFAULT_ID
    }
    @Synchronized fun active(context: Context): Profile = profiles(context).first { it.id == activeId(context) }
    @Synchronized fun setActive(context: Context, id: String): Boolean {
        if (profiles(context).none { it.id == id }) return false
        return prefs(context).edit().putString(ACTIVE, id).commit()
    }

    @Synchronized fun createModel(context: Context, name: String, groupId: String? = null): Profile {
        val clean = name.trim().take(64)
        require(clean.isNotBlank()) { "Укажи название модели." }
        require(groupId == null || groups(context).any { it.id == groupId }) { "Группа не найдена." }
        val item = Profile(UUID.randomUUID().toString().replace("-", ""), clean, groupId)
        check(saveProfiles(context, profiles(context) + item)) { "Не удалось сохранить список моделей." }
        storageRoot(context, item.id).mkdirs()
        return item
    }

    @Synchronized fun createGroup(context: Context, name: String): Group {
        val clean = name.trim().take(64)
        require(clean.isNotBlank()) { "Укажи название группы." }
        val item = Group(UUID.randomUUID().toString().replace("-", ""), clean)
        val updated = groups(context) + item
        val array = JSONArray()
        updated.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name)) }
        check(prefs(context).edit().putString(GROUPS, array.toString()).commit()) { "Не удалось сохранить группу." }
        return item
    }

    @Synchronized fun moveToGroup(context: Context, modelId: String, groupId: String?): Boolean {
        if (groupId != null && groups(context).none { it.id == groupId }) return false
        val current = profiles(context)
        if (current.none { it.id == modelId }) return false
        return saveProfiles(context, current.map { if (it.id == modelId) it.copy(groupId = groupId) else it })
    }

    /**
     * Permanently removes an inactive user-created model and all of its private state.
     * The legacy default profile and the currently active profile are never deletable.
     */
    @Synchronized fun deleteModel(context: Context, modelId: String): Boolean {
        if (modelId == DEFAULT_ID || modelId == activeId(context)) return false
        val current = profiles(context)
        if (current.none { it.id == modelId }) return false

        val modelsRoot = File(context.filesDir, "models").canonicalFile
        val modelRoot = File(modelsRoot, modelId).canonicalFile
        if (modelRoot.parentFile != modelsRoot || !modelRoot.exists()) {
            if (modelRoot.exists()) return false
        } else if (!modelRoot.deleteRecursively()) {
            return false
        }

        val updated = current.filterNot { it.id == modelId }
        if (!saveProfiles(context, updated)) {
            // Keep the profile visible if metadata could not be committed.
            return false
        }

        listOf(
            "neurocore_dialogue_context_$modelId",
            "neurocore_chat_$modelId",
            "neurocore_learning_strength_$modelId"
        ).forEach { name ->
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
            context.deleteSharedPreferences(name)
        }
        return true
    }

    /** Default profile deliberately maps to the old filesDir layout for upgrade safety. */
    fun storageRoot(context: Context, modelId: String = activeId(context)): File {
        val root = if (modelId == DEFAULT_ID) context.filesDir else File(context.filesDir, "models/$modelId")
        if (modelId != DEFAULT_ID) root.mkdirs()
        return root
    }

    private fun saveProfiles(context: Context, items: List<Profile>): Boolean {
        val array = JSONArray()
        items.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name).put("groupId", it.groupId ?: JSONObject.NULL)) }
        return prefs(context).edit().putString(PROFILES, array.toString()).commit()
    }
}
