# Note to AI who read this

Read this before touching either OmniConduit HTML file. Then do only the task in the user prompt.

## Two files, two hosts — not copies

| File | Host | Role |
|---|---|---|
| `app/src/main/assets/chatbot-code.html` | Android WebView + native bridge | Mobile app UI |
| `desktop/Omniconduit_desktop.html` | Chrome on localhost | Desktop UI |

Former names (CodeForge, HTML shell, Chatbot Code, Story Forge, Kilocode-lite) are dead. Do not revive them in comments or strings.

Never point the Android WebView at the desktop file. Never treat the two files as “keep identical.”

## When to edit both

Same patch in both files when the change is shared logic:

- system / default prompts
- provider request, headers, stream parse, retry, abort
- shared UI copy, shared chat/plan/code shell behaviour that does not touch storage or host I/O

Apply the same intent. Do not “unify” implementations that already differ on purpose.

## When to edit one file only

**Desktop only** (`Omniconduit_desktop.html` + `start-omniconduit.bat`):

- OPFS for chat bodies, media, desks
- localStorage = settings + chat index only
- photo attach persist; drop `dataUrl` after stream
- CORS / provider quirks on localhost
- serve path: `start-omniconduit.bat` → localhost (no Windows HtmlShell)

**Mobile only** (`chatbot-code.html` + Android host):

- WebView bridge, Android file/camera pickers
- app storage / quota behaviour that is not OPFS
- anything that calls a native Android object

Do not copy OPFS code into the APK asset. Do not copy Android bridge calls into the desktop file.

## Hard constraints (desktop)

- Do not arm `chatLsEvict` until OPFS read-back is proven after reload.
- Explorer-visible files are not required for chat bodies.
- CORS is fixed per provider, not as a first-slice “fix everything” rewrite.
- Photo-quota path: persist on attach; strip `dataUrl` after the stream. Do not evict on a guess.

## How to patch

- Small hunks. No full-file rewrite of either HTML.
- No drive-by refactors, renames, or “while I’m here” cleanups.
- If the bug is host-specific, edit that file and say so in one sentence.
- If you change shared prompt/provider text, show that both files got the same change.
- Do not invent a sync layer (chat history / settings / media between phone and PC). That is out of scope.

## Prompt contract

The human will also state the task in the chat. Task wins if this note and the task conflict on *what* to change. This note wins on *how* (two hosts, no unify, no rewrite).

## Decision note — RAG mode shell (task 0 + task 1)

RAG is a fourth MODE, not a flag: top bar is Chat / RAG / Plan / Code, `chat.mode` stays `"rag"`, and RAG chats are never stamped as `general`. It is Chat with a different door, not a studio.

- Violet rides the existing mode tokens only: `html[data-app-mode="rag"]` and its dark variant set `--mode-send`, `--mode-send-hover`, `--mode-border`, `--mode-border-focus`. The composer border and send button already read those. The top bar rests on `--border`, so RAG adds no separate top-bar rule; it is tinted by the mode tokens it shares. One `#ragModeBtn` accent rule.
- `continuityOn` now accepts `general || rag`. The canon machinery (merge, latch, welcome note, wire block) is reused untouched. Canon is discussion state only — **page text never enters `chat.canon`**. The vault field is not this slice.
- Per-mode helpers that had a two-way split (`lastModelForMode`, `setLastModelForMode`, `lastReplyLengthForMode`, `setLastReplyLengthForMode`, `reasoningEffortForMode`, `reasoningEffortIsUnset`, `setReasoningEffortForMode`) treat `rag` like `general`, because RAG is Chat's shell. `reasoningEffortDefaultForMode` and `emptyTipPoolForMode` already fall through correctly and were not changed.
- Two boot-path collapses would have silently repainted RAG: the mode whitelist in the chat-mode normalizer loop, and the three-way `appMode` ternary in the sidebar-restore block. Both now name `rag` explicitly. Any future exhaustive mode list must do the same — a missed branch paints RAG as Plan.
- Thresholds are named constants in both files, same names, **declared and unread**: `RAG_PACK_FULL_TOKENS`, `RAG_PACK_PICK_TOKENS`, `RAG_PAGE_SPLIT_TOKENS`, `RAG_URL_THIN_CHARS`, `RAG_GLOSS_WORDS`, `RAG_SITUATING_WORDS`, `RAG_HIT_FLOOR`, `RAG_NEIGHBOR_PAGES`. Later ingest / ask / pack read these; do not hardcode the numbers at the use site.
- Not built, deliberately: empty-vault dialog, Source button rename, vault field, ingest, pack, verify pane, Officedoc export. Do not stub them. Web search is still armed by the old lens; suppressing it under RAG is a later slice and must be done by not calling `pickSearchTools`, never by editing the search engines.

## Decision note — RAG search cut, then Source door + empty-vault gate

**Search cut.** The bug was not `pickSearchTools` (a pure resolver that reads the lens and key by design) but its caller in `callOpenAICompat`. One gate now suppresses the pack on a RAG send, reusing the existing `chat._costNoSearch` suppression path rather than adding a parallel mechanism: `search = (harnessPack || chat._costNoSearch || ragMode) ? null : pickSearchTools(...)`. Because `search` stays null, `optional.tools` is never set and `stampLiveDateOnce` (inside the `if(search)` branch) is never reached — no separate stamp change was needed. `applyMimoNoSearchRider` correctly fires instead. The engines, `pickSearchTools`, and the tool schemas are untouched.

