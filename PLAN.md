# Boox Agent — Project Plan

A self-contained Android agent app for Onyx Boox e-ink devices. The APK runs a
minimal ReAct agent loop on-device, talks to a user-configured OpenAI-compatible
LLM endpoint, and exposes Android + Boox device APIs as tools. The UI is a
pi-style chat, but with strict e-ink styling (black/white, no animation,
EPD-aware refresh).

## Confirmed decisions

| Decision | Choice |
| --- | --- |
| Agent location | On-device, self-contained APK (no server) |
| Stack | Native Kotlin Android, hand-rolled minimal ReAct loop |
| First tools | Boox frontlight, EPD refresh, device info/battery, Android basics (clipboard/notifications/files), open app/settings/intent |
| Android SDK | Bootstrap cmdline-tools + platform 34 on this machine |

## Environment status

- Java 21 at `/usr/bin/java` (compile target is Java 17).
- Android SDK bootstrapped at `/home/aaron/android-sdk` (cmdline-tools/latest,
  platform-tools, platforms;android-34, build-tools;34.0.0). Licenses accepted.
- Internet: Google + Maven Central reachable.
- `repo.boox.com`: **reachable over plain HTTP only** (HTTPS returns 000). The
  Onyx SDK artifacts resolve from
  `http://repo.boox.com/repository/maven-public/` with `isAllowInsecureProtocol = true`.
  Latest `onyxsdk-base` is 1.8.9 (we pin 1.8.4, matching the EinkDraw sample).

### Boox SDK sourcing

Resolved from Maven (not vendored):

```kotlin
// settings.gradle.kts repositories
maven { url = uri("http://repo.boox.com/repository/maven-public/"); isAllowInsecureProtocol = true }
// app/build.gradle.kts
implementation("com.onyx.android.sdk:onyxsdk-base:1.8.4") // pulls onyxsdk-device transitively
```

`onyxsdk-base` transitively pulls the legacy `com.android.support:support-compat`
(via `easypermissions`), so `android.enableJetifier=true` is required to avoid
duplicate-class errors against AndroidX. All Boox calls go through a thin wrapper
wrapped in `try/catch` + reflection fallback so the app degrades gracefully on
firmware where an API is missing or behaves differently.

## Reference samples → what we borrow

- **agentscope-java** (`agentscope-core`): the ReAct loop + tool-calling concept.
  We do NOT import the enterprise service (server/DB/Go/React). We reuse the idea
  of: messages → LLM → tool calls → tool results → loop until final answer.
- **pi** (`packages/agent/agent-loop.ts`): the event/message shape — a stream of
  agent events (assistant text deltas, tool call, tool result, end) consumed by a
  minimal chat UI. We mirror that event vocabulary in Kotlin.
- **OnyxAndroidDemo** + docs: the Boox API surface (EpdController, EPD update
  modes, FrontLightController, settings, storage, device info).
- **Boox-EinkDraw**: proven Boox build config (AGP 8.6.1, Kotlin 1.9.25, Gradle
  8.9, compileSdk 34, minSdk 26, Java 17) and local AAR layout.
- **gentle-glow / PngNote**: working frontlight + pen integration examples.

## e-ink UI constraints (from Onyx Eink-Develop-Guide)

- Black/white + gray as the main colors; state changes within 256-level gray.
- No transparent layers on images/text.
- Page-based content loading, not continuous scroll animation.
- Avoid animation (scrolling/dragging/transitions). Disable window/activity/view
  animations in the theme.
- Font size ≥ 14sp, prefer bold. Touch targets ≥ 36dp (center) / 48dp (edges).
- Drive refresh explicitly: DU/partial for incremental text, GC/full for page
  changes; use EPD update modes rather than relying on 60fps redraws.

## Architecture

Single Android module `:app`. Package layout under `com.boox.agent`:

```
com.boox.agent
  MainActivity.kt            # chat screen host
  SettingsActivity.kt        # LLM endpoint config
  agent/
    Message.kt               # ChatMessage, Role, ToolCall, ToolResult
    AgentEvent.kt            # sealed: TextDelta, ToolCall, ToolResult, Done, Error
    Tool.kt                  # interface Tool { name, description, schema, suspend run(args) }
    AgentLoop.kt             # ReAct loop: build prompt -> LLM -> parse tool calls -> run -> loop
  llm/
    OpenAiClient.kt          # OpenAI-compatible /chat/completions + SSE streaming
    ChatChunk.kt             # streamed delta model (text + tool_call deltas)
  tools/
    ToolRegistry.kt          # collects tools, exposes OpenAI tool schemas
    FrontlightTool.kt        # get/set brightness + warmth (Onyx)
    EpdRefreshTool.kt        # page/full refresh via EpdController
    DeviceInfoTool.kt        # model, firmware, battery, storage
    AndroidTool.kt           # clipboard, notifications, files
    OpenAppTool.kt           # launch app / open Boox settings by intent
  boox/
    OnyxFrontLight.kt        # reflection-wrapped FrontLightController
    OnyxEpd.kt               # reflection-wrapped EpdController refresh
    OnyxDevice.kt            # device info / battery helpers
  config/
    Settings.kt              # SharedPreferences: baseUrl, apiKey, model, systemPrompt
  ui/
    ChatAdapter.kt           # RecyclerView, B/W bubbles, monochrome
    EinkRefresh.kt           # helper to trigger EPD refresh on content change
res/
  values/{colors,themes,strings}.xml   # black/white theme, no animations
  layout/{activity_main,activity_settings,item_message}.xml
```

