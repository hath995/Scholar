package com.boox.agent.tools

import com.boox.agent.agent.Tool
import com.boox.agent.skills.Skill
import com.boox.agent.skills.SkillsSh
import com.boox.agent.skills.SkillsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Agent Skills: lists installed skills, activates them (loads SKILL.md body into
 * context), and searches/installs from the skills.sh catalog.
 */
class SkillsTool(private val skills: List<Skill>) : Tool {

    override val name = "skills"
    override val description =
        "Agent skills: specialized instruction packs. action one of: " +
            "list (installed skills), " +
            "use {name} (load a skill's full instructions — call this when a task matches a skill), " +
            "search {query} (search the skills.sh catalog), " +
            "install {id} (download a skill from skills.sh, id like 'owner/repo/skill'). " +
            "Installed skills are listed in the system prompt catalog.";

    override val parametersSchema = JSONObject()
        .put("type", "object")
        .put(
            "properties",
            JSONObject()
                .put(
                    "action",
                    JSONObject().put("type", "string")
                        .put("enum", JSONArray(listOf("list", "use", "search", "install"))),
                )
                .put("name", JSONObject().put("type", "string"))
                .put("query", JSONObject().put("type", "string"))
                .put("id", JSONObject().put("type", "string")),
        )
        .put("required", JSONArray(listOf("action")))

    override suspend fun run(argumentsJson: String): String {
        val args = runCatching { JSONObject(argumentsJson) }.getOrElse { JSONObject() }
        return runCatching {
            when (args.optString("action")) {
                "list" -> listInstalled()
                "use" -> use(args.optString("name"))
                "search" -> {
                    val q = args.optString("query")
                    if (q.isBlank()) return "query required"
                    val results = withContext(Dispatchers.IO) { SkillsSh.search(q) }
                    if (results.isEmpty()) "no skills found for '$q'" else results.joinToString("\n") {
                        "${it.id}  (${it.installs} installs)"
                    }
                }
                "install" -> {
                    val id = args.optString("id")
                    if (id.isBlank()) return "id required (owner/repo/skill)"
                    withContext(Dispatchers.IO) { SkillsSh.install(id) }
                }
                else -> "unknown action: ${args.optString("action")}"
            }
        }.getOrElse { "failed: ${it.javaClass.simpleName}: ${it.message}" }
    }

    private fun listInstalled(): String {
        if (skills.isEmpty()) return "no skills installed (root: ${SkillsStore.root().absolutePath})"
        return skills.joinToString("\n") { "${it.name}: ${it.description}" }
    }

    private fun use(name: String): String {
        val skill = skills.firstOrNull { it.name.equals(name, ignoreCase = true) }
            ?: return "unknown skill '$name'. installed: " +
            (if (skills.isEmpty()) "none" else skills.joinToString { it.name })
        return SkillsStore.activate(skill)
    }
}
