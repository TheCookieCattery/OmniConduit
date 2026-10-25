# OmniConduit (`com.henry.htmlshell`) — Play Store / policy sightseeing scan

Scope: `AndroidManifest.xml`, `MainActivity.kt`, backup rules, `NetworkPolicy.kt`, bridge/saver, `assets/chatbot-code.html`.
Sightseeing only — no code, no fixes. SDK: `minSdk 26`, `targetSdk 36`, `compileSdk 37` (`app/build.gradle.kts:12-15`).

---

## 1. Permissions

All declared in `app/src/main/AndroidManifest.xml:5-10`:

```xml
5:     <uses-permission android:name="android.permission.INTERNET" />
6:     <uses-permission android:name="android.permission.CAMERA" />
7:     <uses-permission android:name="android.permission.RECORD_AUDIO" />
8:     <uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
9:     <uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" />
10:     <uses-permission android:name="android.permission.MODIFY_AUDIO_SETTINGS" />
```

| Permission | Request site | Verdict |
|---|---|---|
| `INTERNET` | Install-time; used by every WebView fetch + `DownloadManager` | Used |
| `CAMERA` | `MainActivity.kt:506-512` (`FirstLaunchBridge.requestCorePermissions`) | Requested |
| `RECORD_AUDIO` | Same array, `MainActivity.kt:509` | Requested |
| `ACCESS_FINE_LOCATION` | Same array, `MainActivity.kt:510` | Requested |
| `ACCESS_COARSE_LOCATION` | **No code path** — never passed to `permissionLauncher` | Implied-only |
| `MODIFY_AUDIO_SETTINGS` | **No code path** — no `AudioManager` usage anywhere | Unused |

The single runtime request, `MainActivity.kt:501-516`:

```kotlin
501:     private inner class FirstLaunchBridge {
502:         @android.webkit.JavascriptInterface
503:         fun requestCorePermissions(): String {
504:             mainHandler.post {
505:                 if (isFinishing || isDestroyed) return@post
506:                 permissionLauncher.launch(
507:                     arrayOf(
508:                         Manifest.permission.CAMERA,
509:                         Manifest.permission.RECORD_AUDIO,
510:                         Manifest.permission.ACCESS_FINE_LOCATION
511:                     )
512:                 )
513:             }
514:             return "{\"ok\":true}"
```

Triggered once from the first-launch overlay (`chatbot-code.html:27484-27487`), and the result is discarded by design (`MainActivity.kt:85-88`):

```kotlin
85:     private val permissionLauncher =
86:         registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
87:             // no-op on purpose
88:         }
```

### Auto-grant paths — both present

**WebView resource grant, `MainActivity.kt:450-456`** — grants without prompting the user:

```kotlin
450:             override fun onPermissionRequest(request: PermissionRequest) {
451:                 val allowed = request.resources.filter {
452:                     it == PermissionRequest.RESOURCE_VIDEO_CAPTURE ||
453:                         it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
454:                 }.toTypedArray()
455:                 if (allowed.isEmpty()) request.deny() else request.grant(allowed)
456:             }
```

Reachable from **any** origin with a camera/mic `<iframe>`. The Run-mode frame is explicitly permitted (`chatbot-code.html:1601`):

```html
1601:         <iframe id="runFrame" class="run-frame" allow="camera *; microphone *; geolocation *; accelerometer *; gyroscope *; magnetometer *; fullscreen *; display-capture *; autoplay *; clipboard-read *; clipboard-write *"></iframe>
```

**Geolocation granted unconditionally, `MainActivity.kt:458-463`** — no prompt, no origin check, `retain=false`:

```kotlin
458:             override fun onGeolocationPermissionsShowPrompt(
459:                 origin: String?,
460:                 callback: GeolocationPermissions.Callback
461:             ) {
462:                 callback.invoke(origin, true, false)
463:             }
```

### Permission-to-function mismatch

