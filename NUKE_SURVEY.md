# OmniConduit / CodeForge — Nuke Pre-Implement Survey

Revision surveyed: `app/src/main/assets/chatbot-code.html`, 13,645 lines, 758,822 bytes, mtime 2026-09-13 18:57.
Kotlin: `HtmlShellBridge.kt` (11/9), `HtmlShellSaver.kt` (11/9), `MainActivity.kt` (13/9).
Survey only. Nothing was modified.

Line numbers below are from THIS revision. Do not reuse the first survey's numbers.

---

## 1. Status one-pager

### CORE_BUILD

```
app/src/main/assets/chatbot-code.html:1586
const CORE_BUILD = "2026.09.13-i";
```

**`2026.09.13-i`** — a 2026.09.13-* letter, as expected. Consistent with the three About strings:
`...:2872` (`build:`), en `about.body` at `...:2017`, zh `about.body` at `...:2494`.
Changelog line for `i` reads "Run bar: save + picker + star on row 1; delete + export on row 2."

### Shipped items

| Item | Verdict | Citation |
|---|---|---|
| **3** — historyN default 100 | **OK** | `DEFAULT_STATE` `...:1646` `historyN:100`; input `...:1253` `value="100"`; `saveSettings` `...:11500` `Number(...)||100`; `lastN` `...:11188` `Math.max(2, Number(state.general.historyN)||100)`. Stored value is not clobbered: `saveSettings` reads the input, and `loadState`/`importData` (`...:11832`) never force the key. |
| **2** — DeepSeek 2026-09-10 rates + costsVer | **OK** | `DEFAULT_COSTS` `...:10053`, `costsVer:2` `...:10054`; `dsfOff 0.15/0.003/0.60` `...:10063`; `dsfPk 0.30/0.006/1.20` `...:10064`; `dspOff 0.66/0.022/1.98` `...:10065`; `dspPk 1.32/0.044/3.96` `...:10066`. `getCosts()` migration `...:10083–10092` replaces only the four DeepSeek keys + `costsVer`, keeps Kimi/custom windows. Peak windows still HKT `Asia/Hong_Kong` `...:10059`, weekdays-only `...:10060`, `09:00-12:00` / `14:00-18:00` `...:10061–10062`. |
| **1** — in-app image lightbox | **OK** | `imageLightboxEl` `...:3729`, `openImageLightbox` `...:3757`, `closeImageLightbox` `...:3782`, host back hook `window.onImageLightboxBack` `...:3793`, tap-anywhere close `...:3739`, Escape `...:3741`. Thumbnail tap bind `...:6862–6869`. Long-press save preserved via `bindLongPress` `...:6853` → `saveChatImageToDownloads` `...:4074`, which routes to `HS_FOLDER_DOWNLOADS` (system `Download/`, not `OmniConduit/`). `img.src` is only ever `data:`/`blob:`; no gallery/file-manager intent anywhere. |
| **5** — favorites (fav = immortal) | **OK** | `chat.fav` created `...:4342`; `toggleChatFav` `...:4398`; mode icon toggles fav without opening `...:6492` + `...:6501`; row markup has no pencil and no right-side star, title fills the row `...:6491–6495`; swipe-left fav guard `...:6583–6588`; swipe-right = `renameChat` `...:6595–6606`; `maybeGenerateChatTitle` is NOT called by swipe (only `...:7161` in `sendMessage`); `favsBtn` markup `...:943`, handler `...:13074`, favs-only filter `...:6471–6472`; `cfg_lang` in Settings → General `...:1254`; run bar two rows `...:1032–1042`; `runFavBtn` `...:1037` → `runToggleFavSelected` `...:8404`; `upsertMicroApp` fav carry `...:7992`; `deleteChat` guard `...:4361`; `deleteMicroApp` guard `...:8024`; `cloneStateForStorage` skips fav at `...:3309` (msg cap) and `...:3319–3326` (chat cap); `collectProtectedPaths` `...:7770`; no `deleteFile` call site in JS (verified). |

No item is BROKEN or DRIFTED. Everything on the shipped list holds in this revision.

### Nuke A readiness — **NO, one blocker: `updatedAt` is a single-writer field**

