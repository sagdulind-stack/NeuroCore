package org.neurocore.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Retrieves public reference extracts for the Qwen teacher. NeuroCore does not receive web pages directly. */
object TeacherInternetResearch {
    fun search(query: String, limit: Int = 6): String = runCatching {
        val q = URLEncoder.encode(query.trim().take(240), "UTF-8")
        val url = URL("https://ru.wikipedia.org/w/api.php?action=query&list=search&srsearch=" + q + "&srnamespace=0&srlimit=" + limit.coerceIn(1,8) + "&format=json")
        val hits = JSONObject(request(url)).optJSONObject("query")?.optJSONArray("search")
            ?: return@runCatching "Интернет-источники не найдены."
        val out = ArrayList<String>()
        for (i in 0 until hits.length()) {
            val title = hits.optJSONObject(i)?.optString("title").orEmpty().take(160)
            if (title.isBlank()) continue
            val encodedTitle = URLEncoder.encode(title, "UTF-8")
            val page = URL("https://ru.wikipedia.org/w/api.php?action=query&prop=extracts&exintro=1&explaintext=1&redirects=1&titles=" + encodedTitle + "&format=json")
            val pages = JSONObject(request(page)).optJSONObject("query")?.optJSONObject("pages") ?: continue
            val keys = pages.keys()
            if (!keys.hasNext()) continue
            val extract = pages.optJSONObject(keys.next())?.optString("extract").orEmpty()
                .replace(Regex("\\s+"), " ").take(1300)
            if (extract.isNotBlank()) out.add("Источник: Русская Википедия — " + title + "\n" + extract)
        }
        if (out.isEmpty()) "Источники не вернули текст." else out.joinToString("\n\n")
    }.getOrElse { "Интернет-справка временно недоступна: " + (it.message ?: "ошибка сети") }

    private fun request(url: URL): String {
        val c = url.openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 12000
            c.readTimeout = 18000
            c.setRequestProperty("User-Agent", "NeuroCoreTeacher/1.0")
            if (c.responseCode !in 200..299) error("HTTP " + c.responseCode)
            return c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText().take(120000) }
        } finally { c.disconnect() }
    }
}