The permission set (camera, mic, location, audio settings) has no matching feature in the native UI. The page describes itself as a chat/HTML workshop (`chatbot-code.html:2089-2090` links to a chat page; `4115` "a single-file browser-based multi-model chat page"), while the *manifest* reads as a camera/mic/location app.

---

## 2. Backup

`AndroidManifest.xml:20-22`:

```xml
20:         android:allowBackup="true"
21:         android:dataExtractionRules="@xml/data_extraction_rules"
22:         android:fullBackupContent="@xml/backup_rules"
```

`app/src/main/res/xml/backup_rules.xml` (complete, 13 lines) — the real rules are **commented out**:

```xml
1: <?xml version="1.0" encoding="utf-8"?><!--
2:    Sample backup rules file; uncomment and customize as necessary.
3:    See https://developer.android.com/guide/topics/data/autobackup
4:    for details.
5:    Note: This file is ignored for devices older than API 31
6:    See https://developer.android.com/about/versions/12/backup-restore
7: -->
8: <full-backup-content>
9:     <!--
10:    <include domain="sharedpref" path="."/>
11:    <exclude domain="sharedpref" path="device.xml"/>
12: -->
13: </full-backup-content>
```

`app/src/main/res/xml/data_extraction_rules.xml` (complete, 19 lines) — same, still the AS template:

```xml
1: <?xml version="1.0" encoding="utf-8"?><!--
2:    Sample data extraction rules file; uncomment and customize as necessary.
3:    See https://developer.android.com/about/versions/12/backup-restore#xml-changes
4:    for details.
5: -->
6: <data-extraction-rules>
7:     <cloud-backup>
8:         <!-- TODO: Use <include> and <exclude> to control what is backed up.
9:         <include .../>
10:        <exclude .../>
11:        -->
12:     </cloud-backup>
13:     <!--
14:     <device-transfer>
15:         <include .../>
16:        <exclude .../>
17:     </device-transfer>
18:     -->
19: </data-extraction-rules>
```

**Nothing excludes anything.** Both files are empty `<include>`/`<exclude>` containers, so the default rules apply: every domain (`sharedpref`, `database`, `file`, `external`) is backed up.

What "everything" means here:

- **localStorage** — WebView DOM storage is a `database`-domain entry (`app_webview/Default/Local Storage`). Not excluded. This is where chats, notepad and API keys live.
- **Shared prefs** — not excluded: `htmlshell_network` (user-added allow-list hosts), `htmlshell_ui`, `htmlshell_migration` (`NetworkPolicy.kt:102,143`; `HtmlShellSaver.kt:1217`).
- **Files directory** — not excluded: `getExternalFilesDir(null)` holds mirrors written by `HtmlShellSaver.saveToAppFiles` (`HtmlShellSaver.kt:681-705`).
- **IndexedDB** — likewise under `app_webview`; `omniconduit_rag_packs` (RAG source corpora, `chatbot-code.html:9773-9774`) is backed up too.

---

## 3. Data leaving the device

### Allow-listed hosts

Hard-coded defaults, `NetworkPolicy.kt:11-96` — **83 hosts**, every major LLM vendor plus two CDNs:

```kotlin
11: val ALLOWED_HTTPS_HOSTS = setOf(
12:     // --- search / CDN (pre-existing) ---
13:     "api.tavily.com",
14:     "cdn.jsdelivr.net",
15:     "cdnjs.cloudflare.com",
16:     // --- OpenAI / Anthropic / Google / xAI ---
17:     "api.openai.com",
...
90:     "openrouter.ai",
95:     "api.edenai.co"
96: )
```

Plus an asset origin (`NetworkPolicy.kt:6`): `appassets.androidplatform.net`.

Plus **user-added extras** persisted by the allow-list editor (`NetworkPolicy.kt:102-103, 119-133`; UI at `AllowlistEditor.kt`). Extras accept any syntactically valid host, including arbitrary domains.

