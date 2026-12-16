package com.boox.agent.util

/**
 * Defuddle-style content extraction (https://github.com/kepano/defuddle),
 * ported as regex heuristics: strip non-content tags and elements whose
 * id/class match boilerplate patterns, pick the main content container, then
 * render readable markdown-ish text. Aim: fewer tokens to the LLM.
 */
object Defuddle {

    /** Elements removed outright (defuddle EXACT_SELECTORS subset). */
    private val DROP_TAGS = listOf(
        "script", "style", "noscript", "meta", "link", "template", "svg", "canvas",
        "iframe", "video", "audio", "form", "button", "input", "select", "textarea",
        "dialog", "nav", "footer", "header", "aside",
    )

    /** id/class substrings that mark boilerplate (defuddle PARTIAL_SELECTORS subset). */
    private val NOISE = Regex(
        "(?<![a-zA-Z])(?i:comments|comments-|-comments|comment-|addcomment|commentlist|comment-form|comment-body|" +
            "advert|ad-wrap|adbox|ad-|ads-|promo|sponsor|banner|" +
            "sidebar|side-nav|men(u|u)nav|navbar|subnav|social|share-|-share|share\\b|" +
            "subscribe|newsletter|cookie|modal|popup|lightbox|breadcrumb|pagination|" +
            "related|recommended|recirc|more-posts|read-next|breaking-news|" +
            "byline|author-bio|author-box|entry-meta|article-meta|post-meta|" +
            "tag-list|tags-|-tags|article-tag|paywall|toc\\b|table-of-contents|" +
            "toolbar|skip-link|sr-only|visually-hidden|screen-reader|login|signin|signup|pagetop|" +
            "register|language-|theme-|back-to-top|edit-link|discuss|marketing|about-author|" +
            "subtitle-text|date-text|cat-overlay|previousnext|previous[-_]next|(?<!footnote-)(?<!footnotes-)footer)(?![a-z])",
    )

    /** Section-heading phrases that mark a trailing/leading boilerplate block. */
    private val HEAD_NOISE = Regex(
        "(?i)\\b(related (posts|stories|articles|reading)|more (posts|stories|from)|" +
            "you (might|may) (like|enjoy|also)|subscribe|newsletter|follow (us|me)|" +
            "about the author|author bio|comments|leave a (reply|comment)|share (this|on))\\b",
    )

    /** id/class substrings that mark the main content container. */
    private val CONTENT_HINT = Regex(
        "(?i)(^|[^a-z0-9])(article-body|post-body|entry-body|post-content|entry-content|" +
            "article-content|main-content|markdown-body|prose|typography|read-?area|"
            + "post__content|post__body|entry__content)([^a-z0-9]|$)",
    )

    private val PRE_RE = Regex("(?is)<pre[^>]*>.*?</pre>")
    private val ATTR_RE = Regex("(?i)\\b(?:id|class)\\s*=\\s*\"([^\"]*)\"")