`updatedAt` **writes** (chat objects) — exactly one:

- `...:4402` `c.updatedAt = Date.now();` inside `toggleChatFav`. That is the only chat-level writer.

`updatedAt` **reads**: `...:11948` in `chatStamp` (`chat.updatedAt || chat.createdAt`).

So the field is **read-write but single-writer** — it is not dead, and it is not a reliable activity clock. Any plan phrased as "remove every `updatedAt` reference" is wrong: there are 2 live sites (write `...:4402`, read `...:11948`) plus the doc comment at `...:4396`. Micro-app `updatedAt` (`...:7993`, `...:8038`) is a different object and is unrelated.

**`chatStamp` (`...:11947–11954`) already encodes the precedence Nuke A needs**: it takes `chat.updatedAt || chat.createdAt` and then **overrides it with the last message's `m.time` whenever the chat has messages** (`...:11949–11952`). That is exactly "last activity", and it is authoritative in a way `updatedAt` alone is not. Reuse it.

Everything else that changes a chat does **not** stamp it:

| Event | Line | Writes |
|---|---|---|
| Send a message (user + assistant turn) | `...:7133`, `...:7152` | only `msg.time` |
| Regenerate / scenario compress / dividers | `...:6061`, `...:6062`, `...:8612`, `...:8571` | only `msg.time` |
| Manual rename | `...:4388` | `title`, `titleLocked`, `autoTitleDone` |
| Auto title | `...:6229–6230` | `title`, `autoTitleDone` |
| New chat | `...:4343` | `createdAt` only |
| `rememberDeskFolder` | `...:7752` | `deskFolder` |
| Code desk writes | `...:7822`+ | `project.files[...]` only |

Consequence: an age key of `updatedAt || lastMessageTime || createdAt` is **safe but misleading**. Because `updatedAt` is set only by starring, a chat that was starred at any point gets `updatedAt` = the star click, which is usually **newer** than its real last activity — that is the conservative direction (it delays deletion), so it will not eat an active chat. The real hazard is the mirror case: **unstarring does not clear `updatedAt`**, so an old chat that was starred once and later unstarred keeps a stale-but-recent `updatedAt`. Still conservative. The age key therefore needs, at minimum:

- `updatedAt` (fav toggle only — today)
- last message `time` (the real activity signal; walk `chat.messages` backwards for the last `m.time`)
- `createdAt` (`...:4343`)

Mandatory pre-work for Nuke A: add `updatedAt` stamps to `sendMessage` (after the assistant turn completes) and to `renameChat`, or accept that age is effectively "max(last message time, last star click)". Also note `chatStamp` at `...:11948` already implements the exact `updatedAt || createdAt` + last-message-time precedence the nuke wants — reuse that precedence rather than inventing a second one.

Stale-comment note for whoever patches this: `...:9405` names `CORE_BUILD 2026.09.08-e2`, five bumps behind the actual `2026.09.13-i`. Cosmetic, no runtime effect, but it will mislead a future patcher — worth correcting in the same edit that bumps the build.

### Nuke B readiness — **NO. 4 of 4 old bridge blockers still present**

All four re-verified on current Kotlin (files untouched since 2026-09-11, i.e. they predate the fav work):

1. **`listFiles` skips paths deeper than one level under `OmniConduit/`.**
   `HtmlShellSaver.kt:324` `if (sub.count { it == '/' } > 1) continue // at most one level: <parent>/<slug>`
   `codehistory/<title>_<id>/history/<entryId>.html` is exactly depth 3 → its `sub` is `codehistory/<slug>/history`, which has 2 slashes → **never listed**. Same for API<29 at `HtmlShellSaver.kt:433–437` (one nested level only).

2. **`deleteFile` rejects `/` in the name.**
   `HtmlShellBridge.kt:220–227` `validateFileName` returns null if `n.contains("..") || it == '/' || it == '\\' || it < ' '`; `deleteFile` `...:182–194` applies it to the name. Folder goes through `sanitizeFolder`, which permits only `microapps/<slug>` or `codehistory/<slug>` (`HtmlShellSaver.kt:519–536`) — so `codehistory/<slug>/history` is not an accepted folder either. **No nested path can be deleted today.**

