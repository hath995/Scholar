package com.boox.agent

import com.boox.agent.util.Defuddle
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStreamReader

/**
 * Parity suite against the upstream Defuddle test fixtures
 * (https://github.com/kepano/defuddle, MIT). For each fixture we derive two
 * checks from Defuddle's own expected markdown output:
 *
 *  - retention: sentences Defuddle kept must also appear in our extraction
 *  - removal: boilerplate sentences Defuddle dropped must be absent from ours
 *
 * Our port is a heuristic subset of the upstream TS pipeline, so thresholds
 * allow for formatting differences while catching real regressions.
 */
class DefuddleFixturesTest {

    private data class Fixture(val name: String, val minRetention: Double, val maxRemovedKeptFrac: Double)

    // Curated subset: content-extraction-relevant fixtures from the upstream suite.
    private val fixtures = listOf(
        Fixture("general--daringfireball.net-2025-02-the_iphone_16e", 0.85, 0.15),
        Fixture("general--stephango.com-buy-wisely", 0.85, 0.15),
        Fixture("general--substack-app", 0.8, 0.35),
        Fixture("general--scp-wiki.wikidot.com-scp-9935", 0.80, 0.20),
        Fixture("general--multi-article-portfolio", 0.70, 0.30),
        Fixture("general--news.ycombinator.com-item-id=12345678", 0.7, 0.55),
        Fixture("general--lesswrong.com-s-N7nDePaNabJdnbXeE-p-vJFdjigzmcXMhNTsx", 0.8, 0.45),
        Fixture("content-patterns--leading-breadcrumb", 0.85, 0.10),
        Fixture("content-patterns--table-of-contents", 0.85, 0.10),
        Fixture("content-patterns--trailing-related-posts", 0.85, 0.10),
        Fixture("content-patterns--trailing-subscribe-after-footnotes", 0.85, 0.10),
        Fixture("content-patterns--iso-date-and-read-time", 0.85, 0.10),
        Fixture("content-patterns--non-semantic-hero-header", 0.85, 0.5),
        Fixture("content-patterns--social-counter-link", 0.85, 0.10),
        Fixture("content-patterns--heading-introduced-list", 0.85, 0.20),
        Fixture("codeblocks--rouge-linenums", 0.75, 0.30),
        Fixture("codeblocks--hljs-header", 0.75, 0.30),
        Fixture("elements--br-between-blocks", 0.85, 0.20),
        Fixture("elements--empty-p-br", 0.85, 0.20),
        Fixture("elements--nbsp-handling", 0.85, 0.20),
        Fixture("elements--figure-content-wrapper", 0.80, 0.20),
        Fixture("elements--bootstrap-alerts", 0.85, 0.20),
        Fixture("scoring--related-posts-byline", 0.85, 0.10),
        Fixture("scoring--table-with-links", 0.85, 0.10),
        Fixture("hidden--nodes", 0.85, 0.10),
        Fixture("hidden--visibility", 0.85, 0.10),
        Fixture("selectors--arm-newsroom", 0.8, 0.4),
        Fixture("selectors--logo-substring-wrapper", 0.80, 0.15),
        Fixture("headings--fragment-url-not-permalink", 0.85, 0.20),
        Fixture("headings--permalink-title-match", 0.85, 0.20),
        Fixture("headings--testid-article-header", 0.85, 0.20),
    )

