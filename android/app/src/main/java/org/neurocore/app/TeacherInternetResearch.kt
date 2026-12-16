package org.neurocore.app

import android.text.Html
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Internet research for the Qwen teacher only. Searches the public web and Wikipedia.
 * NeuroCore's impulse brain does not receive direct network access.
 */
object TeacherInternetResearch {
    fun search(query: String, limit: Int = 6): String {
        val safeQuery = query.trim().take(240)
        if (safeQuery.isBlank()) return "Поисковый запрос пуст."
        val results = ArrayList<String>()
        runCatching { searchDuckDuckGo(safeQuery, limit.coerceIn(1, 8)) }.onSuccess { results.addAll(it) }
        runCatching { searchWikipedia(safeQuery, 3) }.onSuccess { results.addAll(it) }
        return if (results.isEmpty()) {
            "Интернет-поиск сейчас недоступен или не вернул подходящих источников. Не считай отсутствие результатов подтверждением ответа."
        } else results.distinct().take(limit.coerceIn(1, 8) + 3).joinToString("\n\n")
    }

    private fun searchDuckDuckGo(query: String, limit: Int): List<String> {
        val q = URLEncoder.encode(query, "UTF-8")
        val html = request(URL("https://html.duckduckgo.com/html/?q=$q"), 180_000)
        val options = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        val anchors = Regex("""<a[^>]*class=["'][^"']*result__a[^"']*["'][^>]*>.*?</a>""", options)
        val snippets = Regex("""<(?:a|div)[^>]*class=["'][^"']*result__snippet[^"']*["'][^>]*>.*?</(?:a|div)>""", options)
        val snippetTexts = snippets.findAll(html).map { cleanHtml(it.value).take(900) }.iterator()
        return anchors.findAll(html).take(limit).mapNotNull { match ->
            val tag = match.value
            val href = Regex("""href=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(tag)?.groupValues?.getOrNull(1)?.replace("&amp;", "&") ?: return@mapNotNull null
            val title = cleanHtml(tag).take(180)
            val snippet = if (snippetTexts.hasNext()) snippetTexts.next() else ""
            if (title.isBlank()) null else "Источник: веб-поиск DuckDuckGo — $title\nURL: $href\n$snippet"
        }.toList()
    }

    private fun searchWikipedia(query: String, limit: Int): List<String> {
        val q = URLEncoder.encode(query, "UTF-8")
        val url = URL("https://ru.wikipedia.org/w/api.php?action=query&list=search&srsearch=$q&srnamespace=0&srlimit=$limit&format=json")
        val hits = JSONObject(request(url, 120_000)).optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until hits.length()) {
            val title = hits.optJSONObject(i)?.optString("title").orEmpty().take(160)
            if (title.isBlank()) continue
            val encodedTitle = URLEncoder.encode(title, "UTF-8")
            val page = URL("https://ru.wikipedia.org/w/api.php?action=query&prop=extracts&exintro=1&explaintext=1&redirects=1&titles=$encodedTitle&format=json")
            val pages = JSONObject(request(page, 120_000)).optJSONObject("query")?.optJSONObject("pages") ?: continue
            val keys = pages.keys()
            if (!keys.hasNext()) continue
            val extract = pages.optJSONObject(keys.next())?.optString("extract").orEmpty()
                .replace(Regex("""\s+"""), " ").take(1200)
            if (extract.isNotBlank()) out.add("Источник: Русская Википедия — $title\nhttps://ru.wikipedia.org/wiki/" +
                URLEncoder.encode(title.replace(' ', '_'), "UTF-8") + "\n$extract")
        }
        return out
    }

    private fun cleanHtml(value: String): String =
        Html.fromHtml(value, Html.FROM_HTML_MODE_COMPACT).toString()
            .replace(Regex("""\s+"""), " ").trim()

    private fun request(url: URL, maxChars: Int): String {
        val c = url.openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 12_000
            c.readTimeout = 18_000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36 NeuroCoreTeacher/1.1")
            if (c.responseCode !in 200..299) error("HTTP " + c.responseCode)
            return c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText().take(maxChars) }
        } finally {
            c.disconnect()
        }
    }
}
