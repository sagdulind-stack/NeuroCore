package org.neurocore.app.network.aisni

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Imports HTTPS-hosted Xray-compatible share links.
 * Importing is deliberately separate from starting a tunnel: profiles are not
 * reported as connected until an Xray engine is bundled and started.
 */
object HttpsSubscriptionRepository {
    private const val PREFS = "neurocore_https_subscriptions"
    private const val KEY_ITEMS = "items"
    private const val MAX_BYTES = 2 * 1024 * 1024
    private val supportedSchemes = setOf("vless", "vmess", "trojan", "ss", "socks", "hy2", "hysteria2")

    data class Profile(val id: String, val name: String, val uri: String, val protocol: String)
    data class Subscription(val id: String, val url: String, val name: String, val updatedAt: Long, val profiles: List<Profile>)

    fun all(context: Context): List<Subscription> {
        return runCatching {
            val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_ITEMS, "[]") ?: "[]"
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                runCatching {
                    val item = array.getJSONObject(i)
                    val nodes = item.getJSONArray("profiles")
                    val profiles = (0 until nodes.length()).map { n ->
                        val node = nodes.getJSONObject(n)
                        Profile(
                            node.getString("id"),
                            node.getString("name"),
                            node.getString("uri"),
                            node.getString("protocol")
                        )
                    }
                    Subscription(
                        item.getString("id"),
                        item.getString("url"),
                        item.optString("name", "Подписка"),
                        item.optLong("updatedAt"),
                        profiles
                    )
                }.getOrNull()
            }
        }.getOrElse { emptyList() }
    }

    fun import(context: Context, rawUrl: String): Subscription {
        val url = URL(rawUrl.trim())
        require(url.protocol.equals("https", true)) { "Разрешены только HTTPS-ссылки." }
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "NeuroCore-Android/0.9")
            setRequestProperty("Accept", "text/plain, application/octet-stream, */*")
        }
        val body = try {
            connection.connect()
            require(connection.url.protocol.equals("https", true)) { "HTTPS-подписка перенаправила на небезопасный HTTP-адрес." }
            require(connection.responseCode in 200..299) { "Сервер подписки вернул HTTP ${connection.responseCode}." }
            require(connection.contentLengthLong <= MAX_BYTES || connection.contentLengthLong < 0) { "Подписка больше 2 МиБ." }
            connection.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(out.size() + count <= MAX_BYTES) { "Подписка больше 2 МиБ." }
                    out.write(buffer, 0, count)
                }
                out.toString(StandardCharsets.UTF_8.name())
            }
        } finally { connection.disconnect() }

        val decoded = decodeSubscription(body)
        val lines = decoded.lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("//") }
            .toList()
        val profiles = lines.mapNotNull { line ->
            val scheme = line.substringBefore("://", "").lowercase()
            if (scheme !in supportedSchemes) return@mapNotNull null
            val label = line.substringAfter('#', "").takeIf { it.isNotBlank() }
                ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }
                ?: "${scheme.uppercase()} сервер ${profilesIndexPlaceholder()}"
            Profile(UUID.randomUUID().toString(), label, line, scheme)
        }
        require(profiles.isNotEmpty()) { "В HTTPS-ответе не найдено поддерживаемых ссылок VLESS, VMess, Trojan, Shadowsocks, SOCKS или Hysteria2." }
        val old = all(context).firstOrNull { it.url == rawUrl.trim() }
        val subscription = Subscription(old?.id ?: UUID.randomUUID().toString(), rawUrl.trim(),
            url.host, System.currentTimeMillis(), profiles)
        val all = all(context).filterNot { it.id == subscription.id } + subscription
        val array = JSONArray()
        all.forEach { sub ->
            val item = JSONObject().put("id", sub.id).put("url", sub.url).put("name", sub.name).put("updatedAt", sub.updatedAt)
            val nodes = JSONArray()
            sub.profiles.forEach { p -> nodes.put(JSONObject().put("id", p.id).put("name", p.name).put("uri", p.uri).put("protocol", p.protocol)) }
            item.put("profiles", nodes)
            array.put(item)
        }
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_ITEMS, array.toString()).commit()) {
            "Не удалось сохранить подписку."
        }
        return subscription
    }

    fun remove(context: Context, id: String) {
        val remaining = all(context).filterNot { it.id == id }
        val array = JSONArray()
        remaining.forEach { sub ->
            val item = JSONObject().put("id", sub.id).put("url", sub.url).put("name", sub.name).put("updatedAt", sub.updatedAt)
            val nodes = JSONArray()
            sub.profiles.forEach { p -> nodes.put(JSONObject().put("id", p.id).put("name", p.name).put("uri", p.uri).put("protocol", p.protocol)) }
            item.put("profiles", nodes); array.put(item)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_ITEMS, array.toString()).apply()
    }

    private fun decodeSubscription(body: String): String {
        val trimmed = body.trim()
        if (trimmed.contains("://") && trimmed.lineSequence().any { it.substringBefore("://", "").lowercase() in supportedSchemes }) return trimmed
        val compact = trimmed.filterNot { it.isWhitespace() }
        val decoded = runCatching { String(Base64.decode(compact, Base64.DEFAULT), StandardCharsets.UTF_8) }.getOrNull()
        return if (decoded != null && decoded.contains("://")) decoded else trimmed
    }

    private fun profilesIndexPlaceholder(): String = "из подписки"
}