**Whole-subtree trust**, `NetworkPolicy.kt:158-163` — `endsWith` means the listed host authorizes every deeper name, and a wildcard-style entry returns true for everything:

```kotlin
158: fun isAllowedHttps(url: Uri, context: Context): Boolean {
159:     if (url.scheme != "https") return false
160:     val host = url.host?.lowercase() ?: return false
161:     val merged = mergedAllowedHttpsHosts(context)
162:     return host in merged || merged.any { host.endsWith(".$it") }
163: }
```

### What content goes where

All LLM traffic is page-side `fetch` from the WebView, not native code. The host allow-list is the only gate; a 403 is returned for everything else (`MainActivity.kt:416-425`).

| Content | Destination | Evidence |
|---|---|---|
| Chat prompts + assistant replies (always) | The configured vendor (`api.deepseek.com` default) | `chatbot-code.html:3433` `openai: { base:"https://api.deepseek.com/v1", ... }` |
| API key of the selected provider | Same vendor, as auth header | `24308`, `24577`, `3433-3436` |
| Images / PDF / DOCX attachments | Same vendor, as data URLs | `6174` (`attachments[].dataUrl`), `24995-25107` |
| Tavily key itself | `api.tavily.com` **in the request body** | `13248-13257`, `21201`, `21224` — `body: JSON.stringify({ api_key: state.general.tavilyKey, urls: [u], ... })` |
| Any URL the user asks to ingest | `api.tavily.com/extract` | `13248` |
| Search queries | `api.tavily.com/search` | `21201` |
| RAG source corpora (whole documents) | Vendor, as context | `9773-9774`, `6174` |
| Micro-app prompts, run-mode `run_code` payloads | Vendor | `2679` (`DEFAULT_CODE_SYSTEM_PROMPT`), `5924` |

Third-party CDN fetches on every cold start (`chatbot-code.html:20-21`, `2595-2601`): KaTeX, highlight.js, marked, DOMPurify, mammoth, pdf.js — and a runtime `import()` of mermaid (`8213`). These load code that then executes inside the privileged shell.

**User-editable base URL** (`24463-24471`, `24504`) — the page accepts any `https://` (or `http://`) base. If the host isn't allow-listed the request fails with a dialog **after** the user typed their key there (`24473-24497`), so the failure mode is visible; the key has already been written to the local blob by `saveSettings()` regardless.

---

## 4. Sensitive local storage

### API keys — plaintext, in the WebView localStorage blob

`chatbot-code.html:3432-3439` and `:3461`:

```javascript
3432:   config: {
3433:     openai: { base:"https://api.deepseek.com/v1", key:"", models:"deepseek-flash\ndeepseek-v4-pro" },
3434:     kimi: { base:"https://api.moonshot.cn/v1", key:"", models:"kimi-k3\nkimi-k2.5" },
3435:     claude: { base:"https://api.anthropic.com/v1", key:"", models:"claude-opus-4-5\nclaude-sonnet-4-5\nclaude-haiku-4-5" },
3436:     gemini: { base:"https://generativelanguage.googleapis.com/v1beta", key:"", models:"gemini-2.0-flash-exp\ngemini-1.5-pro\ngemini-1.5-flash" },
3437:     ollama: { base:"", key:"", models:"llama3.2\nqwen2.5:7b\nllava\ndeepseek-r1:7b", protocol:"auto" },
3438:     compat: [{ base:"", key:"", models:"" }]
3439:   },
...
3461:     tavilyKey:"",
```

Written on every settings save (`24504-24505`, `24577`) and serialized whole by `saveState()` → `localStorage.setItem(LS_KEY, ...)` (`6152`, `8028`). `LS_KEY` is `"chatbox_lite_v1"` (`2643`).

- **No encryption.** No `EncryptedSharedPreferences`, no keystore, no crypto anywhere in native code (`grep` for `encrypt` over `app/src/main` returns nothing).
- **No backup exclusion** — see §2.
- **Only good news:** export redacts keys (`24999-25014`) and import clears them. That protects exported files, not the on-device store.

