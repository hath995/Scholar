# Agent Skills support

Following https://agentskills.io/client-implementation/adding-skills-support and
modeled on pi's `core/skills.ts`.

## Layout

Skills live in `/storage/emulated/0/boox-agent/skills/<name>/SKILL.md`
(user-editable, USB-pushable). A directory containing `SKILL.md` is a skill;
frontmatter needs `name` (optional, falls back to dir name) and `description`
(required; missing => skill skipped). Lenient frontmatter parsing tolerates
unquoted colons in values.

## Progressive disclosure

1. Catalog: `SkillsStore.catalog()` renders `<available_skills>` (name,
   description, location) and is appended to the system prompt per turn in
   `AgentLoop` (via `config.copy`). Omitted entirely when no skills exist.
2. Activation: `skills` tool, `action=use {name}` returns the body wrapped in
   `<skill_content name=...>` plus a `<skill_resources>` file listing; relative
   paths resolve against the skill dir and are read with the `files` tool.
3. Resources load on demand only.

## Compaction protection

`AgentLoop.truncateToolResult` and `Compaction.serialize` skip truncation of
`<skill_content` messages, and `Compaction.findCutPoint` moves the cut past the
last activated skill so instructions survive summarization.

## skills.sh integration

The documented `/api/v1` endpoints require a Vercel OIDC token an on-device app
cannot mint. Instead:

- Search: public `GET https://skills.sh/api/search?q=...` (no auth).
- Install: the skill `id` is `owner/repo/skill`; files are fetched from GitHub
  (`api.github.com/repos/.../git/trees/HEAD?recursive=1` to locate
  `*/<skill>/SKILL.md`, then `raw.githubusercontent.com`). Limits: 1 MB/file,
  60 files; paths sanitized against traversal. Unauthenticated GitHub API is
  rate-limited to ~60 req/h. Well-known (`domain.com/skill`) sources unsupported.

## Verified on device

- Model-driven activation: installed `greeting` skill -> "say hello" -> exact
  skill output.
- `skills search pdf` -> real catalog results.
- `skills install anthropics/skills/pdf` -> 12 files on disk, next turn lists it
  in the catalog.
