# OmniConduit / CodeForge / Chatbot Code — Survey Report

Survey only. No implementation, no refactors. **Line numbers are authoritative for the on-disk revision: `chatbot-code.html` is 13,390 lines / 743,047 bytes.**

---

## 1. Architecture snapshot

- **App type:** Native Android app (Gradle/Kotlin, `namespace com.henry.htmlshell`) whose entire UI is **one 13,390-line single-file HTML asset** in a WebView. The folder name `ChatbotCodeHTML` is misleading — it is **not** an HTML PWA, and there is no server.
- **Shell:** `MainActivity.kt` loads `https://appassets.androidplatform.net/assets/chatbot-code.html` via `WebViewAssetLoader`. `javaScriptEnabled` + `domStorageEnabled` on; `allowFileAccess`, `allowContentAccess` **off** — no `file://` escape.
- **UI layer split:** all chat UI, gestures, settings and state live in the **HTML/JS**. Native owns only: file chooser, camera, back button, download listener, and the `HtmlShell` file bridge.
- **Storage roots:** chats/settings/microapps in **`localStorage`** — **IndexedDB does not exist anywhere** (zero matches). User files go to **public Downloads** via MediaStore, not app-private storage.
- **Storage contract** (`HtmlShellSaver.kt` 22–47): `Download/OmniConduit/media/`, `.../Drafts/`, `.../microapps/<slug>/`, `.../codehistory/<title>_<id>/`; legacy top-level `<Microapp name>/` read-only-resolved.
- **Chat model:** `state.chats[]`, each `{id,title,model,mode,systemPrompt,messages[],createdAt}`, `mode ∈ general|plan|code`. Code chats also carry `chat.project` (desk) + `chat.deskFolder`.
- **Persistence keys:** `chatbox_lite_v1` (whole app state), `chatbot_code_micro_apps_v1` (microapp index), `chatbox_lite_lang`.

---

## ITEM 1 — Image viewer from chat thumbnails

### Where thumbnails are rendered

| What | Line | Symbol |
|---|---|---|
| Message DOM builder (only one) | **6602** | `renderMessageEl(m, idx)` |
| Render loop | **6494**, 6512–6514 | `renderMessages()` |
| Thumbnail construction | **6689–6710** | inside `renderMessageEl` |
| Thumbnail CSS | 337–339, 826, 489–518 | `.msg .attachments img`, `.att-thumb` |
| Long-press wiring | **6702** | `bindLongPress(wrap, { onFire: ()=>{ saveChatImageToDownloads(a); } })` |
| Long-press engine | **3963–4016** | `bindLongPress(el, opts)` — 550 ms, 10 px slop |
| Save-to-Downloads | **3945–3960** | `saveChatImageToDownloads(att)` |
| In-app download | **3908–3915** | `downloadChatImage(att)` — **dead code, zero callers** |
| Blob resolution | **3918–3941** | `chatImageBlob(att)` |
| Image → disk | **3879–3907** | `persistChatImage(att)`, called **6961–6965** |
| Full-bytes rehydrate | **4021 / 4049** | `ensureAttachmentDataUrl`, `ensureImagesDataUrl` |

Verbatim (6691–6704):

```js
for(const a of (m.attachments||[])){
  if(a.kind==="image"){
    // Tap no longer downloads. Hold 550ms to save to system Downloads.
    const wrap = document.createElement("span");
    wrap.className = "att-thumb";
    const img = document.createElement("img");
    img.src = a.dataUrl || a.thumbUrl || "";
    img.title = (a.name || "image") + " — hold to save";
    img.alt = a.name || "image";
    img.draggable = false;
    if(!img.src){ img.alt = (a.name||"image") + " (saved)"; }
    bindLongPress(wrap, { onFire: ()=>{ saveChatImageToDownloads(a); } });
    wrap.appendChild(img);
    attEl.appendChild(wrap);
```

**Key finding: there is NO tap/click handler on the thumbnail at all.** The comment at 6693 (`Tap no longer downloads`) confirms one was deliberately removed. Item 1's tap slot is genuinely empty — a pure addition, not a replacement. There is also no `id`/`class`/`dataset` on the `img`; the closure variable `a` is the only handle back to the attachment.

### Long-press engine details that matter for adding a tap

`bindLongPress` (3963–4016) binds `pointerdown/up/cancel/leave/move` **plus** `touchstart/end/cancel/move`, suppresses `contextmenu` (4009) and `dragstart` (4010), and installs a **capture-phase click suppressor**:

```js
el.addEventListener("click", (e)=>{
  if(fired){ e.preventDefault(); e.stopImmediatePropagation(); fired = false; }
}, true);
```

Ordering caveat: `pointerup` runs `cancel()` before `click`, and `fired` is reset *inside* that capturing handler — so a new tap-to-open listener must be added separately and must not double-fire after a long-press. `bindLongPress` offers no `onTap` hook; `opts.onCancel` exists but is unused at 6702. (The regenerate chip at 6738–6753 is a second, independent 550 ms press-timer implementation.)

**Composer chips are a separate surface:** `renderAttachStrip()` **6826**, `img` at **6832**, no handlers on those images.

### How image data is stored in a chat message

Message literal (**6955–6959**, in `sendMessage()`):

```js
const userMsg = {
  role:"user", content:text,
  attachments: pendingAttachments.slice(),
  time: Date.now()
};
```

Attachment shape declared **2739**; image pushed **6902** as a **data URL** (`compressImage` → `canvas.toDataURL("image/jpeg", quality)`, **6874**). `persistChatImage` (**3885–3897**) then sets:

```js
const name = base.indexOf("Media_") === 0 ? base : ("Media_" + base);
att.name = name;  att.fileRef = name;  att.folder = HS_FOLDER_MEDIA;   // "media"
att.savedPath = r.path || "";  att.savedFolder = HS_FOLDER_MEDIA;
```

`HS_FOLDER_MEDIA = "media"` (**3762**). `slimAttachmentForStorage` (**3128–3142**) drops `dataUrl` whenever `fileRef` is set, keeping `{kind,name,mime,detail,fileRef,thumbUrl}`. **So a reloaded bubble usually has only `thumbUrl` (240 px, JPEG q0.62) + `fileRef`** — full bytes require `chatImageBlob(att)` (3918) or `ensureAttachmentDataUrl(att)` (4021).

