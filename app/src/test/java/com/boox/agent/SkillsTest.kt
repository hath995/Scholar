package com.boox.agent

import com.boox.agent.agent.Compaction
import com.boox.agent.agent.Message
import com.boox.agent.skills.Skill
import com.boox.agent.skills.SkillsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SkillsTest {

    @Test
    fun parseFrontmatterWithColonsInValue() {
        val (fields, body) = SkillsStore.parse(
            "---\nname: pdf\ndescription: Use when: the user asks about PDFs\n---\nDo the thing.\n",
        )
        assertEquals("pdf", fields["name"])
        assertEquals("Use when: the user asks about PDFs", fields["description"])
        assertEquals("Do the thing.", body)
    }

    @Test
    fun parseWithoutFrontmatter() {
        val (fields, body) = SkillsStore.parse("just a body\nmore lines")
        assertTrue(fields.isEmpty())
        assertEquals("just a body\nmore lines", body)
    }

    @Test
    fun catalogListsSkillsAndOmitsWhenEmpty() {
        assertEquals("", SkillsStore.catalog(emptyList()))
        val dir = File("/sdcard/boox-agent/skills/pdf")
        val catalog = SkillsStore.catalog(
            listOf(Skill("pdf", "Handles <PDFs> & stuff", File(dir, "SKILL.md"), dir)),
        )
        assertTrue(catalog.contains("<name>pdf</name>"))
        assertTrue(catalog.contains("Handles &lt;PDFs&gt; &amp; stuff"))
        assertTrue(catalog.contains("<location>/sdcard/boox-agent/skills/pdf/SKILL.md</location>"))
    }

    @Test
    fun activateWrapsBodyAndListsResources() {
        val dir = createTempFile("skilldir").parentFile!!
        val skillDir = File(dir, "myskill").apply { mkdirs() }
        File(skillDir, "SKILL.md").writeText("---\nname: myskill\ndescription: d\n---\nBODY TEXT\n")
        File(skillDir, "scripts").mkdirs()
        File(skillDir, "scripts/run.py").writeText("x")
        val out = SkillsStore.activate(Skill("myskill", "d", File(skillDir, "SKILL.md"), skillDir))
        assertTrue(out.startsWith("<skill_content name=\"myskill\">"))
        assertTrue(out.contains("BODY TEXT"))
        assertTrue(out.contains("<file>scripts/run.py</file>"))
        assertTrue(out.endsWith("</skill_content>"))
    }

    @Test
    fun safeRelativePathRejectsTraversal() {
        assertNull(SkillsStore.safeRelativePath("../evil"))
        assertNull(SkillsStore.safeRelativePath("/abs"))
        assertNull(SkillsStore.safeRelativePath("a/../../b"))
        assertEquals("scripts/run.py", SkillsStore.safeRelativePath("scripts/run.py"))
        assertEquals("a/b.md", SkillsStore.safeRelativePath("a\\b.md"))
    }

    @Test
    fun cutPointKeepsSkillContentVerbatim() {
        val skillMsg = Message.Tool("t1", "<skill_content name=\"s\">instructions</skill_content>")
        val messages = listOf(
            Message.User("a".repeat(4000)),
            Message.Assistant("b".repeat(4000), emptyList()),
            Message.Assistant("c", listOf(com.boox.agent.agent.ToolCall("t1", "skills", "{}"))),
            skillMsg,
            Message.Assistant("d", emptyList()),
            Message.User("e".repeat(4000)),
        )
        val cut = Compaction.findCutPoint(messages, keepRecentTokens = 1)
        assertTrue("skill content must be after cut", cut > messages.indexOf(skillMsg))
    }
}