    /** Extract readable markdown-ish text from an HTML document. */
    fun extract(html: String): String {
        val (protected, pres) = protectPre(html)
        var s = pickMainContent(protected)
        s = removeHidden(s)
        s = removeLeadingNavList(s)
        s = removeDropTags(s)
        s = removeNoiseElements(s)
        s = removeLinkishBlocks(s)
        s = removeCustomNoiseTags(s)
        s = removeTrailingLegal(s)
        var text = toText(s)
        text = restorePre(text, pres)
        return text.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun removeHidden(html: String): String {
        var s = html
        val re = Regex(
            "(?is)<(div|section|aside|span|p|ul|ol|li|footer|header|nav|figure|img|iframe|template)\\b" +
                "[^>]*(?:style=\"[^\"]*(?:display:\\s*none|visibility:\\s*hidden)[^\"]*\"|aria-hidden=[\"']true[\"'])[^>]*>",
        )
        repeat(200) {
            val m = re.find(s) ?: return s
            val tag = m.groupValues[1]
            val close = matchingClose(s, tag, m.range.last + 1)
            s = if (close != null) s.removeRange(m.range.first, close + tag.length + 3) else s.removeRange(m.range)
        }
        return s
    }

    private val CUSTOM_NOISE = Regex("(?is)<(ads-[a-z-]+|[a-z][a-z0-9-]*breadcrumb[a-z0-9-]*)\\b")

    private fun removeCustomNoiseTags(html: String): String {
        var s = html
        repeat(50) {
            val m = CUSTOM_NOISE.find(s) ?: return s
            val tag = Regex("^<([a-z][^\\s>/]*)").find(m.value)!!.groupValues[1]
            val close = matchingClose(s, Regex.escape(tag), m.range.last + 1)
            s = if (close != null) s.removeRange(m.range.first, close + tag.length + 3) else s.removeRange(m.range)
        }
        return s
    }

    private val LEGAL = Regex("(?i)(re-use permitted|all rights reserved|copyright|\\u00a9|licensed under)")

    private fun removeTrailingLegal(html: String): String {
        var s = html
        repeat(3) {
            val ps = Regex("(?is)<p\\b[^>]*>((?:(?!<p\\b|</p>).)*)").findAll(s).toList()
            val last = ps.lastOrNull() ?: return s
            val suffix = s.substring(last.range.last + 1).replace(Regex("(?s)<[^>]*>"), "")
            if (!suffix.isBlank() || !LEGAL.containsMatchIn(inline(last.groupValues[1]))) return s
            s = s.removeRange(last.range)
        }
        return s
    }

    /** Drop a leading all-links/short-items list before the first paragraph (breadcrumbs). */
    private fun removeLeadingNavList(html: String): String {
        val ul = Regex("(?is)<ul\\b[^>]*>").find(html) ?: return html
        val p = Regex("(?is)<p\\b").find(html)?.range?.first ?: Int.MAX_VALUE
        if (ul.range.first > p) return html
        val close = matchingClose(html, "ul", ul.range.last + 1) ?: return html
        val inner = html.substring(ul.range.last + 1, close)
        val items = Regex("(?is)<li\\b[^>]*>(.*?)</li>").findAll(inner).map { it.groupValues[1] }.toList()
        if (items.isEmpty() || items.size > 8) return html
        val texts = items.map { inline(it).trim() }
        if (texts.any { it.length > 60 }) return html
        val linky = items.count { Regex("(?is)<a\\b").containsMatchIn(it) || it.trim().length < 40 }
        if (linky < items.size) return html
        return html.removeRange(ul.range.first, close + 4)
    }

    /** Remove single-link paragraphs and a trailing link-dense block (related/tag links). */
    private fun removeLinkishBlocks(html: String): String {
        var s = html
        repeat(8) {
            val ps = Regex("(?is)<p\\b[^>]*>((?:(?!<p\\b|</p>).)*)").findAll(s).toList()
            if (ps.isEmpty()) return s
            var hit: IntRange? = null
            for (p in ps) {
                val inner = p.groupValues[1]
                val total = collapsed(inner).length
                if (total == 0 || total > 300) continue
                val links = Regex("(?is)<a\\b[^>]*>(.*?)</a>").findAll(inner).toList()
                if (links.isEmpty()) continue
                val linkLen = links.sumOf { collapsed(it.groupValues[1]).length }
                val suffix = s.substring(p.range.last + 1).replace(Regex("(?s)<[^>]*>"), "")
                val wholeDoc = ps.last() == p && suffix.isBlank()
                val singleLink = links.size == 1 && linkLen >= total - 2
                if (singleLink || (wholeDoc && linkLen.toDouble() / total >= 0.7)) {
                    hit = p.range
                    break
                }
            }
            if (hit == null) return s
            s = s.removeRange(hit)
        }
        return s
    }

    // --- selection -----------------------------------------------------------

    private fun pickMainContent(html: String): String {
        for (tag in listOf("article", "main")) {
            rangeOf(html, tag)?.let { (start, end) ->
                if (visibleLength(html.substring(start, end)) > 500) return html.substring(start, end)
            }
        }
        var best: Pair<Int, Int>? = null
        var bestLen = 0
        for (m in Regex("(?is)<div\\b[^>]*>").findAll(html)) {
            val attrs = ATTR_RE.findAll(m.value).joinToString(" ") { it.groupValues[1] }
            if (!CONTENT_HINT.containsMatchIn(attrs)) continue
            val close = matchingClose(html, "div", m.range.last + 1) ?: continue
            val len = visibleLength(html.substring(m.range.last + 1, close))
            if (len > bestLen) {
                bestLen = len
                best = m.range.last + 1 to close
            }
        }
        best?.let { (s, e) -> if (bestLen > 500) return html.substring(s, e) }
        return bodyOf(html)
    }

    private fun bodyOf(html: String): String =
        rangeOf(html, "body")?.let { (s, e) -> html.substring(s, e) } ?: html

    /** Inner range (after open tag, before close tag) of the first <tag> element. */
    private fun rangeOf(html: String, tag: String): Pair<Int, Int>? {
        val open = Regex("(?is)<$tag\\b[^>]*>").find(html) ?: return null
        val close = matchingClose(html, tag, open.range.last + 1) ?: return null
        return open.range.last + 1 to close
    }

    /** Index of the matching `</tag>` given position after an opening tag. */
    private fun matchingClose(html: String, tag: String, from: Int): Int? {
        val re = Regex("(?is)<$tag\\b[^>]*/?>|</$tag\\s*>")
        var depth = 1
        for (m in re.findAll(html, from)) {
            if (m.value.endsWith("/>")) continue
            depth += if (m.value.startsWith("</")) -1 else 1
            if (depth == 0) return m.range.first
        }
        return null
    }

    // --- removal -------------------------------------------------------------

    private fun removeDropTags(html: String): String {
        var s = html
        for (tag in DROP_TAGS) {
            s = removeTag(s, tag)
        }
        return s
    }

    private val VOID_TAGS = setOf("input", "meta", "link", "img", "br", "hr", "source")

    private fun removeTag(html: String, tag: String): String {
        var s = html
        val openRe = Regex("(?is)<$tag\\b[^>]*>")
        while (true) {
            val open = openRe.find(s) ?: break
            if (tag in VOID_TAGS || open.value.endsWith("/>")) {
                s = s.removeRange(open.range)
                continue
            }
            val close = matchingClose(s, tag, open.range.last + 1)
            s = if (close != null) s.removeRange(open.range.first, close + tag.length + 3)
            else s.removeRange(open.range)
        }
        return s
    }

    private fun removeNoiseElements(html: String): String {
        var s = html
        val candidate = Regex("(?is)<(div|section|span|ul|ol|figure|p|aside|nav|footer|header)\\b[^>]*>")
        repeat(300) {
            val preRanges = PRE_RE.findAll(s).map { it.range }.toList()
            val m = candidate.findAll(s).firstOrNull { el ->
                if (preRanges.any { el.range.first in it }) return@firstOrNull false
                val tag = el.groupValues[1]
                val close = matchingClose(s, tag, el.range.last + 1)
                if (close != null && close - el.range.first > s.length * 0.6) return@firstOrNull false
                val attrs = ATTR_RE.findAll(el.value).joinToString(" ") { it.groupValues[1] }
                if (NOISE.containsMatchIn(attrs)) return@firstOrNull true
                if (tag != "div" && tag != "section") return@firstOrNull false
                if (close == null) return@firstOrNull false
                val head = Regex("(?is)<h[1-6][^>]*>(.*?)</h[1-6]>").find(s, el.range.last + 1)
                head != null && head.range.first < el.range.last + 2000 &&
                    (HEAD_NOISE.containsMatchIn(inline(head.groupValues[1])) ||
                        NOISE.containsMatchIn(ATTR_RE.findAll(head.value).joinToString(" ") { it.groupValues[1] }))
            } ?: return s
            val tag = m.groupValues[1]
            val close = matchingClose(s, tag, m.range.last + 1)
            s = if (close != null) s.removeRange(m.range.first, close + tag.length + 3)
            else s.removeRange(m.range)
        }
        return s
    }

    // --- text conversion -----------------------------------------------------

    private fun toText(html: String): String {
        var s = html
        s = Regex("(?is)<h([1-6])[^>]*>(.*?)</h\\1>").replace(s) { m ->
            "\n\n" + "#".repeat(m.groupValues[1].toInt().coerceIn(2, 6)) + " " + inline(m.groupValues[2]) + "\n\n"
        }
        s = s.replace(Regex("(?is)<(p|div|section|article|blockquote|tr|ul|ol|figure)[^>]*>"), "\n")
        s = s.replace(Regex("(?is)</(p|div|section|article|blockquote|tr|ul|ol|figure)>"), "\n")
        s = s.replace(Regex("(?is)<blockquote[^>]*>"), "\n> ")
        s = s.replace(Regex("(?is)<li[^>]*>"), "\n- ")
        s = s.replace(Regex("(?is)<br[^>]*>"), "\n")
        s = s.replace(Regex("(?is)<td[^>]*>"), " | ")
        s = Regex("(?is)<a\\b[^>]*>(.*?)</a>").replace(s) { inline(it.groupValues[1]) }
        s = Regex("(?is)<sup[^>]*>.*?</sup>").replace(s, " ")
        s = Regex("(?is)<img\\b[^>]*\\balt=\"([^\"]*)\"[^>]*>").replace(s) {
            if (it.groupValues[1].isNotBlank()) "[${it.groupValues[1].trim()}]" else " "
        }
        s = Regex("(?is)<img\\b[^>]*>").replace(s, " ")
        s = inline(s)
        return s.replace(Regex("[ \u00a0]+"), " ").replace(Regex("\n *"), "\n").trim()
    }

    private fun collapsed(html: String): String = inline(html).replace(Regex("\\s+"), " ").trim()

    private fun inline(html: String): String {
        var s = Regex("(?is)<(strong|b)\\b[^>]*>(.*?)</\\1>").replace(html) { "**" + it.groupValues[2].trim() + "**" }
        s = Regex("(?is)<(em|i)\\b[^>]*>(.*?)</\\1>").replace(s) { "*" + it.groupValues[2].trim() + "*" }
        s = Regex("(?is)<code\\b[^>]*>(.*?)</code>").replace(s) { "`" + it.groupValues[1].trim() + "`" }
        s = s.replace(Regex("(?s)<[^>]*>"), "")
        return decodeEntities(s)
    }

    private val namedEntities = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
        "nbsp" to " ", "ndash" to "–", "mdash" to "—", "hellip" to "…",
        "rsquo" to "’", "lsquo" to "‘", "rdquo" to "”", "ldquo" to "“",
        "middot" to "·", "bull" to "•", "copy" to "©", "reg" to "®", "trade" to "™",
    )

