# AI Suit OS

A calm, warm, Claude-inspired native Android intelligence workbench.
Kotlin + Jetpack Compose UI, a C++ (JNI/NDK) execution core, a real Android
shell sandbox, and a hardware-accelerated polyglot WebView stage.

## Tabs
- **Chat** — dual-mode agent: natural conversation + autonomous engineer.
  Expandable "Thinking & Strategy" cards, code blocks, copy support.
- **Studio** — WebView stage running HTML/JS/TS, Python (Pyodide), PHP (php-wasm),
  SQLite (sql.js), Three.js 3D, Canvas/MediaRecorder. Error bridge + console.
- **Files** — universal importer (any file type), run / view / delete / ask-AI.
- **Terminal** — real commands in the app sandbox via the C++ engine:
  `ls`, `cat`, `mkdir`, `rm`, `sh`, `curl`, `install <pkg>`, `run <file>`, `help`.
- **Settings** — BYOK for any OpenAI-compatible endpoint (OpenRouter, OpenAI,
  Groq, DeepSeek, Gemini), model, `max_tokens`, vision toggle. Keys are stored
  with EncryptedSharedPreferences (AES-256), with a safe fallback.

## Agent loop
Plan -> Build -> Execute/Test -> Visual Inspect -> Refine.
- Runtime errors are captured by a JavaScript bridge (truncated to 300 chars)
  and fed back to the model for up to 4 silent self-healing retries.
- Visual inspection: PixelCopy screenshot -> JPEG (max 512px, 60%) -> Base64 ->
  vision-capable model. The model replies VISUAL_OK or a corrected full file.
- Context compression keeps the last 4 turns verbatim and folds older history
  into a compact summary to save tokens.

## Media export
- **MP4**: native PixelCopy frame capture -> MediaCodec/MediaMuxer.
- **WebM**: in-stage MediaRecorder via `window.__suitRecord(seconds)`.
Both are saved to `Downloads/AiSuitOS` through MediaStore (API 29+) or the
public Downloads directory (API 26-28, permission requested at runtime).

## Build (GitHub Actions)
1. Extract the ZIP and upload everything to the root of a new GitHub repo.
2. The workflow `.github/workflows/build-apk.yml` runs automatically on push.
   It installs Java 17, Android SDK 34, NDK 26.1.10909125, CMake 3.22.1 and
   Gradle 8.7, generates the Gradle wrapper, then runs `./gradlew assembleDebug`.
3. Download `app-debug.apk` from the run's **Artifacts** section.

The wrapper JAR is intentionally generated in CI (binary files are not part of
this source bundle). Versions are pinned for guaranteed compatibility:
Gradle 8.7 / AGP 8.5.0 / Kotlin 2.0.0 / Compose BOM 2024.06.00 / Java 17.

## Changelog

### v1.0.2
- Fixed `Unresolved reference 'build' / 'StageRecorder' / 'idlePage'`:
  a broken string literal in `SandboxManager.kt` (the viewport meta line inside
  `StageBuilder.page`) prevented the whole file from parsing, which cascaded
  into `AiAgentEngine.kt` and `UiScreens.kt`.
- All HTML/JS generating strings in `StageBuilder` now use single-quoted
  attributes and raw strings, so no backslash-escaped double quotes remain
  anywhere in the Kotlin sources. This class of corruption cannot recur.
- Added the missing `import org.json.JSONObject` in `SandboxManager.kt`
  (required by `JSONObject.quote`, which serialises agent code into the stage).

### v1.0.1
- CI: pinned Android cmdline-tools to 12.0 (build 11076708). Version 16.0's
  sdkmanager fails inside the setup action with exit code 1.
- CI: license acceptance moved into the workflow, SDK install retries 3 times,
  and the preinstalled `platform-tools` package is no longer reinstalled.

## Notes
- `minSdk 26`, `targetSdk 34`, ABI filters: arm64-v8a, armeabi-v7a, x86_64.
- All execution happens inside the app's private sandbox (`filesDir/sandbox`).
- No Termux or external runtime dependencies; WASM engines load from CDNs.
- Your API key never leaves the device except in direct calls to the endpoint
  you configure.
