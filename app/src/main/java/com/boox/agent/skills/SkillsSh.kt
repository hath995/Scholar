package com.boox.agent.skills

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Client for the skills.sh catalog. Search uses the public /api/search endpoint;
 * the /api/v1 detail endpoint requires a Vercel OIDC token we cannot mint on
 * device, so skill files are downloaded from the skill's GitHub source instead.
 */
object SkillsSh {

    data class RemoteSkill(val id: String, val name: String, val installs: Int)

    private const val MAX_FILE_BYTES = 1_000_000L
    private const val MAX_FILES = 60

    fun search(query: String, limit: Int = 15): List<RemoteSkill> {
        val json = JSONObject(get("https://skills.sh/api/search?q=${urlEncode(query)}&limit=$limit"))
        val arr = json.optJSONArray("skills") ?: return emptyList()
        val out = ArrayList<RemoteSkill>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(RemoteSkill(o.optString("id"), o.optString("name"), o.optInt("installs")))
        }
        return out
    }

    /** Download a skill by id ("owner/repo/skill") into skillsRoot/<skill>/. Returns a summary. */
    fun install(id: String): String {
        val parts = id.trim().trim('/').split('/')
        if (parts.size == 2 && parts[0].contains('.')) return "well-known sources not supported yet"
        if (parts.size != 3) return "expected id owner/repo/skill, got: $id"
        val (owner, repo, slug) = parts

        val tree = JSONObject(get("https://api.github.com/repos/$owner/$repo/git/trees/HEAD?recursive=1"))
        val entries = tree.optJSONArray("tree") ?: return "no file tree for $owner/$repo"
        val blobs = ArrayList<Triple<String, String, Long>>() // path, type, size
        for (i in 0 until entries.length()) {
            val e = entries.optJSONObject(i) ?: continue
            if (e.optString("type") == "blob") blobs.add(Triple(e.getString("path"), "blob", e.optLong("size")))
        }
        val skillMd = blobs.filter { it.first.endsWith("/$slug/SKILL.md") }
            .minByOrNull { it.first.length }
            ?: blobs.firstOrNull { it.first == "SKILL.md" && repo.equals(slug, true) }
            ?: return "no SKILL.md for '$slug' in $owner/$repo"
        val prefix = skillMd.first.removeSuffix("SKILL.md")

        val dest = File(SkillsStore.root(), slug)
        dest.mkdirs()
        var written = 0
        var skipped = 0
        for ((path, _, size) in blobs) {
            if (!path.startsWith(prefix)) continue
            if (written >= MAX_FILES) { skipped++; continue }
            if (size > MAX_FILE_BYTES) { skipped++; continue }
            val rel = SkillsStore.safeRelativePath(path.removePrefix(prefix)) ?: continue
            val data = getBytes("https://raw.githubusercontent.com/$owner/$repo/HEAD/${urlPath(path)}")
            val out = File(dest, rel)
            if (!out.canonicalFile.path.startsWith(dest.canonicalFile.path + File.separator)) continue
            out.parentFile?.mkdirs()
            out.writeBytes(data)
            written++
        }
        val note = if (skipped > 0) " ($skipped skipped: too large or too many)" else ""
        return "installed '$slug' from $owner/$repo ($written files)$note -> ${dest.absolutePath}"
    }

    private fun get(url: String): String = connection(url, "GET").inputStream.bufferedReader().use { it.readText() }

    private fun getBytes(url: String): ByteArray = connection(url, "GET").inputStream.use { it.readBytes() }

    private fun connection(url: String, method: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "boox-agent")
        conn.setRequestProperty("Accept", "application/json")
        val code = conn.responseCode
        if (code == 403 || code == 429) error("rate limited by server (HTTP $code), try again later")
        if (code !in 200..299) error("HTTP $code for $url")
        return conn
    }

    private fun urlEncode(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

    private fun urlPath(path: String): String =
        path.split('/').joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
}