### Agent loop (ReAct)

1. Compose messages: system prompt (tool guidance) + history + user input.
2. Call LLM with tool schemas.
3. Stream assistant text deltas → emit `TextDelta` events (UI appends, no animation).
4. If the assistant emits tool calls → emit `ToolCall`, run each tool, append
   `ToolResult` as a tool message, loop back to step 2.
5. When the assistant returns plain text with no tool calls → emit `Done`.
6. Bounded max iterations to avoid runaway loops. Cancellation via a Job/flag.

### LLM client

- Plain `HttpURLConnection` + manual SSE (`data:` line) parsing → zero extra HTTP
  deps. `Authorization: Bearer <key>`, POST `{base}/chat/completions`.
- Request carries `tools` (OpenAI function schema) and `tool_choice: auto`.
- Accumulate streamed `delta.tool_calls` fragments into complete tool calls.
- Configurable base URL (e.g. `https://host/v1`), model, api key.

### Tools (first set)

- **frontlight**: `get`/`set` brightness and warmth (0-100). Onyx FrontLight via
  reflection; optional fallback to the gentle-glow broadcast if present.
- **epd_refresh**: `page` (partial DU) or `full` (GC) refresh of the app screen.
  Note: an app can only drive its own window refresh; cross-app refresh is a
  system capability we do not claim.
- **device_info**: model, brand, firmware/OS version, battery %, storage, RAM.
- **android**: clipboard get/set, post/clear notifications.
- **files**: `list_dir`, `read_file`, `write_file`, `mkdir`, `delete` over external
  storage (where books/notes live) and absolute paths.
- **open_app**: launch an installed app by package name, or open a Boox/Android
  settings page by intent action, or open a URL.

Each tool: JSON-schema description for the model, `suspend run(argsJson): String`,
all guarded so a missing Boox API returns a clear error string instead of crashing.

### e-ink UI

- `Theme.BooxAgent`: white background, black text, black 1dp borders, no
  elevation/shadow, `windowAnimationStyle=@null`, `android:windowDisablePreview`,
  no ripple (state-list drawable with instant pressed/inverted states).
- RecyclerView chat: square bubbles, user = black-on-white bordered, assistant =
  plain black text; tool calls shown as a one-line status. Scroll is instant
  (`scrollToPosition`, no smooth scroll).
- On message/turn boundaries, trigger an EPD full or partial refresh via
  `OnyxEpd` so content settles without ghosting.
- Font ≥ 16sp, buttons ≥ 48dp.

## Build config

Mirror Boox-EinkDraw (known to work on Boox Note Air4C / Android 13):
AGP 8.6.1, Kotlin 1.9.25, Gradle 8.9, compileSdk 34, minSdk 26, Java 17,
AndroidX + `android.enableJetifier=true`. Onyx SDK via Maven
(`com.onyx.android.sdk:onyxsdk-base:1.8.4` from the HTTP Boox repo).

## Phased milestones (each verifiable)

1. **Scaffold** — Gradle project + empty MainActivity builds to an APK.
   Verify: `./gradlew :app:assembleDebug` produces `app-debug.apk`.
2. **LLM client** — OpenAI-compatible streaming client + unit-testable SSE parser.
   Verify: parser unit test on a canned SSE stream.
3. **Agent loop** — ReAct loop + Tool interface + echo/no-op tool.
   Verify: loop unit test against a fake LLM producing a tool call then a final answer.
4. **Tools** — frontlight, epd, device, android, open_app with graceful fallback.
   Verify: compile + on-device smoke per tool.
5. **UI** — pi-style B/W chat + settings screen + EPD refresh wiring.
   Verify: build + install on device; configure endpoint; single chat turn works.
6. **APK** — release signing config ready; produce installable APK.
   Verify: `assembleDebug`/`assembleRelease`; install via `adb install -r`.

## Open items to confirm on device

- Exact frontlight mechanism that works on the user's model (FrontLightController
  vs Settings keys vs gentle-glow broadcast) — the wrapper tries each.
- Which Boox model / Android version, to tune EPD refresh modes and DPI.
- The LLM endpoint base URL + whether it supports OpenAI tool calling.
