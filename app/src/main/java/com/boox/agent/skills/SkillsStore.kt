package com.boox.agent.skills

import android.os.Environment
import java.io.File

data class Skill(
    val name: String,
    val description: String,
    val file: File,
    val dir: File,
)

/**
 * Agent Skills support (https://agentskills.io). Skills are directories
 * containing a SKILL.md with YAML frontmatter (name, description). Progressive
 * disclosure: the catalog (name+description) goes into the system prompt; the
 * body is loaded on demand via the skills tool.
 */
object SkillsStore {

    fun root(): File = File(Environment.getExternalStorageDirectory(), "boox-agent/skills")

    /** Scan the skills root for subdirectories containing SKILL.md. */
    fun load(): List<Skill> {
        val dirs = root().listFiles()?.filter { it.isDirectory }?.sortedBy { it.name.lowercase() }
            ?: return emptyList()
        val out = ArrayList<Skill>()
        for (d in dirs) {
            val md = File(d, "SKILL.md")
            if (!md.isFile) continue
            val parsed = runCatching { parse(md.readText()) }.getOrNull() ?: continue
            val description = parsed.first["description"]?.trim()
            if (description.isNullOrEmpty()) continue
            val name = parsed.first["name"]?.trim()?.ifBlank { null } ?: d.name
            out.add(Skill(name, description, md, d))
        }
        return out
    }

    /** Split YAML frontmatter from body; lenient key: value parsing (colons in values are fine). */
    fun parse(text: String): Pair<Map<String, String>, String> {
        val normalized = text.replace("\r\n", "\n")
        if (!normalized.startsWith("---")) return emptyMap<String, String>() to normalized.trim()
        val end = normalized.indexOf("\n---", 3)
        if (end < 0) return emptyMap<String, String>() to normalized.trim()
        val header = normalized.substring(normalized.indexOf('\n', 3) + 1, end)
        val body = normalized.substring(end).removePrefix("\n---").removePrefix("---")
            .removePrefix("\n").trim()
        val fields = HashMap<String, String>()
        for (line in header.split('\n')) {
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val key = line.substring(0, idx).trim()
            val value = line.substring(idx + 1).trim().removeSurrounding("\"")
            if (key.isNotEmpty()) fields[key] = value
        }
        return fields to body
    }

    /** Tier-1 catalog section for the system prompt; "" when no skills exist. */
    fun catalog(skills: List<Skill>): String {
        if (skills.isEmpty()) return ""
        val lines = StringBuilder()
        lines.append(
            "\n\nThe following skills provide specialized instructions for specific tasks. " +
                "When a task matches a skill's description, call the skills tool with action=use " +
                "and the skill name before proceeding. When a skill references relative paths, " +
                "resolve them against the skill directory shown and use the files tool to read them.",
        )
        lines.append("\n<available_skills>\n")
        for (s in skills) {
            lines.append("  <skill>\n")
            lines.append("    <name>").append(escapeXml(s.name)).append("</name>\n")
            lines.append("    <description>").append(escapeXml(s.description)).append("</description>\n")
            lines.append("    <location>").append(escapeXml(s.file.absolutePath)).append("</location>\n")
            lines.append("  </skill>\n")
        }
        lines.append("</available_skills>")
        return lines.toString()
    }

    /** Tier-2 activation: wrapped body + resource listing. */
    fun activate(skill: Skill): String {
        val body = runCatching { parse(skill.file.readText()).second }.getOrDefault("")
        val sb = StringBuilder()
        sb.append("<skill_content name=\"").append(escapeXml(skill.name)).append("\">\n")
        sb.append(body).append("\n\n")
        sb.append("Skill directory: ").append(skill.dir.absolutePath).append("\n")
        sb.append("Relative paths in this skill are relative to the skill directory.\n")
        val resources = listResources(skill.dir)
        if (resources.isNotEmpty()) {
            sb.append("<skill_resources>\n")
            resources.forEach { sb.append("  <file>").append(escapeXml(it)).append("</file>\n") }
            sb.append("</skill_resources>\n")
        }
        sb.append("</skill_content>")
        return sb.toString()
    }

    private fun listResources(dir: File, prefix: String = "", out: MutableList<String> = ArrayList()): List<String> {
        val entries = dir.listFiles()?.sortedBy { it.name } ?: return out
        for (e in entries) {
            if (out.size >= 50) break
            if (e.name.startsWith(".")) continue
            if (e.isDirectory) {
                if (e.name == "node_modules" || e.name == ".git") continue
                listResources(e, "$prefix${e.name}/", out)
            } else if (e.name != "SKILL.md") {
                out.add("$prefix${e.name}")
            }
        }
        return out
    }

    fun escapeXml(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    /** Reject traversal/absolute segments in remote-provided file paths. */
    fun safeRelativePath(path: String): String? {
        val p = path.replace('\\', '/').trim()
        if (p.isEmpty() || p.startsWith("/")) return null
        if (p.split('/').any { it == ".." || it.isBlank() }) return null
        return p
    }
}
