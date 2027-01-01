<div align="center">

<img src="assets/rei-logo.svg" alt="Rei icon" width="96" />

# Rei

### Offline-first, sandboxed Python 3.13 Accessibility bot for Android with Magisk-style hot-loadable plugins

Fork of [SwiftSlate](https://github.com/Musheer360/SwiftSlate) fully rebuilt by Gemini around an embedded **Python 3.13** runtime (**Chaquopy 17.2.0**, `arm64-v8a`).

</div>

---

## Key Features

- **Offline-first & private** — No AI SDKs, API keys, or telemetry. `INTERNET` is declared only for the optional **Dev Mode** loopback server (`127.0.0.1`, default `OFF`, bearer token).
- **Embedded Python 3.13 engine** — Chaquopy `17.2.0` (`arm64-v8a`) with an editable `sdk/` that falls back to the APK-bundled copy if custom edits fail to boot.
- **Hot-loadable `.py` plugins** — Single-file plugins with simple metadata globals (`ID`, `NAME`, `APPS`, `TRIGGERS`, `COMMANDS`, `REQS`). Edit in-app or via any SAF file manager under `python/`.
- **Session-based Python SDK** — Register commands and events with `sdk.app.session(pkg)`, `@session.cmd(...)`, and `@session.on(...)`, plus typed screen helpers, notifications, dialogs, and background jobs.
- **Standalone Tasks** — Scheduled and event-driven `.py` scripts (`cron`, `every`, `after`, `at`, system/app events) backed by `AlarmManager` so they survive Doze, process death, and reboots.
- **Editable app adapters** — Chat fingerprinting, reply handling, and Send-button lookup live in editable adapters under `adapters/<pkg>.py` (bundled: `com.whatsapp.py`).
- **RAM-first media & confined storage** — Temporary media, dumps, and logs stay in RAM (never `cacheDir`), with `ACTION_SEND` media intake, API 30+ screenshots, and path-confined external storage access.
- **REPL Console & Dev Mode** — Live log buffer, interactive Python REPL with history, 3s delayed screen dump, and an optional loopback JSON bridge for Termux/scripts.
- **Global Pause & Quick Settings tile** — One-tap kill switch from the Dashboard or Quick Settings tile (pauses immediately even when locked; resumes behind unlock).

---

## App Tabs

| Tab | Purpose |
|---|---|
| **Dashboard** | Service status, Global Pause/Resume switch, allowlist count, and usage stats. |
| **Modules** | `Plugins`, `Built-ins`, and optional `Adapters` tabs with Commands Pause, Allowed Apps shortcut, reload, import/reset menu, and `+` FAB. |
| **Tasks** | Scheduled and event-driven Python tasks with Tasks Pause, reload, **Run**, **+ Add Trigger**, and `+` New Task FAB. |
| **Console** | 500-line RAM log buffer, interactive Python REPL, `Dump (3s)`, and `Clear`. |
| **Settings** | Trigger prefix and closing trigger, App Allowlist, memory limits, permissions, Media Keyboard, Dev Mode (`127.0.0.1`), and log/dump controls. |

---

## Built-in Commands (default prefix `.`, closing trigger `$`)

| Command | Behavior |
|---|---|
| `.undo` | Toggle between the current and previous text in the same field. |
| `.copy` | Copy preceding text to the clipboard. |
| `.cut` | Cut preceding text to the clipboard. |
| `.paste` | Paste from the clipboard (via `ACTION_PASTE`, with internal fallback). |
| `.replace` | Replace preceding text with clipboard content. |
| `.ping` | Smoke-test trigger routing through Python (`pong! 👋`). |
| `.py` | Evaluate Python snippets via `.py [-s] <code>$`. |
| `.dump` | Save the current screen node tree JSON into the RAM dump buffer. |
| `.rn` / `.irn` / `.srn` | Insert now-playing info (`.rn`), card image (`.irn`), or `512×512` WebP sticker (`.srn`) with "Listening to" caption — no `$` needed. |

## Default Plugins

| Plugin | Trigger | Behavior |
|---|---|---|
| `ytdlp` | `<url> .dl` | Download YouTube, YT Music, Facebook, or Instagram URLs (pre-merged, no ffmpeg). Clears URL+cmd, shows circular progress overlay with **Save** (Downloads) and **Share** (current chat via RAM, never saved to Downloads). Strips captions for IG/FB. |
| `reminder` | `<text> HHMMr` / `HHMM+xr` | Set a reminder at 24h time (`+x` days optional, no `$` needed). Notification includes a **Snooze 10m** button. |
| `calc` | `<expr>=` | Inline safe AST calculator triggered by ending with `=` (no `$` needed). |
| `gif` | `.gif <query>.` | Opens a compact overlay above the input field to search Klipy/Giphy when a `.` is added (period is cleared). Selecting a GIF sends it and clears `.gif` and text after it. |
| `transcribe` | *(automatic)* | Listens for incoming WhatsApp voice notes, reads the audio from local storage, transcribes via Gemini (`gemini-3.1-flash-lite`) with 3s/5s retries, and shows a notification with a **Copy** button that dismisses it. API key is set in **Modules → transcribe → Env** (`GEMINI_API_KEY`). |

Built-ins always run before plugin triggers.

---

## Security Invariants (Enforced in Kotlin)

- **Global Pause** immediately halts event handling, active jobs, module calls, gestures, screenshots, and writes.
- **Global App Allowlist** starts empty (explicit opt-in). Module `APPS` lists can only narrow it further.
- **`isPassword` blocking & redaction** prunes password subtrees, strips password text (`"[REDACTED]"` with no `ref`), and blocks gestures/writes on password fields.
- **No silent auto-send** — `ctx.send()` / `msg.reply()` prompts per action (`Reject` / `Insert only` / `Allow`) and re-verifies the chat fingerprint, pause state, allowlist, `!isPassword`, and unchanged input before clicking Send.
- **RAM-only temporary state & encrypted backups** — Screen dumps, logs, traces, temporary media, and pending payloads live in RAM only (never `cacheDir`). Local prefs (`dev_mode.xml`, `module_overrides.xml`, `module_runtime.xml`, `module_env.xml`, `tasks.xml`), `noBackupFilesDir/backup_tmp/`, and `python/` are excluded from Android backups. Manual Settings exports use password-protected streaming `AES-256-GCM` `.json.aes` archives (with `module_env.xml` re-encrypted under the backup password, zero plaintext on disk, and Global Pause forced ON after restore).
- **No sensitive logging** — `LogBuffer` records only metadata/lifecycle tags and explicit `print()` calls.

---

## Plugin Documentation

See [**docs/plugins.md**](docs/plugins.md) for the full guide covering:
- Flat `.py` plugin format, metadata globals, and hot reloading
- `sdk.app.session(pkg)`, `@s.cmd(...)`, `@s.on(...)`, and `ctx` helpers
- Screen, node, gesture, screenshot, clipboard, media, storage, deps, and error APIs
- Security invariants, examples, and the editable [`com.whatsapp.py`](docs/adapters/whatsapp.md) adapter

---

## Releases & Building

- **CI & releases:** GitHub Actions runs `lint`, `test`, and `pytest` automatically. Pushing to `main` with a bracketed tag in the commit message (e.g. `[1.0.1]` or `[preview-1]`), updating `version.txt`, or pushing a `v*` tag signs and publishes a release APK with a `.sha256` checksum and SLSA attestation (tags containing `preview`/`alpha`/`beta`/`rc` are marked pre-release). Pull requests upload a debug-signed side-by-side `Rei Preview` APK.
- **Requirements:** `minSdk = 24` (Android 7.0+), `arm64-v8a`. Accessibility screenshots and `MANAGE_EXTERNAL_STORAGE` require API 30+ (window capture API 34+); shade dismissal requires API 31+.
- **Known OS behavior:** Android 13+ requires **App info → ⋮ → Allow restricted settings** for sideloaded accessibility services. Some banking apps restrict access while any accessibility service is enabled. Exempt Rei from battery optimization on aggressive OEM ROMs.

### Tech Stack

- Kotlin, Jetpack Compose (Material 3), Coroutines, AndroidX
- Python 3.13 via Chaquopy `17.2.0` (`arm64-v8a`)
- Android platform APIs (`org.json`, `AccessibilityService`, `DocumentsProvider`, `ContentProvider`, `SharedPreferences`) with no heavy third-party networking or DI libraries.

---

## License & Credits

Licensed under the **MIT License** — see [LICENSE](LICENSE).

Based on [**SwiftSlate**](https://github.com/Musheer360/SwiftSlate) by [**Musheer Alam**](https://github.com/Musheer360).

