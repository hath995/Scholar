package com.boox.agent.tools

import com.boox.agent.agent.Tool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLDecoder
import java.util.zip.GZIPInputStream

/**
 * Web search (DuckDuckGo lite endpoint, no API key) and page retrieval with
 * HTML-to-text extraction.
 */
class WebTool : Tool {

    override val name = "web"
    override val description =
        "Internet access. action one of: " +
            "search {query, count?} (web search results with titles, URLs, snippets); " +
            "fetch {url, max_chars?} (download a page and return its readable text). " +
            "Use search to find URLs, then fetch to read them.";

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put(
                    "action",
                    JSONObject().put("type", "string").put("enum", JSONArray(listOf("search", "fetch"))),
                )
                .put("query", JSONObject().put("type", "string"))
                .put("url", JSONObject().put("type", "string"))
                .put("count", JSONObject().put("type", "integer"))
                .put("max_chars", JSONObject().put("type", "integer")),
        )
        .put("required", JSONArray(listOf("action")))

    override suspend fun run(argumentsJson: String): String {
        val args = runCatching { JSONObject(argumentsJson) }.getOrElse { JSONObject() }
        return runCatching {
            when (args.optString("action")) {
                "search" -> {
                    val q = args.optString("query")
                    if (q.isBlank()) return "query required"
                    val count = args.optInt("count", 8).coerceIn(1, 15)
                    search(q, count)
                }
                "fetch" -> {
                    val url = args.optString("url")
                    if (url.isBlank()) return "url required"
                    fetch(url, args.optInt("max_chars", DEFAULT_FETCH_CHARS).coerceIn(500, 40_000))
                }
                else -> "unknown action: ${args.optString("action")}"
            }
        }.getOrElse { "failed: ${it.javaClass.simpleName}: ${it.message}" }
    }

    private suspend fun search(query: String, count: Int): String = withContext(Dispatchers.IO) {
        val html = get("https://lite.duckduckgo.com/lite/?q=" + java.net.URLEncoder.encode(query, "UTF-8"))
        val results = parseLite(html).take(count)
        if (results.isEmpty()) "no results for '$query'" else results.mapIndexed { i, r ->
            "${i + 1}. ${r.first}\n   ${r.second}\n   ${r.third}"
        }.joinToString("\n")
    }

    private suspend fun fetch(url: String, maxChars: Int): String = withContext(Dispatchers.IO) {
        requirePublicHttpUrl(url)
        val (bytes, contentType) = getBytes(url)
        val body = bytes.toString(Charsets.UTF_8)
        val text = if (contentType.contains("html") || body.trimStart().startsWith("<")) {
            val extracted = com.boox.agent.util.Defuddle.extract(body)
            if (extracted.length >= 200) extracted else htmlToText(body)
        } else body.trim()
        val out = text.replace(Regex("\n{3,}"), "\n\n").trim()
        if (out.length <= maxChars) out else out.take(maxChars) + "\n[... truncated at $maxChars chars]"
    }

    companion object {
        private const val UA =
            "Mozilla/5.0 (X11; Linux x86_64) BooxAgent/1.0 (e-reader assistant; +https://github.com)"
        private const val DEFAULT_FETCH_CHARS = 12000

        /** Parse DuckDuckGo lite result rows: link, snippet. */
        fun parseLite(html: String): List<Triple<String, String, String>> {
            val out = ArrayList<Triple<String, String, String>>()
            val linkRe = Regex(
                "<a[^>]+rel=[\"']nofollow[\"'][^>]+href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
                RegexOption.IGNORE_CASE,
            )
            val snippetRe = Regex(
                "class=[\"']result-snippet[\"'][^>]*>(.*?)</td>",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
            )
            val snippets = snippetRe.findAll(html).map { stripTags(it.groupValues[1]) }.toList()
            var i = 0
            for (m in linkRe.findAll(html)) {
                val raw = m.groupValues[1]
                val url = decodeResultUrl(raw) ?: continue
                val title = stripTags(m.groupValues[2])
                if (title.isBlank()) continue
                out.add(Triple(title, url, snippets.getOrNull(i).orEmpty()))
                i++
                if (out.size >= 15) break
            }
            return out
        }

        /** DDG wraps results as //duckduckgo.com/l/?uddg=<encoded>&rut=... */
        fun decodeResultUrl(href: String): String? {
            val href1 = if (href.startsWith("//")) "https:$href" else href
            return runCatching {
                val u = URL(href1)
                if (u.host.endsWith("duckduckgo.com") && u.query != null) {
                    val q = u.query.split('&').firstOrNull { it.startsWith("uddg=") }?.substringAfter("uddg=")
                    q?.let { URLDecoder.decode(it, "UTF-8") }
                } else {
                    href1
                }
            }.getOrNull()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        }

        /** Rough but robust HTML -> readable text. */
        fun htmlToText(html: String): String {
            var s = html.replace(Regex("(?is)<(script|style|noscript|svg|head)[^>]*>.*?</\\1>"), " ")
            s = s.replace(Regex("(?is)<br[^>]*|</(p|div|li|h[1-6]|tr|section|article)>"), "\n")
            s = s.replace(Regex("(?is)<li[^>]*>"), "\n- ")
            s = s.replace(Regex("(?is)<[^>]+>"), " ")
            s = decodeEntities(s)
            return s.replace(Regex("[ \t\u00a0]+"), " ").replace(Regex("\n *"), "\n").trim()
        }

        private val namedEntities = mapOf(
            "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
            "nbsp" to " ", "ndash" to "–", "mdash" to "—", "hellip" to "…",
            "rsquo" to "’", "lsquo" to "‘", "rdquo" to "”", "ldquo" to "“",
            "middot" to "·", "bull" to "•", "copy" to "©", "reg" to "®", "trade" to "™",
        )

        fun decodeEntities(s: String): String {
            var out = s
            for ((k, v) in namedEntities) out = out.replace("&$k;", v)
            out = Regex("&#(x?)([0-9a-fA-F]+);").replace(out) { m ->
                runCatching {
                    val hex = m.groupValues[1] == "x"
                    val cp = if (hex) m.groupValues[2].toInt(16) else m.groupValues[2].toInt()
                    String(Character.toChars(cp))
                }.getOrDefault(m.value)
            }
            return out
        }

        private fun stripTags(s: String): String =
            decodeEntities(s.replace(Regex("(?s)<[^>]*>"), "")).replace(Regex("\\s+"), " ").trim()

        fun get(url: String): String = getBytes(url).first.toString(Charsets.UTF_8)

        /** Reject non-http schemes and non-public hosts (basic SSRF guard). */
        fun requirePublicHttpUrl(url: String) {
            val u = URL(url)
            require(u.protocol == "http" || u.protocol == "https") { "only http/https URLs are allowed" }
            val ip = runCatching { InetAddress.getByName(u.host) }.getOrNull()
            if (ip != null) {
                require(!ip.isLoopbackAddress && !ip.isSiteLocalAddress && !ip.isLinkLocalAddress) {
                    "local/private URLs are not allowed"
                }
            }
        }

        fun getBytes(url: String, redirectsLeft: Int = 3): Pair<ByteArray, String> {
            requirePublicHttpUrl(url)
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,text/plain,*/*")
            conn.setRequestProperty("Accept-Encoding", "gzip")
            val code = conn.responseCode
            if (code in 300..399 && redirectsLeft > 0) {
                val loc = conn.getHeaderField("Location") ?: error("redirect without Location")
                val next = URL(URL(url), loc).toString()
                conn.disconnect()
                return getBytes(next, redirectsLeft - 1)
            }
            if (code !in 200..299) error("HTTP $code for $url")
            val raw = conn.inputStream
            val ins = if (conn.contentEncoding == "gzip") GZIPInputStream(raw) else raw
            val bytes = ins.use { it.readBytes().let { b -> if (b.size > MAX_BYTES) b.copyOf(MAX_BYTES) else b } }
            return bytes to conn.contentType.orEmpty()
        }

        private const val MAX_BYTES = 2_000_000
    }
}
