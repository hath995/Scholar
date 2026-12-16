package com.boox.agent

import com.boox.agent.util.Defuddle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefuddleTest {

    private val page = """
        <html><head><title>Test</title><script>tracking()</script><style>p{}</style></head>
        <body>
        <header class="site-header"><a href="/">Home</a><nav><a href="/a">Alpha nav link</a></nav></header>
        <div id="main-content">
          <article>
            <h1>Big Title</h1>
            <p class="article-meta">By Someone, Oct 5</p>
            <p>The main paragraph with <strong>bold</strong> and a <a href="https://x.test">link here</a>.</p>
            <ul><li>first point</li><li>second point</li></ul>
            <pre>val x = 1
println(x)</pre>
            <p>Wraps up with <em>emphasis</em>.</p>
          </article>
          <div class="comments-section"><p>spam comment here</p></div>
        </div>
        <aside class="sidebar">Related: cat videos</aside>
        <footer>© Site footer text</footer>
        </body></html>
    """.trimIndent()

    @Test
    fun keepsArticleContent() {
        val out = Defuddle.extract(page)
        assertTrue(out.contains("main paragraph"))
        assertTrue(out.contains("**bold**"))
        assertTrue(out.contains("link here"))
        assertTrue(out.contains("- first point"))
        assertTrue(out.contains("println(x)"))
        assertTrue(out.contains("*emphasis*"))
    }

    @Test
    fun dropsBoilerplate() {
        val out = Defuddle.extract(page)
        assertFalse(out.contains("tracking"))
        assertFalse(out.contains("Alpha nav link"))
        assertFalse(out.contains("spam comment"))
        assertFalse(out.contains("cat videos"))
        assertFalse(out.contains("Site footer text"))
        assertFalse(out.contains("By Someone"))
    }

    @Test
    fun headingBecomesMarkdown() {
        val out = Defuddle.extract(page)
        assertTrue(out.contains("# Big Title") || out.contains("## Big Title"))
    }

    @Test
    fun fallsBackToBodyWithoutArticle() {
        val out = Defuddle.extract("<html><body><nav>drop me</nav><p>" + "body text. ".repeat(60) + "</p></body></html>")
        assertTrue(out.contains("body text"))
        assertFalse(out.contains("drop me"))
    }
}