### Existing lightbox / overlay?

- **Image viewer: NOT FOUND.** No lightbox/overlay/fullscreen bitmap viewer; no zoom/pan/pinch; no `openImage`/`showImage`/`viewImage`/`PhotoView`. The only `zoom` hits are a `cursor:zoom-in` CSS rule (312) and a comment (3673).
- **Closest precedent to copy — the Mermaid SVG lightbox:** CSS **323–328** (`.mermaid-lightbox-mask`, `position:fixed; inset:0`, `rgba(0,0,0,.72)`, `z-index:200`, `.hide` toggle); `openMermaidLightbox()` **3626–3667** (portals to `document.body`, backdrop click closes at **3642**, ✕ at 3643, Escape at 3653–3655); `closeMermaidLightbox()` **3668–3671**.
- **Generic modal infra:** `.modal-mask` 554–555; instances `#settingsModal` 1034, `#versionsModal` 1404, `#scenarioModal` 1417; `openSettings` 11156 / `closeSettings` 11228. Also `#searchOverlay` 1460, `#notepadOverlay` 1484, `#dragOverlay` 1535. No `<dialog>` / `showModal()` anywhere.

### Platform notes — which layer owns the tap?

**The HTML layer.** Native touch handling is only: back button (MainActivity 108–116), file chooser (178–198), camera capture (217–240), `setDownloadListener` (199–201). Directly relevant constraints:

- `allowFileAccess=false`, `allowContentAccess=false` (MainActivity 132–133) → the viewer **cannot** use `file://`/`content://`; it must use `blob:`/`data:`, which `shouldInterceptRequest` explicitly permits (**146**).
- **Back button:** `canGoBack()` → `goBack()` else `finish()`. The app is a single page with no history entries, so **Android back will exit the app unless the viewer registers its own handling.**
- `<a download>` is **not** on thumbnails — only inside `triggerDownload()` (**4056**, 4083–4108), reached via `saveChatImageToDownloads` (3955). Existing i18n: `image.save.failed` / `image.save.hint` at **1834–1835** (en), **2303–2304** (zh).

### Gaps vs requested change

No click listener (tap does nothing today); no overlay/CSS; no dismiss-on-outside-tap; no open/close state; no Android-back integration; full-res only reachable via the bridge after reload.

### Recommended change points

Add a viewer near the existing modal helpers; hook it at **6702** alongside the untouched `bindLongPress`; reuse `chatImageBlob` (3918) for bytes and the Mermaid lightbox pattern (323–328 / 3626–3671) — it is the closer precedent for a media viewer than `.modal-mask`.

### Risks

**Back-button exit** (highest); `HtmlShell.readFile` rejects >16 MB (`MAX_READ_BYTES`, HtmlShellBridge **237**); attachments with no `dataUrl` and a failed read degrade to the 240 px thumbnail; must not remove the `contextmenu`/`dragstart` prevention or the click suppressor.

### Open questions

Tap on the image itself — close or not? Pinch-zoom or fit-only? Swipe between a message's images? What should Android back do? Is a blurry-thumbnail fallback acceptable?

---

## ITEM 2 — Estimated pricing + DeepSeek rates

**Reported as found. No official prices are invented; every number is quoted from the repo.**

### Token counting — two distinct systems

**A) API-returned usage** — `extractUsage()` **9781–9797**:

```js
const prompt = numOrNull(u.prompt_tokens ?? u.input_tokens);
const completion = numOrNull(u.completion_tokens ?? u.output_tokens);
const cached = numOrNull(u.prompt_cache_hit_tokens ?? u.cached_tokens ??
                         details.cached_tokens ?? u.cache_read_input_tokens);
const miss = numOrNull(u.prompt_cache_miss_tokens ?? details.cache_write_tokens);
return { prompt, completion, cached, miss };
```