    @Test
    fun fixtureParity() {
        val failures = fixtures.mapNotNull { f ->
            runCatching { check(f) }.getOrElse {
                "  ${f.name}: error ${it} @ ${it.stackTrace.take(10).joinToString(" <- ")}"
            }.takeIf { it.isNotEmpty() }
        }
        assertTrue("fixture parity failures:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    /** Returns "" on pass, otherwise a failure report. */
    private fun check(f: Fixture): String {
        val html = load("/defuddle/${f.name}.html")
        val expectedMd = stripPreamble(load("/defuddle/${f.name}.md"))
        val out = Defuddle.extract(html)
        val outNorm = norm(out)
        val expNorm = norm(stripMd(expectedMd))

        val keep = sentences(stripMd(expectedMd))
        val kept = keep.count { norm(it) in outNorm }
        val retention = if (keep.isEmpty()) 1.0 else kept.toDouble() / keep.size

        val htmlText = norm(Defuddle.decodeEntities(visibleText(html)))
        val removedSamples = sentences(visibleText(html))
            .map { norm(it).replace(Regex("^(?:\\d+ )+"), "") }
            .distinct()
            .filter { it !in expNorm }
            .sortedByDescending { it.length }
            .take(20)
        val leaked = removedSamples.count { it in outNorm }
        val leakFrac = if (removedSamples.isEmpty()) 0.0 else leaked.toDouble() / removedSamples.size

        val problems = ArrayList<String>()
        if (keep.isNotEmpty() && retention < f.minRetention) {
            val miss = keep.filter { norm(it) !in outNorm }.take(2).joinToString(" | ") { it.take(70) }
            problems += "retention ${(retention * 100).toInt()}% < ${(f.minRetention * 100).toInt()}%; missing e.g. $miss"
        }
        if (removedSamples.isNotEmpty() && leakFrac > f.maxRemovedKeptFrac) {
            val leak = removedSamples.filter { it in outNorm }.take(2).joinToString(" | ") { it.take(70) }
            problems += "kept boilerplate ${(leakFrac * 100).toInt()}% > ${(f.maxRemovedKeptFrac * 100).toInt()}%; e.g. $leak"
        }
        if (keep.isNotEmpty() && kept == 0) {
            problems += "zero retention — output was: ${out.take(300).replace("\n", " ")}"
        }
        return if (problems.isEmpty()) "" else "  ${f.name}: " + problems.joinToString("; ")
    }

    private fun load(path: String): String =
        InputStreamReader(javaClass.getResourceAsStream(path) ?: error("missing $path"), Charsets.UTF_8)
            .use { it.readText() }

    private fun stripPreamble(md: String): String =
        Regex("(?s)^\\s*```json.*?```\\s*").replace(md, "")

    private fun stripMd(md: String): String {
        var s = md
        s = Regex("(?s)```.*?```").replace(s) { " " + it.value.removeSurrounding("```").removePrefix("kotlin").removePrefix("bash").removePrefix("python").removePrefix("js").removePrefix("html").removePrefix("sh") + " " }
        s = s.replace(Regex("\\[\\^[^]]*\\]"), " ")
        s = s.replace(Regex("!?\\[([^]]*)]\\(([^)]*)\\)")) { m ->
            if (m.groupValues[1].isNotBlank()) m.groupValues[1] else " "
        }
        s = Regex("(?m)^\\s*(#{1,6}|>|-)\\s+").replace(s, " ")
        s = s.replace("*", " ").replace("`", " ").replace("|", " ")
        return s
    }

    private fun visibleText(html: String): String {
        var s = Regex("(?is)<(script|style|head|noscript|template|svg|textarea|select)[^>]*>.*?</\\1>").replace(html, " ")
        s = Regex("(?is)<sup[^>]*>.*?</sup>").replace(s, " ")
        s = Regex("(?is)<a\\s+[^>]*href=[\"']#[^\"']*[\"'][^>]*>(?:\\d+|\\^\\d+|↩|\\[\\d+\\])</a>").replace(s, " ")
        s = s.replace(Regex("(?is)</(p|div|li|h[1-6]|tr|ul|ol|section|article|blockquote)>"), "\n")
        s = s.replace(Regex("(?is)<[^>]*>"), " ")
        return Defuddle.decodeEntities(s)
    }

    private fun sentences(text: String): List<String> =
        text.split(Regex("[.!?:;]\\s+|\n"))
            .map { it.trim() }
            .filter { it.split(Regex("\\s+")).size >= 6 }
            .distinct()

    private fun norm(s: String): String =
        s.lowercase().replace(Regex("[^a-z0-9 ]+"), " ").replace(Regex("\\s+"), " ").trim()
}
