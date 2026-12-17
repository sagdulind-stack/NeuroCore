package org.neurocore.app.network.aisni

import android.content.Context
import org.json.JSONObject

internal object XrayProfileStore {
    private const val PREFS = "neurocore_xray_profiles"
    private const val KEY_SELECTED = "selected_uri"
    private const val KEY_NAME = "selected_name"

    fun select(context: Context, uri: String, name: String) {
        require(uri.contains("://")) { "Ссылка сервера некорректна." }
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SELECTED, uri).putString(KEY_NAME, name).commit()) {
            "Не удалось сохранить выбранный сервер."
        }
    }

    fun selectedUri(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SELECTED, null)

    fun selectedName(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_NAME, "Сервер Xray") ?: "Сервер Xray"

    fun outbound(context: Context): JSONObject {
        val uri = selectedUri(context) ?: error("Сначала выбери сервер из импортированной подписки.")
        val converted = LibXrayBridge.convertShareLinks(uri)
        val outbounds = converted.optJSONArray("outbounds")
            ?: error("libXray не вернула список серверов.")
        require(outbounds.length() > 0) { "Подписка не содержит подходящего Xray-сервера." }
        return JSONObject(outbounds.getJSONObject(0).toString())
    }
}