3. **`sanitizeFolder` collapses >2 segments** — `HtmlShellSaver.kt:522–535`: `parts.size == 2` and parent in `NESTED_PARENTS` → 2-level form; otherwise `sanitizeSegment(t)` replaces every `/` with `_`, so `codehistory/x/history` becomes the single segment `codehistory_x_history`. Read-modify through JS with a 3-segment path would silently write to the wrong place.

4. **JS has zero `deleteFile` call sites.** Confirmed by grep across the whole HTML: `deleteFile` appears only inside prompt/instruction strings, never as a call.

Additionally relevant to Nuke B:
- `listFiles()` with no folder lists root + one level, so it **can** see `OmniConduit/media/*`, `OmniConduit/Drafts/*`, `OmniConduit/<legacy-app-slug>/*`, `OmniConduit/microapps/<slug>/*`, and `OmniConduit/codehistory/<slug>/*` (files directly in the slug folder, including `index.html`) — but **not** `history/`.
- `listFromDownloadsBase` `...:303–309` uses `RELATIVE_PATH LIKE 'Download/OmniConduit/%'` and also augments with the legacy base `Download/htmlshell/` `...:286–287`, `...:63`. A sweep that only reads `OmniConduit/` will miss legacy rows, and a sweep that deletes must decide about `htmlshell/` explicitly.
- `deleteFromDownloads` `...:393–399` hardcodes `RELATIVE_BASE` (not the legacy base): a delete by `(name, folder)` cannot reach `Download/htmlshell/<folder>/<name>`.

---

## 2. Storage map (current)

### localStorage keys

| Key | Where | Content |
|---|---|---|
| `chatbox_lite_v1` | `LS_KEY` `...:1589`; written `...:3349`, `...:3368`, `...:3382`; read `...:3072` | whole app state JSON via `cloneStateForStorage()` |
| `chatbot_code_micro_apps_v1` | `MICRO_APPS_KEY` `...:7974`; written `...:7983`; read `...:7977` | saved micro-app list |
| `chatbox_lite_lang` | read `...:1592`; written `...:2651` | `"en"` / `"zh"` (duplicate of `state.lang`) |

No other LS keys. `saveDebug` diagnostics use a separate helper (`...:2760`, `...:2769`) — inspect if it matters, but it is not app state.

### Chat object fields

Created in `newChat` `...:4338–4344`:

```
id, title, model, systemPrompt, mode, fav:false, messages:[], createdAt
```

Added later by feature:

| Field | Set at | Notes |
|---|---|---|
| `fav` | `...:4342` (new), `...:4401` (toggle) | immortal flag |
| `deskFolder` | `...:7752` (`rememberDeskFolder`) | **sticky** desk folder string |
| `project` | `ensureProject(chat)` `...:4345` | `{files:{...}, currentFile, history:[]}`; files carry `folder`/`fileRef`/`savedPath` `...:7827`, `...:7836` |
| `titleLocked`, `autoTitleDone` | `...:4389–4390`, `...:6230` | title guards |
| `updatedAt` | `...:4402` **only** | see Nuke A readiness |
| `createdAt` | `...:4343` | set once |
| `cachePin`, `memoryHistory`, `isWelcome`, `kind:"scenario"`, `model`, `systemPrompt` | various | not relevant to deletion |

Message fields: `role`, `content`, `time` (canonical `Date.now()` at `...:7125`), `attachments[]`, plus `reasoning` (stripped at persist `...:3307`).
Attachment fields: `kind`, `name`, `dataUrl`, `thumbUrl`, `fileRef`, `folder`, `savedPath`, `savedFolder`, `text` (`...:3179–3184`, `...:4010–4022`).

### Disk tree (as of this revision)

```
Download/OmniConduit/
  <files at root>                     legacy
  media/                              HS_FOLDER_MEDIA — chat photos, Media_* names  (`...:4011`, `...:4014`)
  Drafts/                             HS_FOLDER_DRAFTS — unnamed work + `sanitizeFolder` blank fallback
  <AppSlug>/                          LEGACY micro-app folder (still read, never written new)
  microapps/<slug>/                   new micro-app writes  (`...:3895`, `...:3907`)
  codehistory/<title>_<id>/           Code desk: index.html
  codehistory/<title>_<id>/history/   <entryId>.html   *** invisible to listFiles ***
Download/htmlshell/                   LEGACY_RELATIVE_BASE, read-only fallback (`HtmlShellSaver.kt:63`)
Download/<system root>                long-press photo saves (`saveFileToDownloads`), outside OmniConduit
```

