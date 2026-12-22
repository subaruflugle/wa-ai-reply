package com.subaruflugle.waaireply

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Finds the real link when a message asks about a website, so the reply carries the URL
 * instead of a description. Uses the message's own URL when there is one, otherwise a
 * public search page; no API key is involved.
 */
object LinkFinder {

    private val URL_RE = Regex("(https?://[^\\s<>\"']+|www\\.[^\\s<>\"']+|[A-Za-z0-9-]+\\.(com|net|org|io|dev|app|me|co|ai|info|site|xyz|tv|store|shop)(/[^\\s<>\"']*)?)", RegexOption.IGNORE_CASE)

    private val ASK_WORDS = listOf(
        "لينك", "رابط", "الموقع", "موقع", "صفحه", "صفحة", "ويب سايت", "سايت",
        "link", "url", "website", "site", "web page", "app", "تطبيق", "ابلكيشن"
    )

    fun asksForSite(message: String): Boolean {
        val lower = message.lowercase()
        if (URL_RE.containsMatchIn(message)) return true
        return ASK_WORDS.any { lower.contains(it) }
    }

    fun directUrl(message: String): String? {
        val match = URL_RE.find(message) ?: return null
        var raw = match.value.trim().trimEnd('.', ',', '،', ')', ']')
        if (!raw.startsWith("http", ignoreCase = true)) raw = "https://" + raw
        return raw
    }

    suspend fun lookup(context: Context, message: String): String? = withContext(Dispatchers.IO) {
        directUrl(message) ?: search(message)
    }

    private fun search(message: String): String? {
        val query = message.replace(Regex("\\s+"), " ").trim().take(180)
        if (query.isBlank()) return null
        var conn: HttpURLConnection? = null
        try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = URL("https://html.duckduckgo.com/html/?q=" + encoded)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 20000
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
                )
                setRequestProperty("Accept-Language", "ar,en;q=0.8")
            }
            if (conn.responseCode !in 200..299) return null
            val html = conn.inputStream.bufferedReader().use(BufferedReader::readText)
            return firstResult(html)
        } catch (t: Throwable) {
            return null
        } finally {
            conn?.disconnect()
        }
    }

    private fun firstResult(html: String): String? {
        val re = Regex("href=\"(https?://[^\"]*uddg=[^\"]+)\"", RegexOption.IGNORE_CASE)
        for (match in re.findAll(html)) {
            val href = match.groupValues[1]
            val index = href.indexOf("uddg=")
            if (index < 0) continue
            var target = href.substring(index + 5)
            val amp = target.indexOf('&')
            if (amp >= 0) target = target.substring(0, amp)
            val decoded = try {
                URLDecoder.decode(target, "UTF-8")
            } catch (t: Throwable) {
                continue
            }
            if (decoded.startsWith("http") && !decoded.contains("duckduckgo.com")) return decoded
        }
        return null
    }
}
