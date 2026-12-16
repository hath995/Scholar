package com.boox.agent

import com.boox.agent.tools.WebTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebToolTest {

    @Test
    fun parseLiteExtractsLinksAndSnippets() {
        val html = """
            <html><body><table>
            <tr><td><a rel="nofollow" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fa&rut=abc">First &amp; Result</a></td></tr>
            <tr><td class="result-snippet">A useful &quot;snippet&quot; here.</td></tr>
            <tr><td><a rel="nofollow" href="https://other.example/b">Second</a></td></tr>
            <tr><td class="result-snippet">Second snippet.</td></tr>
            </table></body></html>
        """.trimIndent()
        val results = WebTool.parseLite(html)
        assertEquals(2, results.size)
        assertEquals("First & Result", results[0].first)
        assertEquals("https://example.com/a", results[0].second)
        assertEquals("A useful \"snippet\" here.", results[0].third)
        assertEquals("https://other.example/b", results[1].second)
    }

    @Test
    fun htmlToTextStripsMarkupKeepsStructure() {
        val html = """
            <html><head><style>a{}</style><title>T</title></head>
            <body><h1>Title</h1><p>Para one<br>line two</p><ul><li>alpha</li><li>beta</li></ul>
            <script>evil()</script></body></html>
        """.trimIndent()
        val text = WebTool.htmlToText(html)
        assertTrue(text.contains("Title"))
        assertTrue(text.contains("Para one"))
        assertTrue(text.contains("line two"))
        assertTrue(text.contains("- alpha"))
        assertTrue(!text.contains("evil"))
        assertTrue(!text.contains("a{}"))
    }

    @Test
    fun decodeEntitiesHandlesNumericAndNamed() {
        assertEquals("A & B <c> € “x”", WebTool.decodeEntities("A &amp; B &lt;c&gt; &#8364; &ldquo;x&rdquo;"))
    }

    @Test
    fun requirePublicHttpUrlRejectsLocalAndBadSchemes() {
        runCatching { WebTool.requirePublicHttpUrl("file:///etc/passwd") }.isFailure.let { assertTrue(it) }
        runCatching { WebTool.requirePublicHttpUrl("http://127.0.0.1/x") }.isFailure.let { assertTrue(it) }
        runCatching { WebTool.requirePublicHttpUrl("http://192.168.1.5/x") }.isFailure.let { assertTrue(it) }
    }
}