### Chat transcripts — two stores

1. **localStorage blob** `chatbox_lite_v1` (`2643`), plus the corrupt-data copy at `chatbox_lite_v1_corrupt` (`6005`). Whether chats are in it depends on a flag:
   ```javascript
   6193:   // C5-evict: with the flag set, chats are NOT part of the LS payload at all. Done last
   ```
2. **Plain JSON on the SD card** — the current primary store (`6450`, `6469`, `6185`):
   ```javascript
   6450:    Mirrors chats to Download/OmniConduit/chats/ as a best-effort BACKUP COPY.
   6469: const CHAT_INDEX_NAME = "index.json";
   6185:   //    in Android app data (chats/<file>.json + index.json), which has no such budget.
   ```
   Written through the `HtmlShell` bridge into `Download/OmniConduit/chats/<slug>.json` (`HtmlShellSaver.kt:56-60`). **Public, world-readable Downloads** — any app with storage access (or a synced Downloads folder, or an adb pull) reads every transcript, prompt and attachment reference in cleartext.

Other plaintext stores: `chatbox_lite_composer_draft` (`2649`), `chatbot_code_micro_apps_v1` (`18936`), `officedoc.debug` (`14643`), `omniconduit_rag_packs` IndexedDB (`9773` — whole document corpora).

---

## 5. Other common rejection triggers

### Cleartext traffic
`android:usesCleartextTraffic` is **not set** anywhere (manifest or merged manifest) and no `networkSecurityConfig` exists. On `targetSdk 36` the platform default is `false`, so cleartext is blocked by the OS — but the app keeps offering cleartext inputs:
- `NetworkPolicy.kt:159` rejects non-https (`if (url.scheme != "https") return false`), so the shell blocks `http://host`. Consistent.
- Yet the page still advertises local plaintext endpoints in Settings (`chatbot-code.html:1775`): `Ollama→http://localhost:11434 · llama.cpp→http://localhost:8080 · LM Studio→http://localhost:1234`. All unreachable through the shell.

### Exported components
- **`MainActivity`** — `exported="true"` (`AndroidManifest.xml:31`), `launchMode="singleTask"` (`33`), unprivileged. Accepts an arbitrary intent extra and URI; only used for a "ports" toggle (`328-334`), but the `omniconduit://` scheme is claimable by any app that fires such an intent.
- **`androidx.activity.ComponentActivity`** — `exported="true"`, no permission (merged manifest `100-103`). Pulled in by the `androidx.activity` dependency; a bare exported activity the app never declared.
- **`ProfileInstallReceiver`** — `exported="true"` but guarded by `android.permission.DUMP` (merged `105-110`). Acceptable.
- **`PreviewActivity`** (`androidx.compose.ui.tooling`) — `exported="true"` (merged `74-76`). `build.gradle.kts:53` has it under `debugImplementation`, so debug-build only.
- **FileProvider** — `exported="false"` with `grantUriPermissions` (`48-56`), paths limited to `cache/camera` and `cache/picked` (`file_paths.xml:3-4`). Clean.

### Deceptive UI / hidden features / policy links

