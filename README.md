# Scholar

An on-device AI assistant for Onyx e-paper tablets. Scholar runs a ReAct-style agent loop
against any OpenAI-compatible endpoint (typically a local vLLM server on your LAN) and gives
the model real tools: your notes, your handwriting, your calendar, and the web — all from a
chat interface designed for an e-ink screen.

Nothing leaves the device except requests to the LLM endpoint you configure. No accounts, no
telemetry, no cloud services.

## Capabilities

- **Chat** — streaming responses, multiple conversations, image attachments, automatic context
  compaction when conversations outgrow the model window.
- **Notes** — list and read notebooks and pages straight from the device's note database
  (including highlights), create quick notes, and insert text into any note via the system
  share target.
- **Handwriting** — reads the device's vector ink format directly: OCR scribbled notes, render
  ink pages to PNG for the model to look at.
- **Skills** — installs and runs [agentskills.io](https://agentskills.io)-style skill folders
  (search and install from skills.sh/GitHub, model-driven activation, progressive disclosure).
- **Calendar** — list calendars and upcoming events (incl. recurring), add events.
- **Web** — keyless DuckDuckGo search and page fetch with defuddle-style content extraction
  (boilerplate stripped before it ever reaches the model, to save tokens).

## Requirements

- Onyx e-paper tablet, Android 11+ (other Android tablets work with reduced device integration).
- An OpenAI-compatible chat endpoint reachable from the device (e.g. `http://<lan-host>:8000/v1`).

## Build & install

```sh
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm enable com.boox.agent   # some firmware disables fresh installs
```

Grant *All files access* on first launch (needed to read note storage), plus calendar
permissions when prompted.

## Layout

```
app/src/main/java/com/boox/agent/
  agent/      ReAct loop, prompt, compaction
  boox/       note database, ink format, share-target insertion
  skills/     skill discovery, skills.sh / GitHub install
  tools/      tools exposed to the model (notes, scribble, skills, calendar, web)
  ui/         chat, settings, conversations
docs/         device storage format, skills, calendar findings
```

The Android package is still `com.boox.agent`; *Scholar* is the product name.

## Credits

Content-extraction heuristics in `util/Defuddle.kt` are a Kotlin port of
[defuddle](https://github.com/kepano/defuddle) (MIT); the fixture parity suite reuses its
test corpus.