**Source door.** `#webSearchBtn` is one element with a mode-dependent face, so RAG is a third branch in `updateSearchToggle`, not a new button: face 📚, title `rag.source.title`, and — the subtle part — `.on` explicitly removed and `aria-pressed` removed, because that class belongs to the Chat/Plan search state and would otherwise survive into RAG and light the book. Code's lightbulb/gear branch and its indicator-only semantics are untouched. The RAG tap is a stub `flashStatus` only; it must never flip `state.general.webSearch`.

**Hold.** `bindLongPress` is bound to that same element with a guard on `appMode === "rag"`, so the hold is inert in Chat/Plan/Code and its capturing click-suppressor can never eat a normal tap there. Tap still reaches the onclick; a real hold suppresses the trailing click and opens the vault.

**Vault.** Read-only this slice: it lists `chat.sources` and states that add is later. No file picker, no URL box, no ingest, no pack, no verify. `chat.sources` is metadata only (`{id,title,src}`) — **page text is never stored on the chat and never written to `chat.canon`**; a page fact is cited from the page. Defaulted in `newChat`, in `setAppMode`'s inline creation, and backfilled at boot normalize so a restored RAG chat is never left without an array.

**Gate.** One guard at the very top of `sendMessage`, before the empty-input return and before any chat/stream work, so the dialog shows even with text in the composer. It is deliberately not in `syncComposerUI`: that re-binds the send button on every stream transition and would fight Stop. Stop is unaffected because while streaming the button is bound to `abortStream`, which never reaches `sendMessage`. Chat / Plan / Code return false immediately and never see the gate.

**Still not built:** ingest, packing, verify pane, Officedoc export, and any add-source affordance. `RAG_*` thresholds remain declared and unread.

## Decision note — RAG vault add/remove

**What the vault is now.** A live list on the active RAG chat: one row per `chat.sources` entry, each showing name and kind (`file` / `url`), with a per-row ✕ that splices only that index. Add file reuses one hidden picker (`#ragSourceFileInput`); add URL stores the string. Adding a row never opens the vault-on-send path again — a single row is enough to pass the gate, and **ingest status is deliberately not consulted**, so a new row is `ingested:false` and the send still goes out as a normal RAG chat. Nothing is packed.

**The host split is one function, on purpose.** `ragSourcePersistBytes()` is the only line that differs between the two files: mobile writes through the existing bridge path (`blobToBase64` → `htmlShellCallSave` into `HS_FOLDER_MEDIA`) and desktop writes through the existing OPFS path (`opfsWriteBlob` into `media/`). Both reuse the folder chat attachments already use — no new folder tree. Mobile has zero OPFS references; desktop has no `htmlShellCallSave` call in this function. The other 67 lines of vault UI are byte-identical across the files.

**Rows are metadata only.** `{id, name, kind, size, mime, ingested}` for a file; `{id, name, kind, src, ingested}` for a URL. A file row also carries `fileRef`/`folder`/`savedFolder` (+`savedPath` on mobile) — the same pointer chat attachments already use. **No page text is extracted or stored**: the vault does not call `handleFiles`, `extractPdf`, `mammoth`, or `file.text()`. **The canon is never written.** Adding a URL performs no fetch, no crawl, and no link following.

**Persistence needed no serializer change.** `chatToJson()` is an allowlist-free `structuredClone` (it only strips `notepad` and slims known fields), and `chatFromJson`/`normalizeChatForLoad` leave unknown fields intact, so `chat.sources` round-trips on both the `LS_KEY` blob and the per-chat file. Removing the last row re-locks send and the next empty send lands in the vault again.

**Untouched:** `pickSearchTools`, `effectiveSystemPrompt`, the continuity wire block, `officedoc.compose`, Plan handoff, the Code lightbulb, the Chat lens, and the `RAG_*` thresholds (still 8 declarations, 0 reads).

## Decision note — RAG vault delete persistence fix

**The save call remove was missing: `flushChatToDisk(chat.id)`** (or the equivalent debounced `chatPersistDebounced(chat.id)`). The chat record has **two copies** — the `LS_KEY` blob written by `saveState()`, and the per-chat file written by `chatPersistNow()` under `chats/`. Remove called only `saveState()`, so the LS blob lost the row while the per-chat file kept it. Add looked fine only because a RAG chat with no user/assistant text is skipped by `chatHasWritableContent()` in the hydration sweep and by `maybeHydrateChatFromDisk()`, so the stale file could not win — until the chat had a transcript, at which point the old row came back. The fix makes remove take the same path add does.

**One shared save path.** `ragSourcesPersist(chat)` is now the single save for any source-list change: `saveState()` for the LS blob, then `await flushChatToDisk(chat.id)` for the per-chat file. All three mutators call it — `ragSourceAddFile`, `ragSourceAddUrl`, and `ragSourceRemove`. No second store, no UI-only filter.

**The flush is awaited on purpose.** `chatPersistDebounced` writes on a 1500 ms `CHAT_PERSIST_DEBOUNCE_MS` timer, so a close or reload inside that window would leave the old record on disk. `flushChatToDisk` cancels any pending timer for that id and writes immediately, and `ragSourceRemove` awaits it before repainting. `ragSourceAddUrl` became `async` for the same reason; its two call sites already discard the returned promise, and the function swallows its own errors, so nothing else changed.

**Scope.** File bytes stay on disk until a later sweep — only the row leaves the chat record. The canon is never touched. Removing the last row saves an empty array, so the next send hits the empty-vault gate again. The fix is identical in both files (8 lines, byte-for-byte); it adds no bridge call and no OPFS tree — mobile still has zero OPFS references, and the desktop byte-saver is still OPFS-only.