    internal fun decodeEntities(s: String): String {
        var out = s
        for ((k, v) in namedEntities) out = out.replace("&$k;", v)
        return Regex("&#(x?)([0-9a-fA-F]+);").replace(out) { m ->
            runCatching {
                val cp = if (m.groupValues[1] == "x") m.groupValues[2].toInt(16) else m.groupValues[2].toInt()
                String(Character.toChars(cp))
            }.getOrDefault(m.value)
        }
    }

    private fun visibleLength(html: String): Int =
        html.replace(Regex("(?s)<[^>]*>"), "").replace(Regex("\\s"), "").length

    // --- pre protection ------------------------------------------------------

    private fun protectPre(html: String): Pair<String, List<String>> {
        val pres = ArrayList<String>()
        val out = StringBuilder()
        var last = 0
        for (m in PRE_RE.findAll(html)) {
            out.append(html, last, m.range.first)
            out.append("\u0001PRE").append(pres.size).append("\u0001")
            pres.add(m.value)
            last = m.range.last + 1
        }
        out.append(html, last, html.length)
        return out.toString() to pres
    }

    private fun restorePre(text: String, pres: List<String>): String {
        var out = text
        pres.forEachIndexed { i, pre ->
            val inner = Regex("(?is)<pre[^>]*>(.*)</pre>").find(pre)?.groupValues?.get(1) ?: ""
            val code = inline(inner).replace("\r", "")
            out = out.replace("\u0001PRE$i\u0001", "\n```\n" + code.trim() + "\n```\n")
        }
        return out
    }
}