Fed by 4 SSE call sites into `onUsage` (**7311–7316**, 7436): 10225, 10371, 10487, 10551. `stream_options = {include_usage:true}` sent at **10284**/**10296** for DeepSeek/Kimi/OpenRouter only. **Non-streaming (`stream:false`) usage parsing: NOT FOUND.**

**B) Local heuristic — context trimming only, never cost** — `estimateTokens()` **10952–10957** (CJK 1 char/token, else 4 chars/token), `estimateMessageTokens` **10959–10968**, used only by `fitTokenBudget` **10971–10986**. `IMAGE_TOKEN_COST = {low:300, standard:1200, high:1800}` **10958**. No tiktoken/encode/countTokens anywhere.

### Cache hits — YES, fully accounted

`usageHit`/`usageOut`/`usageMiss` **9860–9867**:

```js
function usageHit(u){ return (u && u.cached != null) ? Math.max(0, u.cached) : 0; }
function usageMiss(u){
  if(!u) return 0;
  if(u.miss != null && Number.isFinite(u.miss)) return Math.max(0, u.miss);
  const p = (u.prompt != null) ? u.prompt : 0;
  return Math.max(0, p - usageHit(u));
}
```

Miss prefers the API field, else `prompt − cached` — so cached tokens are not double-billed. With no cache field, `usageHit` returns 0 and the whole prompt bills at the miss rate. Request-side plumbing: `promptCacheKeyFor(chat)` **9771–9775**, `core.prompt_cache_key` **10281** (gated 10280).

### Price table — hardcoded defaults, **9819–9833**

```js
/* USD / 1M tokens. Official-ish Aug 2026 list prices. Edit in Settings → Costs. */
const DEFAULT_COSTS = {
  k3:     { miss:3,    hit:0.30,  out:15 },
  k26:    { miss:0.95, hit:0.16,  out:4 },
  k27:    { miss:0.95, hit:0.19,  out:4 },
  kother: { miss:0.60, hit:0.10,  out:3 },
  dsTz: "Asia/Hong_Kong",
  dsWeekdaysOnly: true,
  dsPeak1: "09:00-12:00",
  dsPeak2: "14:00-18:00",
  dsfOff: { miss:0.22, hit:0.007, out:0.66 },
  dsfPk:  { miss:0.44, hit:0.014, out:1.32 },
  dspOff: { miss:0.66, hit:0.022, out:1.98 },
  dspPk:  { miss:1.32, hit:0.044, out:3.96 }
};
```

| Model (UI label) | input/miss | output | cache hit | line |
|---|---|---|---|---|
| Kimi K3 (`k3`) | 3 | 15 | 0.30 | 9821 |
| Kimi K2.6 (`k26`) | 0.95 | 4 | 0.16 | 9822 |
| Kimi K2.7 Code (`k27`) | 0.95 | 4 | 0.19 | 9823 |
| Kimi other (`kother`) | 0.60 | 3 | 0.10 | 9824 |
| **V4 Flash off-peak** (`dsfOff`) | 0.22 | 0.66 | 0.007 | 9829 |
| **V4 Flash peak** (`dsfPk`) | 0.44 | 1.32 | 0.014 | 9830 |
| **V4 Pro off-peak** (`dspOff`) | 0.66 | 1.98 | 0.022 | 9831 |
| **V4 Pro peak** (`dspPk`) | 1.32 | 3.96 | 0.044 | 9832 |

All **USD per 1M tokens**. The comment self-labels "Official-ish" — the author's own hedge. **No prices exist for OpenAI/Anthropic/Gemini/Ollama/OpenRouter/LM Studio**; those show tokens only.

### Model → rate mapping

`costProviderKind()` **9904–9912** (regex on provider id / endpoint host / model), `ratesForCall()` **9913–9930**:

```js
if(kind === "ds"){
  const pro = /v4[-_.]?pro|\bpro\b/i.test(model||"");
  const peak = isDeepSeekPeak(ts);
  if(pro) return peak ? c.dspPk : c.dspOff;
  return peak ? c.dsfPk : c.dsfOff;
}
```

Peak clock: `isDeepSeekPeak` **9898–9903**, `parseWindowMins` 9868–9872, `clockInTz` 9879–9897. Defaults: `dsTz "Asia/Hong_Kong"`, weekdays only, peaks `09:00-12:00` and `14:00-18:00`. **Peak is chosen from `m.time` (stored message timestamp), not request time.** `kimiFamily` **8984–8991** silently falls back to `"k26"` for unknown Kimi models (8990).

### The formula — **9931–9942**

```js
function estimateUsageUsd(u, modelId, ts){
  const rates = ratesForCall(modelId, ts);
  if(!rates || !u) return null;
  const usd = (usageMiss(u)*rates.miss + usageHit(u)*rates.hit + usageOut(u)*rates.out) / 1e6;
  return usd;
}
function fmtUsd(n){
  if(n == null || !Number.isFinite(n)) return "";
  if(n <= 0) return "$0.000";
  if(n < 0.001) return "<$0.001";
  return "$" + n.toFixed(3);
}
```

- **Unit: per 1M tokens** — proven by the `/ 1e6` divisor (9934), the header comment (9819), and the UI text (1303 / i18n 1871; zh 2340 `单位：美元 / 百万 tokens`).
- **Cached input billed differently: YES** — separate `rates.hit` term, much lower than `miss` for every model.
- **Per-model**, resolved through per-provider detection: family + peak tier. Not per-provider-only.
- Rounding only in `fmtUsd` (3 dp); `estimateUsageUsd` keeps full precision. Returns `null` (nothing shown) for non-Kimi/DeepSeek providers or missing usage.

`sessionCostUsd()` **9943–9957** sums every assistant message with usage, priced per message via `m.modelId` (correct across a mid-session model switch), **recomputed on every render → O(n²) per session**.

### UI

`<div class="meta">` per assistant bubble (template **6646**), updated by `usageMetaFor()` **9958–9969** → `formatUsageMeta()` **9805–9817** → `in <k> · cache <k> · out <k> · $x.xxx · Ns`. Settings → Costs tab **1041**, panel **1302–1367**, intro **1303** / i18n **1871**: *"USD per 1M tokens. Estimates only — edit when the vendor changes list prices. Applied to Kimi / Moonshot and DeepSeek. Other providers show tokens only."* Populate **11206–11226** (`fillTrio`), save **11293–11311** (`readTrio` → `state.costs`). **NOT FOUND:** any global/lifetime spend counter, badge, dashboard, or chart.

### Checklist — every file/constant to update

**One file only:** `app/src/main/assets/chatbot-code.html`.

1. **9819** — comment (replace "Official-ish Aug 2026" with the effective date).
2. **9829–9832** — the four DeepSeek tiers `{miss,hit,out}`.
3. **9825–9828** — only if official peak windows change; plus their stale restatements at **1335/1336/1339/1340** and i18n **1879/2348**.
4. **9821–9824** — only if Moonshot changes too.

No change needed (consumers): 9834–9859, 9860–9867, 9904–9930, 9931–9942, 9943–9969, 9805–9817, 6646, 7311–7316, 7436, Settings 1302–1367 / 11206–11226 / 11293–11311, i18n 1871–1886 + 2340–2355.

**🔴 Critical gotcha:** `getCosts()` (**9843–9859**) falls back to `DEFAULT_COSTS` **per key**, and `saveSettings` writes **all** keys into `state.costs` persisted under `LS_KEY = "chatbox_lite_v1"` (**1566**). **Any user who has ever saved Settings holds a frozen snapshot of the OLD prices that overrides new defaults.** Editing constants alone will not update existing installs — a migration/version flag (precedent: `microAppAiPromptV1`, 3068) or a "reset to current rates" button is required.

Adjacent non-price constants: `IMAGE_TOKEN_COST` 10958, `CODE_MAX_OUTPUT_TOKENS` 10994, `MAX_OUTPUT_TOKENS_CEILING` 10995.

### Open questions

**Please confirm the official DeepSeek rates** (input, output, cache-hit, cache-miss) and the unit. Do current rates still have a **peak/off-peak** schedule? Are `deepseek-flash`/`deepseek-v4-pro` real API ids or aliases (mapping site **NOT FOUND** — default models at **1592**)? Is the silent `kimiFamily → "k26"` fallback intended? Should existing users be migrated or only fresh installs?

---

## ITEM 3 — Default history message count → 100

**Fully located and unambiguous.** Internal name: `historyN`. **Global, not per-chat.**

| Aspect | Location |
|---|---|
| **Default constant** | **1623** `historyN:40,` in `DEFAULT_STATE.general` |
| **UI input** | **1238** `<input id="cfg_history_n" type="number" min="2" step="1" value="40" inputmode="numeric">` |
| Label i18n | **1945** en "History messages kept (context length)"; **2414** zh 历史消息保留条数（控制上下文长度） |
| Load into UI | **11181** `…value = state.general.historyN;` |
| Save from UI | **11251** `state.general.historyN = Number(…value)||40;` |
| **Chokepoint** | **10939–10948** `lastN(messages, chat)` |
| Persistence | `localStorage["chatbox_lite_v1"]` → `state.general.historyN`; merged at **3038** |

### Where applied

```js
function lastN(messages, chat){
  const n = Math.max(2, Number(state.general.historyN)||40);
  let start = 0;
  for(let i=messages.length-1;i>=0;i--){
    if(messages[i].role === "divider"){ start = i+1; break; }
  }
  const slice = messages.slice(start).filter(m => m.role !== "divider" && m.role !== "system-note");
  return fitTokenBudget(slice.slice(-n), chat);
}
```

Slice is `slice.slice(-n)` (**10947**). **This is request-context only.** All 5 call sites are request builds, so every provider is consistently covered: **10618** (`buildOpenAIMessages`, itself called 10091 and 10252), **10699** (Ollama), **10786** (Claude), **10849** (Gemini), **7170** (image-allowance computation).

**Never applied to:** UI rendering (full transcript always renders), persistence, or new-chat creation. Stored history is capped separately by `PERSIST_MSG_CAP = 200` (**3149**, applied **3264**) — an independent number governing what is *saved*, not what is *sent*. "My history vanished" reports more likely trace to that cap or to the divider feature (4298, 5913) than to `historyN`.

### Separate defaults per mode?

**NOT FOUND — one global value for all modes.** `historyN` appears only at 1238, 1623, 1945, 2414, 10940, 11181, 11251; `c.historyN`/`chat.historyN` return nothing. Modes have their own reasoning-effort settings (1611–1613) and prompts, but no mode-specific history limit. `CODE_MAX_OUTPUT_TOKENS` (10994) is *output* tokens. **Not per-chat** either — `lastN`'s `chat` arg is used only for `fitTokenBudget`, so the per-chat plumbing exists but is unused.

### Missing / 0 / negative handling

`Math.max(2, Number(state.general.historyN)||40)` (**10940**):

| Stored value | Result |
|---|---|
| missing / `undefined` / `null` | NaN → `\|\|40` → **40** |
| **`0`** | `0\|\|40` → **40** — **0 is unreachable; "send no history" is impossible** |
| NaN / garbage string | falsy → **40** |
| negative (e.g. `-5`) | truthy → `Math.max(2,-5)` → **2** |
| `1` | → **2** |
| huge (`1e9`) | **not clamped**; `slice(-1e9)` = everything, bounded only by `fitTokenBudget` |
| fractional (`2.7`) | not floored; `slice(-2.7)` → effectively 2 |
| `"100"` | → 100 |

Asymmetric: **0 → 40, but 1 or −5 → 2.** `min="2"` (1238) is browser-level only; `saveSettings` (11251) applies **no clamp**, so 0/negatives persist and only `lastN` protects. Note `contextTokenBudget` (**1622**, default `""` = off) is a second, easily-confused context setting that only further shrinks the window.

### Recommended change & risks

**Change all three `40`s: 1623, 1238, 11251.** Missing any one leaves an inconsistency (defaults 100 but the save-fallback silently reverts to 40). Consider also the runtime `||40` at 10940.

**Risk:** 40 → 100 is roughly **2.5×** the average prompt — higher cost and more context-overflow errors (`msg.error.contextMaybe`, 2067) on small-context models, and `contextTokenBudget` is **empty/disabled by default**, so nothing protects the user.

### Open questions

Migrate existing users (who keep their stored 40) or new installs only? Seed the token budget at the same time?

---

## ITEM 4 — Delete local data by age (subfolders + chats)

**Answer: chats have metadata timestamps; files have `mtime`. But two hard native-bridge blockers make code-history cleanup impossible from JS today.**

### localStorage layout — exactly 4 key strings

| Key | Contents |
|---|---|
| `chatbox_lite_v1` (**1566**) | **the entire app state** — chats+messages+desk project+history, settings+API keys, notepad |
| `chatbot_code_micro_apps_v1` (**7773**) | saved micro-app list |
| `chatbox_lite_lang` (1569, 2607) | `"en"`\|`"zh"` |
| transient debug key (2716–2725) | set then `removeItem` |

All 11 sites: 1569, 2607, 2716, 2717, 2725, 3028, 3300, 3319, 3333, 7776, 7782. `localStorage.clear()` and `localStorage.key(`: **NOT FOUND**. Notepad lives inside `state.notepad`, not its own key. **IndexedDB: NOT FOUND.** Native `SharedPreferences` is used **only** for the one-shot migration flag (`htmlshell_migration` / `downloaded_v2`, HtmlShellSaver 597–598).

### Disk layout

```
Download/
├── OmniConduit/
│   ├── media/Media_*.jpg            chat photos
│   ├── Drafts/                      unsaved / unnamed work
│   ├── microapps/<slug>/index.html  NEW saved microapps
│   ├── codehistory/<title>_<id>/
│   │   ├── index.html               the runnable file
│   │   └── history/<entryId>.html   per-edit snapshots
│   └── <LegacyAppName>/             legacy microapp files (read-only)
└── <name>                           system Downloads root (long-press photo saves)
```

At most **two levels** under `OmniConduit` (HtmlShellSaver **324**). `Drafts/` is shared with placeholder-named apps (`folderForSavedAppName`, **3813–3817**).

### Entity definitions & linking

**Chat** — `newChat()` **4208–4213**: `{id,title,model,systemPrompt,mode,messages:[],createdAt:Date.now()}`. Optional later fields: `titleLocked`, `autoTitleDone`, `kind:"scenario"`, `scenario`, `contextSummary`, `memoryHistory`, `project`, `deskFolder`, `isWelcome`, `liveStamp`. Creation sites: 2643, 4215, 4586, 7899, 8549, 12951. **No `updateChat`/`patchChat` exists** — the idiom is direct mutation via `state.chats.find()`, then `saveState(); renderChatList();`. Unknown fields round-trip free through the shallow merge (3036–3040).

**Microapp** — `upsertMicroApp()` **7784–7815**:

```js
const i = list.findIndex(a => a.name === name);
const base = { name, updatedAt: now, createdAt: i>=0 ? list[i].createdAt : now };
…
item = Object.assign(base, { folder, file, size: blob.size, mtime: now });
```

Fields: `name` (**the primary key**), `createdAt`, `updatedAt`, `folder`, `file`, `size`, `mtime`, optional `html` (LS fallback). **No `id`, no manifest.** Folder = `"microapps/" + sanitizeFolderName(name)` (3779). `deleteMicroApp` **7816–7818** is one line and **never touches disk**.

**Code history — dual-stored (LS *and* disk).** LS/RAM: `editorSnapshot()` **5446–5457** → `{id: uid(), path, before, after, prompt:"", userAt:null, fullRewrite:false, at: Date.now()}`; also pushed at 7731, 7758; capped 50 (`trimDeskHistory`, 7534). Disk: **7653** `htmlShellCallSave("history/" + entry.id + ".html", b64, "text/html", folder)`; read back 7672. **Dual-storage interacts with deletion:** `slimDeskHistoryEntry` (**3150–3168**) keeps `after` only for the newest `DESK_SNAPSHOTS_KEEP = 3` (**3147**) *and* only when `!e._histFile` — **once on disk, LS drops the body.**

**Chat image** — `persistChatImage` **3879–3907**, name `Media_<sanitized-original-name>`, flat in `media/`. **The chat id is NOT in the filename**; the only link is `msg.attachments[].fileRef`/`folder` in the JSON.

### Chat ↔ folder linkage (the mechanism that makes protection enforceable)

`deskFolderForChat()` **7568–7578** derives `sanitizeFolderName(title + "_" + id)`, then:

```js
const stored = storedDeskFolder(chat);   // chat.deskFolder, or files[*].folder
if(stored) return stored;
const legacy = detectLegacyDeskFolder(chat, slug);
if(legacy) return legacy;
return codeHistoryFolderForSlug(slug);   // "codehistory/<slug>"
```

`rememberDeskFolder()` **7581–7588** persists it. **The folder is STICKY** (comment 7543–7547): legacy desks at top-level `<title>_<id>/` never migrate, and renaming a chat does **not** move the folder — folder↔title drift is normal. **`chat.deskFolder` is the authoritative link; never re-derive it.**

### Timestamp coverage

| Entity | created | updated | file mtime |
|---|---|---|---|
| Chat | ✅ `createdAt` | ❌ **`updatedAt` READ at 11695 but NEVER WRITTEN — dead field** | ❌ |
| Message | — | — | — (has `time`, 6955/6782) |
| Image attachment | ❌ | ❌ | ✅ |
| Code-history entry | ❌ | — | ✅ `at` (5446–5457) |
| Code-history file | ❌ | ✅ | ✅ (**but not listable — see blockers**) |
| Microapp | ✅ `createdAt` | ✅ **`updatedAt` (the only real one)** + `mtime` | ✅ |
| Desk `index.html` | ❌ | ✅ `version` counter | ✅ |
| Note/todo | — | — | — (`time`, `due`) |
| **`lastOpened`/`lastActiveAt`/`lastMessageAt`** | **NOT FOUND anywhere** | | |

Chat recency display uses the last message's `time` (11694–11701), not a chat field. The lone `chat.updatedAt` read at **11695** (`let ts = chat && (chat.updatedAt || chat.createdAt) || 0;`) is a **one-line fix** for real chat recency.

### Existing delete / clear / wipe inventory

| Function | Line | Deletes | Wired |
|---|---|---|---|
| `deleteChat(id)` | **4227** | LS record only — **orphans all disk files** | ✅ swipe-left 6438, 🗑 6356 |
| `deleteMicroApp(name)` | **7816** | LS record only, one line, **never touches disk** | ✅ `runDeleteSelected` 8171 |
| `clearContext()` | **4276** | LLM context only (divider), keeps messages | ✅ 999 |
| `removeDivider(idx)` | 4305 | divider marker | ✅ |
| `trimDeskHistory(pr,max)` | 7534 | caps edit log at 50 | auto |
| `dropDeskFileBodies(s)` | 3190 | serialize-time clone only | auto |
| `deleteNote` / `deleteTodo` | 12031 / 12208 | notepad items | ✅ |
| `removeCompatProvider(idx)` | 11147 | config entry | ✅ |
| reset/clear-all preview/drag | 12148 / 6300 | transient UI | ✅ |
| import | 11572–11589 | replaces state, **deletes no disk files** | ✅ |
| `PERSIST_*` caps | 3148–3149, 3264/3267 | auto-trim by `createdAt` | auto |

**No wipe / clear-all / purge / reset-everything exists. NOT FOUND.**

**🔴 BIGGEST FINDING: `HtmlShell.deleteFile` is exposed by the Kotlin bridge but is NEVER CALLED from the HTML — ZERO call sites.** There is no JS path anywhere that deletes a file from `Download/OmniConduit/`. Every existing "delete" orphans its disk files. (`listFiles` *is* called: 4978–4990, 5276.)

### Unsafe to delete

API keys (`config` 1592–1597 plaintext + `tavilyKey` 1619); the 4 active chat ids (1583–1586; `deleteChat` re-points at 4233–4240); streaming chats (4229); `currentRunName`/`currentRunHtml`; **`codehistory/<slug>/index.html` — often the ONLY copy, since LS drops file content once `fileRef` is set**; `history/<entryId>.html` bodies; `media/Media_*` referenced by surviving messages; shared `Drafts/`.

### Can an X-days purge use file mtime alone? **NO — two hard blockers**

**(a) `listFiles` cannot list nested folders.** `listFromDownloadsBase` filters at HtmlShellSaver **324**: `if (sub.count { it == '/' } > 1) continue // at most one level`. So `codehistory/<slug>/index.html` (1 slash) **is** listed, but **`codehistory/<slug>/history/<entryId>.html` (2 slashes) is SILENTLY SKIPPED.** Legacy path identical (422–442, 444 never recurses). `listFiles(folder)` is exact-`RELATIVE_PATH` single-folder only (303–308).

**(b) `deleteFile` cannot delete a nested path.** Bridge `validateFileName` (**220–227**) rejects any name containing `/`; `sanitizeFolder` (**519–536**) accepts max **2** segments, so `"codehistory/<slug>/history"` (3 parts) collapses to `"codehistory_<slug>_history"` → nonexistent folder → delete fails. `deleteFromDownloads` (Saver **393–400**) matches one exact row.

**⇒ Code-history snapshot files are UNDELETABLE AND UNLISTABLE at any age with the current bridge. This requires a Kotlin change (recursive list flag and/or multi-segment delete). Unfixable from JS — confirm the bridge can be modified.**

Also: `saveFile` overwrites in place (Saver 241–249), so **mtime = last edit, not creation**; a never-re-edited old desk looks identical to an orphan. `media/` filenames carry no timestamp when `att.name` exists (3885–3886). **mtime alone cannot answer:** which chat owns a desk folder, which message owns a media file, active/streaming/running status (RAM-only), or reference-by-survivor.

**Feasible today:** `microapps/<slug>/` purging works as-is — that level is listable, deletable, and carries both `createdAt` and `updatedAt`.

### Recommended change points & risks

Native: extend `HtmlShellSaver.list`/`delete` + `HtmlShellBridge.deleteFile` for recursive/deeper paths. JS: chat sweep over `state.chats` by `createdAt` (mirroring `deleteChat`'s active-id fallback 4233–4240); file sweep off `listFiles(null)` + `mtime`. Wire `deleteFile` at last. UI in the Settings modal (11175+ region).

Risks: `deleteChat` already orphans files, so a purge makes that visible; quota pressure already triggers a 5-step degradation ladder (3285–3343); deleting a folder while Run mode has it loaded breaks the preview.

### Open questions

Age basis — `createdAt` only, or add `lastOpened` (recommended)? Purge orphan files too? Is `Drafts/` in scope? **Can the Kotlin bridge be modified?** (code-history cleanup is impossible otherwise). Permanent delete or a Trash folder? Are Download-root photo saves (invisible to `listFiles`) in scope? Fix the "delete LS record, orphan disk file" bug here or separately?

---

## ITEM 5 — Favorites (chats + microapps)

### Existing star / pin / favorite / protect? **NOT FOUND — completely greenfield**

Exhaustive regex over `star|starred|fav|favorite|favourite|pin|pinned|bookmark|protect|protected|lock|locked|archive|flag|important|saved|keep` → 15 hits, **all verified unrelated**: `cache.pin.locked` i18n (2083/2552, prefix-cache lock), Tavily `extract_depth` host-pinning (4936, 9661–9703), "Protected web-search" (9383–9467), `truncatedDismissed` dedup (11023), "chat-archive" inside a rerank prompt (11886), `titleLocked` (4252 — AI **rename** guard, not protection), `keepAlive`/`attachmentKeepRecent`/`DESK_SNAPSHOTS_KEEP` (retention counts), `kind:"scenario"` (badge). **No protection flag of any kind, and no age-based deletion exists to protect against.**

**No migration of an existing flag is needed.**

### Where a flag would live

**Chats:** add e.g. `fav:true` at `newChat()` **4208–4213**. It rides inside `chatbox_lite_v1` automatically — the merge is shallow (3036) so unknown fields round-trip with no schema change. **No `updateChat` exists**; follow the `renameChat` template (**4247–4257**: mutate → `saveState(); renderChatList(); updateTopBar();`).

**Microapps:** add `fav:true` in `upsertMicroApp` (**7788**). **🔴 Top gotcha: `base` is rebuilt from scratch and `list[i] = item` replaces the whole record — a `fav` flag would be SILENTLY WIPED on every re-save unless explicitly carried forward from `list[i]`.**

### How a protect flag should block Item 4

| Protected | Link | Enforcement |
|---|---|---|
| Chat | `chat.fav` | skip in the chat sweep |
| Its **images** | walk `chats[].messages[].attachments[].fileRef` (`folder:"media"`) | build a protected-filename set; skip those files |
| Its **code history** | **`chat.deskFolder`** (7568–7578) — authoritative and sticky | skip that folder prefix |

⚠️ **The image link is weak.** The chat id is **not** in the `Media_*` filename; attribution exists only in the message JSON. Two failure modes: (a) `PERSIST_MSG_CAP=200` (3264) slices old messages, **orphaning disk refs**; (b) two chats sharing an original filename **collide** into one file (3886 uses the original name), so a file cannot belong to exactly one chat. `fileRef` itself does survive `slimAttachmentForStorage`, so attribution is only as durable as the message array.

✅ The code-history link is **solid**: `chat.deskFolder` is authoritative, and `suggestedRunSaveName()` (8119–8127) falling back to `chat.title` means chat and microapp often share a name — a useful but **soft** heuristic, not a hard link.

### UI surfaces for a favorite toggle

**(a) Chat list — `renderChatList()` 6316–6387.** Per-row actions **already exist**:

```js
<span class="actions">
  ${editBtn}
  <button class="icon-btn" data-act="rename" title="…">✎</button>
  <button class="icon-btn" data-act="delete" title="…">🗑</button>
</span>
```

with `data-act` dispatch at **6351–6358** (`e.target.closest("button")?.dataset.act`). **This is the cleanest insertion point: add `<button data-act="fav">` plus one `else if(act==="fav")` branch — no new event plumbing.** No kebab/context menu exists.

Existing row gestures to coexist with: **left-swipe = delete** (6434–6440), **right-swipe = retitle** (6441–6455) — **both swipe directions are already taken**; `bindChatItemSwipe` (6389–6485) owns `touchstart`/`touchmove` on the row; desktop drag-reorder (6359–6382). `bindLongPress` (3963) is reusable but would contend with the swipe bindings.

**(b) Chat header — 961–976.** `scenarioBtn` (965) is the exact precedent for an optional per-chat header button (shown/hidden), and `updateTopBar()` (**6488–6492**) is where it would be refreshed.

**(c) Microapp launcher — there is NO grid/list.** The only surface is a `<select id="runAppSelect">` (**1022**), populated by `refreshRunAppSelect()` (**8105–8118**) as `<option value="${a.name}">` — **text only; per-row buttons are impossible inside a native `<select>`**. Delete is a separate button `runDeleteBtn` (1026) → `runDeleteSelected()` (8171–8177). A microapp favorite would need a new element (e.g. a ★ button beside `runDeleteBtn` acting on the selection, or a `★` prefix in the option text).

### Existing sort/filter

`renderChatList` filters by **mode only** (**6320**) and renders in raw array order (newest-first via `unshift` 4215, plus manual drag). **No sort toggle, no filter chips, no favorites concept.** "Favorites first" would be a new partition applied after 6320 and before the 6321 loop — clean to add. Chat *search* is a separate overlay (`renderSearchList` 11754–11776), not a list filter.

### Existing deletion protection

**None.** `deleteChat` (4227) guards only with `confirm()` (4228) — it will happily delete the last chat, the active chat, or a streaming chat. The only "cannot delete" behavior is post-hoc re-creation so the UI is never empty (**4241–4244**). `deleteMicroApp` has no guard beyond `confirm()` in `runDeleteSelected` (8174).

### Recommended change points & risks

Chat flag: `newChat()` **4208**; toggle branch in `renderChatList` **6351–6358**; row markup **6346–6350**. Microapp flag: `upsertMicroApp` **7788** (must copy `fav` forward). Protection consumed by the Item-4 purge via `chat.deskFolder` (7568) + attachment `fileRef` walk.

Risks: **`upsertMicroApp` wiping the flag on re-save (top risk)**; `PERSIST_CHAT_CAP=500` (3267, sorted purely by `createdAt`) and `PERSIST_MSG_CAP=200` can silently drop favorited content regardless of the flag; both row swipe directions are occupied; every new UI string needs **both** `en` (~1670–2120) and `zh` (~2120–2590) i18n entries.

### Open questions

Pin to top, or star + protect only? One flag or two (visible favorite vs separate deletion lock)? Should `PERSIST_*` caps spare favorited content? Should favoriting a microapp protect its files and code history too? Should favorites survive export/import (11572–11589)?

---

## 3. Cross-cutting map

### Storage tree

```
localStorage                                    (IndexedDB: NOT FOUND)
├── chatbox_lite_v1                             ← entire app state
│   ├── theme, lang
│   ├── chats[] ── {id,title,model,mode,systemPrompt,messages[],createdAt,
│   │               titleLocked?,autoTitleDone?,kind?,scenario?,contextSummary?,
│   │               memoryHistory?,project?,deskFolder?,isWelcome?,liveStamp?}
│   │     ├── messages[] ── {role,content,time,usage?,reasoning?,thought?,truncated?,attachments[]}
│   │     │     └── attachments[] ── {kind:"image",name,fileRef,folder:"media",
│   │     │                           dataUrl?,thumbUrl?,mime,detail?,savedPath?,savedFolder?}
│   │     └── project (desk) ── {files:{"index.html":{content,version}}, history[], currentFile}
│   ├── activeChatId, activeGeneralChatId, activePlanChatId, activeCodeChatId
│   ├── notepad {notes[], todos[]}
│   ├── config {openai,kimi,claude,gemini,ollama,compat} + API keys
│   └── general {historyN:40, contextTokenBudget:"", prompts, …}
├── chatbot_code_micro_apps_v1 ── [{name,folder,file,size,mtime,createdAt,updatedAt} | {name,html}]
└── chatbox_lite_lang

Android SharedPreferences
└── htmlshell_migration {downloaded_v2:bool}     ← migration flag ONLY

Download/                                        (MediaStore, API 29+)
├── OmniConduit/{media,Drafts,microapps/<slug>,codehistory/<title>_<id>/{index.html,history/*.html}}
│   └── <LegacyAppName>/                         read-only legacy
└── <name>                                       system root (photo long-press save; invisible to listFiles)

cacheDir/camera/capture_*.jpg                    transient
```

### Timestamp coverage

| Entity | created | updated | file mtime | favorite/protect |
|---|---|---|---|---|
| Chat | ✅ `createdAt` | ❌ read-only dead field (11695) | ❌ | ❌ |
| Message | — (`time` 6955/6782) | — | — | ❌ |
| Attachment (image) | ❌ | ❌ | ✅ | ❌ |
| Code-history entry (RAM) | ❌ (`at` 5446) | — | ✅ (if on disk) | ❌ |
| Code-history file (disk) | ❌ | ✅ | ✅ **but unlistable/undeletable** | ❌ |
| Microapp | ✅ `createdAt` | ✅ `updatedAt` + `mtime` | ✅ | ❌ |
| Desk `index.html` | ❌ | ✅ `version` | ✅ | ❌ |
| Note / todo | — (`time`,`due`) | — | — | ❌ |
| Settings | n/a | n/a | n/a | n/a |
| **`lastOpened`/`lastActiveAt`** | **NOT FOUND anywhere** | | | |

### Gesture / click handlers for thumbnails

| Handler | Line | Behavior |
|---|---|---|
| `bindLongPress(wrap,…)` | **6702** | 550 ms hold → `saveChatImageToDownloads(a)` |
| Long-press engine | **3963–4016** | pointer + touch; `contextmenu`/`dragstart` prevented; capture-phase click suppressor |
| **Tap / click on thumbnail** | **NONE — NOT FOUND** | comment 6693: "Tap no longer downloads" |
| `chatImageBlob(att)` | **3918–3941** | dataUrl → microAppReadFile → readFile → thumbUrl |
| `ensureAttachmentDataUrl` | **4021** | full-bytes rehydrate |
| `downloadChatImage(att)` | **3908–3915** | **dead code, zero callers** |
| Composer chip `img` | **6832** | no handlers |
| Native tap handling | — | **none**; native owns only back/chooser/camera/downloads |

### Pricing constants

| Constant / UI | Line | Value | Notes |
|---|---|---|---|
| `DEFAULT_COSTS` | **9819–9833** | see table | `/* USD / 1M tokens. Official-ish Aug 2026 list prices. */` |
| `k3` | 9821 | miss 3 / hit 0.30 / out 15 | Kimi |
| `k26` | 9822 | miss 0.95 / hit 0.16 / out 4 | silent fallback target |
| `k27` | 9823 | miss 0.95 / hit 0.19 / out 4 | |
| `kother` | 9824 | miss 0.60 / hit 0.10 / out 3 | |
| `dsfOff` / `dsfPk` | 9829 / 9830 | 0.22/0.007/0.66 · 0.44/0.014/1.32 | **V4 Flash** |
| `dspOff` / `dspPk` | 9831 / 9832 | 0.66/0.022/1.98 · 1.32/0.044/3.96 | **V4 Pro** |
| `dsTz`/`dsWeekdaysOnly`/`dsPeak1`/`dsPeak2` | 9825–9828 | Asia/Hong_Kong · true · 09:00-12:00 · 14:00-18:00 | peak clock |
| Formula | **9934** | `(miss*r.miss + hit*r.hit + out*r.out) / 1e6` | per **1M** tokens |
| `fmtUsd` | 9937–9942 | `"$"+n.toFixed(3)`, `"<$0.001"`, `"$0.000"` | |
| `extractUsage` | 9781–9797 | `{prompt,completion,cached,miss}` | |
| `ratesForCall` | 9913–9930 | model → tier | |
| `IMAGE_TOKEN_COST` | 10958 | 300/1200/1800 | not currency |
| Default models | 1592 | `deepseek-flash`, `deepseek-v4-pro` | mapping NOT FOUND |

### History-N setting location

| Aspect | Location |
|---|---|
| Default | **1623** `historyN:40` |
| UI | **1238** `#cfg_history_n`, `value="40"`, `min="2"` |
| Load / Save | **11181** / **11251** (`\|\|40`) |
| Chokepoint | **10939–10948** `lastN()` → `slice.slice(-n)` → `fitTokenBudget` |
| Call sites | 10618, 10699, 10786, 10849, 7170 |
| Persistence | `chatbox_lite_v1` → `state.general.historyN` |
| Per-mode / per-chat | **NOT FOUND / NO — global** |
| `0` handling | → **40**; negatives → **2** |

---

## 4. Implementation order suggestion (no code)

Ordered by dependency and risk:

1. **Item 3 — history N → 100.** Three one-line constant edits (1623, 1238, 11251). Trivial, no dependencies. Decide the migration question first.
2. **Item 1 — tap-to-view image.** Self-contained: one hook point (6702) plus a new overlay using the Mermaid-lightbox pattern (323–328 / 3626–3671). Resolve the Android-back contract early, since it shapes open/close.
3. **Item 2 — pricing rates.** Mechanically simple (literals in `DEFAULT_COSTS`, 9819–9833) but **blocked on you confirming official rates**. Existing installs need a migration flag because saved `state.costs` overrides defaults.
4. **Item 5 — favorites.** Must land **before** Item 4, since Item 4 consumes the protect flag. Chat flag in `newChat` (4208) + toggle in `renderChatList`'s `data-act` dispatch (6351–6358); microapp flag in `upsertMicroApp` (7788) with careful carry-forward.
5. **Item 4 — age-based deletion.** Last: depends on Item 5's flags and is the only item needing a **native Kotlin change**. Two blockers to resolve first — (a) `listFiles` skips 2-slash paths (Saver 324), (b) `deleteFile` can't take a nested path (Bridge 220–227, Saver 519–536). Build the chat sweep first (pure LS), then the file sweep, then wire protection.

**Cross-cutting:** write one **protected-ids resolver**, built from `chat.fav` → `chat.deskFolder` + attachment `fileRef`, and consume it from every deletion path so protection cannot drift between `deleteChat`, the age purge, and any future wipe. Also note the prerequisite plumbing opportunity: `chat.updatedAt` is already read at 11695 but never written — one line gives real chat recency for both features.

---

## 5. Questions for you before coding

**Item 1**
1. Tap on the image **itself** — close the viewer, or do nothing (only outside/overlay closes)? Your spec implies the latter.
2. Pinch-zoom/pan, or fit-to-screen only?
3. Swipe between multiple images of one message?
4. Android back — close the viewer (recommended) or exit the app?
5. Post-reload, full-res comes from `readFile` (16 MB cap); if it fails, is the blurry 240 px thumbnail acceptable?
6. Should composer chips (6832) and markdown-emitted `<img>` also open the viewer?

**Item 2**
7. **Confirm the official DeepSeek rates** (input, output, cache-hit, cache-miss) and the unit.
8. Do current rates still have a **peak/off-peak** schedule? If not, hide or keep the `ds_peak*` UI?
9. Are `deepseek-flash`/`deepseek-v4-pro` real API ids or aliases?
10. Is the silent `kimiFamily → "k26"` fallback (8990) intended?
11. Migrate existing users' saved rates, or only fresh installs?

**Item 3**
12. Migrate existing users to 100, or new installs only?
13. Seed `contextTokenBudget` at the same time, to avoid context-overflow errors?
14. Should `0` become meaningful ("send no history"), or keep the floor at 2?

**Item 4**
15. Age basis: `createdAt` only, or add `lastOpened` (recommended)? Or write the already-read `chat.updatedAt`?
16. **Can `HtmlShellSaver.kt` / `HtmlShellBridge.kt` be modified?** Code-history cleanup is impossible from JS otherwise.
17. Purge orphan files (images with no owning chat) too?
18. Is `Drafts/` in scope or protected?
19. Are Download-root photo saves (invisible to `listFiles`) in scope?
20. Permanent delete, or a Trash/recycle folder?
21. Fix the "delete LS record, orphan disk file" behavior here, or separately?

**Item 5**
22. Pin favorites to the top, or star + protect only?
23. One flag or two (visible favorite vs separate deletion-protection lock)?
24. Should `PERSIST_CHAT_CAP` (500) and `PERSIST_MSG_CAP` (200) spare favorited content?
25. Should favoriting a microapp protect its files and code history too?
26. Should favorites survive export/import?

**Cross-cutting**
27. Should the app-id be embedded into new `media/` filenames going forward, to make image→chat attribution durable? (Old files keep old names — same sticky-path problem as desks.)
28. Every new UI string needs both `en` and `zh` entries, and the repo convention (rule at 1558–1562) requires the About changelog to be updated in the **same** edit — confirm that applies.
