package org.neurocore.app.network.aisni

import android.content.Context
import java.io.File
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.zip.GZIPInputStream

object DomainListRepository {
    const val DEFAULT_PROXY_IP = "84.38.189.217"
    const val LIST_URL = "https://chimney.steep-man.ru/ai-sni-proxy/domains.txt"
    private const val MIN_DOMAINS = 20
    private const val FILE_NAME = "ai-sni-domains.txt"
    private const val PREFS = "ai_sni_proxy"

    data class Snapshot(val domains: Set<String>, val source: String, val updatedAt: Long)

    fun snapshot(context: Context): Snapshot {
        val file = File(context.filesDir, FILE_NAME)
        val saved = if (file.isFile) runCatching { sanitize(file.readText()) }.getOrNull() else null
        if (saved != null && saved.size >= MIN_DOMAINS) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return Snapshot(saved, prefs.getString("source", "Сохранённый список") ?: "Сохранённый список",
                prefs.getLong("updated_at", file.lastModified()))
        }
        val fallback = readBundled(context)
        persist(context, fallback, "Встроенный резервный список")
        return Snapshot(fallback, "Встроенный резервный список", file.lastModified())
    }

    @Synchronized
    fun refresh(context: Context): Snapshot {
        val connection = (URL(LIST_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12_000
            readTimeout = 18_000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "NeuroCore-AISNI/1.0")
            setRequestProperty("Accept", "text/plain")
        }
        try {
            connection.connect()
            check(connection.responseCode == HttpURLConnection.HTTP_OK) { "Сервер списка вернул HTTP ${connection.responseCode}" }
            val text = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    check(total <= 1_048_576) { "Список доменов превышает безопасный размер 1 MiB." }
                    output.write(buffer, 0, count)
                }
                output.toString("UTF-8")
            }
            val domains = sanitize(text)
            check(domains.size >= MIN_DOMAINS) { "Список выглядит неполным: найдено ${domains.size} доменов" }
            persist(context, domains, "Обновлён с сервера")
            return Snapshot(domains, "Обновлён с сервера", System.currentTimeMillis())
        } finally { connection.disconnect() }
    }

    fun proxyIp(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("proxy_ip", DEFAULT_PROXY_IP) ?: DEFAULT_PROXY_IP

    fun saveProxyIp(context: Context, value: String) {
        require(isValidIpv4(value)) { "Укажи корректный IPv4-адрес прокси." }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("proxy_ip", value).apply()
    }

    fun isValidIpv4(value: String): Boolean {
        val parts = value.trim().split('.')
        return parts.size == 4 && parts.all {
            it.isNotEmpty() && it.length <= 3 && it.all { digit -> digit in '0'..'9' } && it.toIntOrNull()?.let { n -> n in 0..255 } == true
        }
    }

    private fun readBundled(context: Context): Set<String> {
        val text = GZIPInputStream(context.assets.open("ai-sni-domains.txt.gz")).bufferedReader(Charsets.UTF_8).use { it.readText() }
        val domains = sanitize(text)
        check(domains.size >= MIN_DOMAINS) { "Встроенный список доменов повреждён." }
        return domains
    }

    private fun sanitize(text: String): Set<String> {
        val result = LinkedHashSet<String>()
        text.lineSequence().forEach { raw ->
            val line = raw.substringBefore('#').trim().trimEnd('.').lowercase(Locale.ROOT)
            if (line.isEmpty() || line.startsWith('.')) return@forEach
            if (line.length > 253 || line.split('.').any { label ->
                label.isEmpty() || label.length > 63 ||
                    !label.first().isLetterOrDigit() || !label.last().isLetterOrDigit() ||
                    label.any { c -> c.code > 127 || !(c.isLetterOrDigit() || c == '-') }
            }) return@forEach
            result.add(line)
        }
        return result
    }

    private fun persist(context: Context, domains: Set<String>, source: String) {
        val target = File(context.filesDir, FILE_NAME)
        val temp = File(context.filesDir, "$FILE_NAME.tmp")
        temp.writeText(domains.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
        java.nio.file.Files.move(temp.toPath(), target.toPath(),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("source", source).putLong("updated_at", System.currentTimeMillis()).apply()
    }
}