Folder contract comment lives at `HtmlShellBridge.kt:11–27`; the second copy at `HtmlShellSaver.kt:44–57`.

### What `deleteChat` actually removes today

`deleteChat` `...:4358–4383`:

1. fav guard → refuse `...:4361–4364`
2. `confirm(t("confirm.deleteChat"))` `...:4365`
3. abort stream + `activeStreams.delete` `...:4366`
4. filter the chat out of `state.chats` `...:4369`
5. clear `activePlanChatId` / `activeCodeChatId` / `activeGeneralChatId` / `activeChatId` `...:4370–4377`
6. new chat or welcome chat if nothing is left `...:4378–4380`
7. `saveState()` + re-render `...:4381`

**Disk: nothing.** No `deleteFile`, no `HtmlShell.delete*`, no path removal. The chat's `codehistory/<slug>/` tree, its `history/*.html`, and any `media/Media_*` file it referenced all stay on disk forever. `collectProtectedPaths()` exists but has **no caller** (`...:7770`, grep-confirmed).

---

## 3. Protection map

### `collectProtectedPaths()` — `...:7770–7794`, read-only, hook-only

Returns `{ folders: string[], files: string[] }`.

- `folders`: for every chat with `fav === true` (`...:7775`), pushes `storedDeskFolder(c)` (`...:7715`, i.e. `chat.deskFolder` or the first `project.files[*].folder`) falling back to `deskFolderForChat(c)` (`...:7735`). Then for every micro-app with `fav === true` and a `folder`, pushes `a.folder` (`...:7789–7791`).
- `files`: for every fav chat's messages' image attachments (`a.kind === "image"`, `...:7778`), pushes `folder + "/" + ref` where `folder = a.folder || a.savedFolder || "media"` and `ref = a.fileRef || a.name` (`...:7779–7782`).
- Wrapped in try/catch; failure yields empty sets (`...:7792`).
- **Never trims only the fav's own file** — a shared `Media_*` referenced by both a fav and a non-fav chat is protected, correctly (the file set is name-based, not owner-based).

### Is `folders[]` usable as a prefix? — **Yes, with one caveat**

Values are folder strings like `codehistory/My App_abc123`, `microapps/MyApp`, or a legacy top-level `<title>_<id>`. A disk sweep can prefix-match `OmniConduit/<folder>/` to protect the whole tree, **including `history/`** — which is essential, since `listFiles` cannot enumerate `history/` (Kotlin blocker 1). Prefix matching on `folders[]` is therefore the *only* way to protect desk history today, and it must be a `startsWith(folder + "/")` test, not equality, because the tree is nested.

Caveat: `deskFolderForChat` (`...:7735–7745`) can call `detectLegacyDeskFolder` (`...:7727`), which does a **synchronous bridge read** of `index.html` in the slug folder. In a sweep loop over many chats that is one blocking bridge round-trip each. `storedDeskFolder` short-circuits it whenever `chat.deskFolder` or a file `folder` exists — which is the case for every desk that ever landed on disk. Expect zero bridge calls in practice, but the fallback is live.

### Shared `Media_*` collision — **still true**

`persistChatImage` `...:4010–4013`: `name = "Media_" + sanitizeFilename(att.name || "photo_"+Date.now()+".jpg")`; `att.fileRef = name`; `att.folder = "media"`. `htmlShellCallSave` overwrites an existing row with the same folder+name in place (`HtmlShellSaver.kt:241–249`). So two chats attaching `photo.jpg` share one physical `media/Media_photo.jpg`.

The planned rule ("delete a shared `Media_*` only when NO remaining chat references that fileRef") is the correct and necessary one. Note the reference scan cannot be limited to `fav` chats — despite the name, `collectProtectedPaths()` returns refs only from **fav** chats. Nuke B's media step needs a *different, second* scan: all surviving (non-deleted) chats, fav or not. Do not reuse `collectProtectedPaths()` for that purpose; extend it or add a sibling.