- **No privacy policy, no terms, no EULA anywhere.** `grep` for `privacy|terms of service|EULA` over the 1.65 MB HTML returns only an unrelated filename (`API_資料留存政策.md`, a Chinese doc name at `11306`). There is no placeholder link either — the disclosure simply does not exist, which is its own Play problem for an app with camera/mic/location.
- **No account deletion / data-deletion path** and no Data safety declaration to match.
- **Hidden settings entry point** — the allow-list editor and splash toggle are reachable **only** by long-pressing the app icon → "Settings" shortcut (`shortcuts.xml:5-16`), advertised to the page only after a request already failed (`MainActivity.kt:347`; `24488`). Not a separate in-app Settings item.
- **Hidden reset gesture** — `chatbot-code.html:27493`: `/* Debug reset (5s hold on the brand mark). Clears ONLY this flag. */` — a debug affordance shipped in the release UI.
- **Debug surface shipped** — "Chat Debug Mode" overlay is a wired back-button layer (`MainActivity.kt:182-186`), and `saveDebug` / `streamDebug` toggles are exposed in Settings (`3458-3459`).
- **Third-party branding vs. app identity** — the shipped asset is a fork of the `chatbox-lite` project (`chatbot-code.html:2089-2090`, `4115`), with the About panel saying *"a single-file browser-based multi-model chat page… open `chatbox-lite.html` in your browser"*. The Play identity (`OmniConduit`) and that description don't describe the same product, and the About text still carries the upstream project's instructions.
- **The About panel's privacy claim is false for this build** — `chatbot-code.html:4115`: *"All data is stored in localStorage and never uploaded."* In this shell, keys and transcripts are (a) put in public `Download/OmniConduit/chats/`, and (b) uploaded to whichever vendor base URL is configured, plus Tavily in the body. The upstream sentence was never revised for the fork.
- **No consent step before the first-launch three-permission request** (`27484-27492`) — permissions are requested before the user has entered any key or read anything.

---

## Worst offenders

| # | File : line | Reason |
|---|---|---|
| 1 | `chatbot-code.html:4115` | About panel claims *"All data is stored in localStorage and never uploaded"* — contradicted by transcripts in public Downloads and by every vendor fetch; a false privacy statement. |
| 2 | `res/xml/data_extraction_rules.xml:7-11` + `res/xml/backup_rules.xml:8-12` + `AndroidManifest.xml:20` | `allowBackup="true"` with fully commented-out (empty) rules — API keys, chats, RAG corpora and allow-list prefs all sync to cloud backup. |
| 3 | `chatbot-code.html:3432-3439, 3461` | Every provider API key + the Tavily key stored in cleartext inside localStorage `chatbox_lite_v1`, with no encryption and no backup exclusion. |
| 4 | `HtmlShellSaver.kt:56-60` + `chatbot-code.html:6450` | Chat transcripts mirrored as plain `Download/OmniConduit/chats/<slug>.json` in public storage, readable by any storage-capable app. |
| 5 | `MainActivity.kt:458-463` | `onGeolocationPermissionsShowPrompt` grants location to **any** origin unconditionally — no prompt, no user consent. |
| 6 | `MainActivity.kt:450-456` | `onPermissionRequest` auto-grants camera and mic to any origin without a dialog. |
| 7 | `AndroidManifest.xml:8-10` | Requests camera, mic, fine location and `MODIFY_AUDIO_SETTINGS` for a chat/HTML-workshop app; `MODIFY_AUDIO_SETTINGS` and `ACCESS_COARSE_LOCATION` have no code path at all. |
| 8 | `NetworkPolicy.kt:162` | `host.endsWith(".$it")` grants whole subdomains of an allow-listed host, and a user-added broad entry would widen the allow-list to everything. |
| 9 | `chatbot-code.html:13252` | The Tavily API key is sent in the request **body** on every extract/search, so it lands in any body-logging proxy. |
| 10 | `chatbot-code.html:1601` | The Run-mode iframe is given `camera *; microphone *; geolocation *; display-capture *; clipboard-*`, which is how the auto-grant paths get exercised. |
| 11 | merged manifest `100-103` | `androidx.activity.ComponentActivity` ships `exported="true"` with no permission — an exported, theme-only activity the app never declared. |
| 12 | `chatbot-code.html:27493`, `MainActivity.kt:182-186` | Debug affordances (5 s brand-mark reset hold, Chat Debug overlay, save/stream debug toggles) shipped in the release UI. |
| 13 | `chatbot-code.html:2595-2601, 8213` | Six remote CDN scripts and a runtime `import()` load and execute third-party code inside the shell that holds the user's keys. |
