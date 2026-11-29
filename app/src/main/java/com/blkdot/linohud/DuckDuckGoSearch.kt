package com.blkdot.linohud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Lightweight public web search. Only the user's search query is sent to DuckDuckGo;
 * model inference and the rest of the conversation remain on-device.
 */
class DuckDuckGoSearch {
    suspend fun search(query: String, limit: Int = 5): List<WebSearchResult> =
        withContext(Dispatchers.IO) {
            val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.name())
            val document = Jsoup.connect("https://html.duckduckgo.com/html/?q=$encoded")
                .userAgent("Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
                .header("Accept-Language", "es-ES,es;q=0.9,en;q=0.6")
                .timeout(15_000)
                .get()

            document.select(".result").mapNotNull { element ->
                val titleElement = element.selectFirst(".result__a") ?: return@mapNotNull null
                val title = titleElement.text().trim()
                val rawUrl = titleElement.attr("href").ifBlank { titleElement.absUrl("href") }
                val url = unwrapRedirect(rawUrl)
                val snippet = element.selectFirst(".result__snippet")?.text()?.trim().orEmpty()

                if (title.isBlank() || url.isBlank() || snippet.isBlank()) null
                else WebSearchResult(title, url, snippet.take(700))
            }
                .distinctBy { it.url }
                .take(limit.coerceIn(1, 10))
        }

    private fun unwrapRedirect(raw: String): String {
        val absolute = if (raw.startsWith("//")) "https:$raw" else raw
        if (absolute.startsWith("http://") || absolute.startsWith("https://")) {
            val marker = "uddg="
            val index = absolute.indexOf(marker)
            if (index >= 0) {
                val encoded = absolute.substring(index + marker.length).substringBefore('&')
                return runCatching {
                    URLDecoder.decode(encoded, StandardCharsets.UTF_8.name())
                }.getOrDefault(absolute)
            }
            return absolute
        }
        return ""
    }
}