---

## 4. Gesture map (current)

### Chat row

| Gesture | Handler | Effect |
|---|---|---|
| Tap mode icon (left glyph) | `...:6492`, `...:6501` | `toggleChatFav` — does **not** open the chat |
| Tap elsewhere on row | `...:6503` | `switchChat` |
| Tap ⚙ (scenario rows only) | `...:6495`, `...:6502` | `openScenarioModal` |
| Swipe **left** past 48px | `...:6535` `bindChatItemSwipe`; branch `...:6580–6594` | fav → bounce + "unstar first" toast `...:6584`; else `deleteChat` after 160ms |
| Swipe **right** past 48px | `...:6595–6606` | snap to 140px, then `renameChat` (the old pencil's job) |
| Drag (desktop, no touch) | `...:6488`, `...:6505–6528` | reorder via `moveChat`; disabled on touch devices |
| Long-press | — | no chat-row long-press handler exists |

### Image thumbnail (message attachments)

| Gesture | Handler | Effect |
|---|---|---|
| Long-press | `bindLongPress` `...:6853` → `onFire` | `saveChatImageToDownloads(a)` `...:4074` → system `Download/` root; sets `imageLightboxSuppressTap` |
| Tap | `...:6862–6869` | `openImageLightbox(a)` `...:3757`; suppressed if a long-press just fired |
| Tap anywhere in overlay | `...:3739` | `closeImageLightbox` |
| Escape | `...:3741` | `closeImageLightbox` |
| Android back | `MainActivity.kt:107–122` → `window.onImageLightboxBack` `...:3793` | closes lightbox before `goBack()`/`finish()` |

The overlay never invokes a system gallery or file manager; `openImageLightbox` renders `data:`/`blob:` only (`...:3761–3778`), with thumb fallback on decode error (`...:3744–3748`) and `URL.revokeObjectURL` on close (`...:3786–3787`).

### Run bar

Markup `...:1032–1042`, handlers `...:13145–13147`.

| Row | Control | Handler |
|---|---|---|
| 1 | `💾 Save` `#runSaveBtn` | `runSaveCurrent` |
| 1 | `#runAppSelect` (grows) | `runLoadSelected` on change |
| 1 | `☆` `#runFavBtn` | `runToggleFavSelected` `...:8404` → `toggleMicroAppFav` `...:8032` |
| 2 | `🗑 Delete current saved microapp` `#runDeleteBtn` | `runDeleteSelected` `...:8395` → confirm → `deleteMicroApp` `...:8021` (fav refuses, `...:8399`) |
| 2 | `⬇ Export .html` `#runExportBtn` | `runExportCurrent` `...:8414` |

---

## 5. Kotlin capabilities vs Nuke B needs

| Need | Today | Verdict |
|---|---|---|
| List everything under `OmniConduit/` | `listFiles()` `HtmlShellBridge.kt:108` → `list()` `HtmlShellSaver.kt:141` → `listFromDownloads` `...:284` → `listFromDownloadsBase` `...:293`. Root + one level. | **Partial** — `history/` invisible (`...:324`) |
| List `codehistory/<slug>/history/` | `listFiles("codehistory/<slug>")` exact-matches `RELATIVE_PATH = 'Download/OmniConduit/codehistory/<slug>/'` `...:303–308`. Cannot express `.../<slug>/history/`. | **No** |
| Delete one flat file in a known folder | `deleteFile(name, folder)` `HtmlShellBridge.kt:182` → `delete` `HtmlShellSaver.kt:179` → `deleteFromDownloads` `...:393`. Works for `media/Media_x.jpg`, `microapps/<slug>/index.html`, `codehistory/<slug>/index.html`. | **Yes** |
| Delete `codehistory/<slug>/history/<id>.html` | name must be a single segment (`validateFileName` `HtmlShellBridge.kt:220`), folder max 2 segments (`sanitizeFolder` `HtmlShellSaver.kt:519`). | **No — hard blocker** |
| Delete a whole `codehistory/<slug>/` folder / its `history/` subfolder recursively | No folder-delete API exists at all. | **No** |
| Delete legacy `Download/htmlshell/...` rows | `deleteFromDownloads` hardcodes `RELATIVE_BASE` `...:397`; `listFromDownloads` does include the legacy base `...:287`. So they can be **listed but not deleted**. | **Asymmetric** |
| Size/time metadata for an age decision | `StoredFile(name, folder, mime, size, mtime, uri)` `HtmlShellSaver.kt:66–73`; `mtime` is real (`DATE_MODIFIED * 1000`, `...:329`). | **Yes** — sufficient for disk-side ageing |
| Expose anything to JS for this | Only 6 `@JavascriptInterface` methods: `saveFile`×2, `saveFileToDownloads`, `listFiles`×2, `readFile`×2, `deleteFile` — registered as `"HtmlShell"` at `MainActivity.kt:209`. | Bridge surface is thin but adequate |

**Nuke B requires, in Kotlin:** (a) a nested listing call that does not drop depth ≥ 3 paths (or a dedicated `listHistory(folder)`), (b) a nested delete accepting a multi-segment relative path, (c) preferably a recursive folder delete, (d) a decision + fix for the legacy-base asymmetry. Until (a) and (b) exist, Nuke B cannot delete desk history and cannot enumerate it.

---

## 6. Implement order after this survey

### Nuke A — JS only, HTML only

Files touched: **`app/src/main/assets/chatbot-code.html`** (only).

- `DEFAULT_STATE.general` ~`...:1646` — add the setting + default 90
- Settings → General panel ~`...:1253` — the input row
- `saveSettings` ~`...:11500` / settings open ~`...:11429` — read + populate
- new age-sweep function — must call `collectProtectedPaths()` (`...:7770`) for the fav skip, plus an explicit `fav === true` skip
- `deleteChat` / `sendMessage` ~`...:4402` — `updatedAt` writers (see blocker above)
- `CORE_BUILD` `...:1586`, en `about.body` `...:2017`, zh `about.body` `...:2494` — mandatory same-edit bump per the `...:1581–1585` patch rule

Do **not** touch: `deleteFile`, any bridge call, `collectProtectedPaths` return shape, the swipe/lightbox/fav gestures.

### Nuke B — Kotlin + JS, second

Files touched: **`HtmlShellBridge.kt`**, **`HtmlShellSaver.kt`**, then **`chatbot-code.html`**.

Order within Nuke B: fix the bridge first (nested list, nested delete, optional recursive delete), because the JS side can only be tested once `history/` is enumerable. Then wire the sweep into `deleteChat` and into the age sweep, using `collectProtectedPaths().folders` as a **prefix** match and adding a second, all-surviving-chats scan for `media/` refcounts.

### Nuke A vs Nuke B caveat

Nuke A is JS-only and deletes no files. That is safe, but it means an age-swept chat's `codehistory/<slug>/` tree becomes **orphaned on disk** — and Nuke B's protection logic derives from `state.chats`, which will no longer contain the swept chat. Nuke B therefore cannot recover those paths from state; it must either treat every on-disk `codehistory/` folder not referenced by a surviving chat as deletable (which also catches genuine orphans — probably what you want), or Nuke A should record swept folders somewhere durable. This is a design decision for the next pass, not a defect.

---

## 7. Questions

The current code does not contradict the shipped-item list. Items 1, 2, 3, and 5 all verify as described, so there are no contradiction-driven questions.

Three points need a decision before implementation, but none is a contradiction:

1. **Nuke A age signal.** `updatedAt` has exactly one writer (`toggleChatFav`, `...:4402`). Do you want `updatedAt` stamped on message send + rename as part of Nuke A, or should age stay `max(last msg time, last star click)`? The former is more honest; the latter is conservative and needs no new writers.
2. **Orphaned disk trees.** Should Nuke B delete `codehistory/` folders with no surviving state reference, or leave them (and consequently leave every Nuke-A-swept desk on disk)?
3. **Legacy base.** Should the sweep include `Download/htmlshell/` (listable today, deletable only after a Kotlin fix), or is it explicitly out of scope alongside `Drafts/`, Download-root long-press saves, and Trash?
