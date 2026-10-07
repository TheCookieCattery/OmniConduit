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

## Decision note — RAG ingest (once per source)

**Counting is units, not tokens.** `RAG_PAGE_SPLIT_UNITS = 1500` and `RAG_PAGE_OVERLAP_CHARS = 400` are the two numbers ingest reads. One unit is one CJK character or one word of anything else, both spent from the same budget in the same pass over the same paragraph, so a mixed paragraph spends both. **`RAG_PAGE_SPLIT_TOKENS` stays declared and unread** — ingest never estimates tokens. `RAG_PACK_*`, `RAG_HIT_FLOOR`, and `RAG_NEIGHBOR_PAGES` stay unused.

**Split order.** Form feed first (a real page break is trusted as-is). Else a heading starts a page. Else paragraphs fill until the mixed sum crosses the budget. A paragraph is never cut unless it alone exceeds the budget, and then only on a sentence end.

**Two splitter bugs found and fixed during verification, worth knowing before touching it again:**
1. The sentence-end scan originally accepted a terminator only when followed by whitespace. **CJK prose is not space-separated**, so no CJK sentence ever qualified and a 2400-unit CJK run could not split at all. `ragTerminatorAt()` now also accepts a CJK terminator followed by a CJK character, while still rejecting a mid-token dot so `3.5` and `Mr. Smith` do not split a page.
2. A terminator that arrived only at the very end of the run left the page over budget, and the old guard returned the whole string. The cut now prefers a sentence end after the budget point, falls back to the last one before it, and only cuts mid-token when the run has no usable terminator anywhere — a page must stay bounded. A page may therefore overshoot the budget by at most the final sentence, which is the intended sentence-aware behaviour.

**Overlap is context, not evidence.** Only synthetic pages get an overhang, copying the last `RAG_PAGE_OVERLAP_CHARS` of the previous page and marking it in `page.overlap`. A real form-feed page or an image page is already a page: it is neither cut nor overhung. The keyword index is built in code from the **non-overlap** body only, so the overhang and the gloss are never indexed. FIGURE pages contribute no terms.

**Ingest runs once.** A content hash of the original decides. Same hash plus `statusHashReady` plus existing pages skips the whole pass — a second open of an unchanged file makes no second model call. Replaced bytes or a replaced URL means exactly one re-ingest.

**Text wins; vision is the fallback.** A file that reads as text (including md) is split with no model call at all except the single gloss pass. A file that reads as an image keeps the page image and gets ONE vision pass that writes a verbatim transcript with no summary; a page with no words is `figure:true` and `transcript:"FIGURE"`. A URL fetches its body text exactly once — no search, no crawl, no link following — and vision is used only when that text is empty or under `RAG_URL_THIN_CHARS`.

**One JSON model call per source** (`ragGlossPass`) returns the gloss (`RAG_GLOSS_WORDS`), one situating line per page (`RAG_SITUATING_WORDS`), and `terms[]`. A term the transcript does not contain is rejected in code, not trusted.

**Row status drives the gate.** `status` is one of empty / ingesting / ready / failed. A send needs at least one row **and every row ready**; empty, ingesting, and failed all land the send back in the vault with the "ingest has not finished" line. Rows persist through the same `ragSourcesPersist()` path add and remove already use, and the index/gloss/pages ride on the chat record — so a reload keeps them. Canon is never written and the original bytes are never rewritten.

**Host split is still one function.** `ragReadSourceFile()` is the only ingest function that differs: mobile reads through the existing `microAppReadFile`/`HtmlShell` bridge, desktop through `opfsReadBlob`. Both use the existing `media/` folder — no new tree, no crossover. The other 33 shared lines are byte-identical.

## Decision note — RAG sources block in Chat debug

**What it shows.** Chat debug already showed the canon. A `chatdebug.sec.sources` section now appears whenever the ACTIVE chat is a RAG chat, in **both** render paths (the entry-less panel and the panel with a request entry), because sources are chat-owned facts rather than request facts. Per source: name, kind, status, page count, hash, gloss, error, and index term count. Per page: the page number, the figure flag, the situating line, the overlap **length**, and the first `RAG_DEBUG_OVERLAP_PREVIEW` (120) characters of the overlap, whitespace-collapsed with an ellipsis when truncated. A summary line states how many pages carry an overlap.

**The transcript is deliberately not dumped.** Only the overlap preview is shown — enough to see the split worked without reading the corpus into the panel.

**Display only.** `chatDebugSourceRows()` reads `chat.sources` and writes nothing: no canon, no ingest, no re-pack, no send. It reuses the existing `chatDebugRowsEl` grid and `chatDebugRowsText` clipboard twin, so the copy button can never drift from what the panel shows. It tolerates a missing `sources` field and a null chat by returning no rows, and the section renders a `chatdebug.src.none` note rather than crashing.

**Verified against the real splitter.** A 5-page markdown doc: page 1 overlap length 0, pages 2–5 greater than 0 (page 2 came out at 18 chars because the heading flush put most of page 1's tail on page 2), and page 2's overlap string is **exactly the tail of page 1** — which is the overlap-preview requirement. A figure page reports `figure:true` with overlap length 0. The new block is 58 lines, byte-identical across both files.

## Decision note — RAG page split fix (headings and overlap boundary)

**Correction to the note above.** The 18-char page-2 overlap recorded in the previous entry was **not** correct behaviour — it was the heading bug. A heading used to flush *before* being pushed, so every heading became its own page and the following body started a new one, leaving a tiny tail on the page before. The same file also produced a page whose entire body was `## Recommendations`.

**Fix 1 — a heading never opens an empty page.** The flush-on-heading was removed. A heading is now just another paragraph that stays glued to the paragraph after it, so a page may *start* with a heading and may never be only a heading unless nothing follows it in the document. The one case that needed care is the budget check: when the budget is reached and `cur` holds nothing but a single heading, the flush is skipped so the heading can absorb the next paragraph (that page may run slightly over budget — a page is never only a heading). The same rule applies on the oversized-paragraph path, where a waiting heading is carried into the first cut piece instead of being stranded.

**Fix 2 — the overhang starts at a boundary.** The old code sliced a raw tail (`prev.slice(-400)`), which is why page 4 began at `transcript**.` and page 7 at `ly).` inside `only).`. `ragOverlapStart(prev, wantChars)` now walks back from the target to the first clean start: start of the string, start of a line, a list bullet, or the character after sentence-ending punctuation plus a space. It refuses to start inside `**bold**`, `__emphasis__`, or a `` `code` `` span, and refuses to start inside a table row (a row is taken whole or not at all). A clean start a little over the target is kept — so **an overlap length may exceed `RAG_PAGE_OVERLAP_CHARS`**, which is intended. When no boundary exists at all (a single unbroken paragraph), the **whole** previous paragraph is copied rather than slicing a token.

**A bug found while testing fix 2.** The first version checked only the characters *before* the candidate index, so a start immediately after a **closing** `**` looked like a list bullet and produced an overlap beginning `* matters a lot.` — a stranded marker. The check now counts unclosed emphasis/code markers before the index, and a bullet only counts when the line prefix is literally `-`, `*`, or `•`.

**Untouched:** form feed still wins and a form-feed or image page still gets no overhang; the index still excludes the overhang; the situating line still names a speaker the overlap lost; `RAG_PAGE_SPLIT_TOKENS` remains declared and unread. On the reported notes file the page count drops from 6 to 3, no page body is only a heading, and no overlap head starts mid-word.

## Decision note — RAG pack and ask

**No tick UI.** Every `ready` source on the active chat is in the pack. Unticked comes later. A RAG send never calls `pickSearchTools` and never asks for a web tool, so a packed send carries **no `web_search` and no `web_fetch`**.

**Counting is `ragCountUnits`, never tokens.** The four knobs are read, not hardcoded: `RAG_PACK_FULL_TOKENS` (the full-pack ceiling), `RAG_PACK_PICK_TOKENS` (the pick cap), `RAG_HIT_FLOOR` (distinct hits a page needs), and `RAG_NEIGHBOR_PAGES` (the radius added around each top page). `RAG_PAGE_SPLIT_TOKENS` is still declared and unread.

**Scoring** walks the keyword index only — the index was already built from non-overlap text, so the overhang is never scored. A page qualifies with `RAG_HIT_FLOOR` distinct hits **or one exact rare token** (a token carrying a digit or a hyphen, e.g. `ZX-99`). Matching is exact-term: `99` does not match the term `zx-99`, because a substring is not a term. **No page clears the floor means the model is never called** — `ragSendNoHits()` writes the canned `rag.ask.none` reply (exactly "not in the sources") into the bubble, mirroring `sendWelcomeReply`'s no-provider shape.

**Packing.** Under `RAG_PACK_FULL_TOKENS` units of ready non-overlap text, **every** page is packed. Otherwise the top pages are taken, `RAG_NEIGHBOR_PAGES` are added on each side, the set is deduped and ordered by source then page, and pages are added until `RAG_PACK_PICK_TOKENS` would be crossed — a page that would cross the cap is **left out whole, never truncated**.

**The wire.** The pack and the answer rules ride as their own `role:"system"` nodes in the same slot as the canon node (immediately before the newest user turn), so **continuity, if on, stays a separate node and can never satisfy a citation**. The pack marks gloss lines and situating lines as `ROUTING (not evidence)`, labels each page `SOURCE: <name> / page <n>`, and marks the overhang `[overlap from the previous page, context only]`. The answer rules require citing source/page from packed pages only, forbid using the canon as evidence, forbid claiming a web search, and use the same exact miss wording.

**One ask, two consumers.** The send path builds the ask once and stashes it on `chat._ragAsk` keyed by the question text; `buildOpenAIMessages` reuses that exact pack rather than rebuilding it, so the "no hits" decision and the wire can never disagree.

**Not written:** nothing goes into `chat.canon`, and no source record is rewritten. Verified identical in both files (13 functions byte-for-byte); `officedoc.html` untouched; no OPFS in the mobile file and no bridge call in the desktop file.

## Decision note — RAG intent router

**The bug.** The keyword gate *refused* before any model saw the page. An English ask cannot index-match a Chinese term, so a fact sitting on page 4 returned "not in the sources" with no token usage. The keyword score is now a **hint only** and never blocks the answer call; `RAG_HIT_FLOOR` no longer decides whether the turn proceeds.

**The router.** One call per ask, and only when it is needed. It receives the question, each ready source's gloss, and per page the page number, situating line, keyword score, and the first `RAG_ROUTER_EXCERPT_CHARS` (200) of the non-overlap transcript. It returns JSON page ids or none. It gets **no web tool**, and the full transcript is never sent — the payload is roughly 298 chars per page against a 12,000+ char page body.

**Order of decisions.**
1. Under `RAG_PACK_FULL_TOKENS` the whole corpus fits, so **every page is packed and the router is skipped entirely**.
2. Otherwise the keyword score is computed as a hint, the router names the pages, and those pages plus `RAG_NEIGHBOR_PAGES` go through the same packer under `RAG_PACK_PICK_TOKENS`.
3. A router "none", an empty result, **or a failed router call** all mean no pack and no answer call — `ragSendNoHits()` writes the canned reply.
4. A router page that does not exist is rejected; the router cannot invent a source or page.

**A real bug found while testing.** When the router's page and one of its neighbours could not both fit under the pick cap, the packer admitted them in **document order**, so the neighbour took the slot and the router's chosen page was pushed out. `ragPackPages` now tracks which pages were actually *requested* and applies the cap to those first, then the neighbours; the admitted set is re-sorted into document order for display. Selection order and display order are deliberately separate.

**The wire builder never routes.** `buildOpenAIMessages` is synchronous and the router is a model call, so it reads only the pack the send path already stashed on `chat._ragAsk`. It previously rebuilt the ask inline when the stash did not match — that would have needed a network call inside the wire builder, or would have silently disagreed with the decision already made. No stash now means no pack, which is the correct no-injection state.

**Unchanged:** the answer call and its rules (cite source/page, overlap is not evidence, the canon is never a citation, say "not in the sources" when the packed text lacks the fact). No `web_search` on either call. `ragSplitPages`, `pickSearchTools`, `effectiveSystemPrompt`, and `officedoc.compose` untouched; `RAG_PAGE_SPLIT_TOKENS` still has zero reads.

## Decision note — RAG cache prefix

**The bug.** The SOURCE PACK node was spliced in immediately before the newest user message, which put it **after the transcript**. The next send prepended the previous user and assistant turns, so the pack slid further down the prefix and was paid for again. The answer rules were appended *inside* that pack as "RAG ANSWER RULES (this turn)", so the pack bytes also changed per question. A send showed `in 7k · cache 6.8k`; the following send was the miss.

**Fix 1 — fixed wire order.** On a RAG send the order is now: RAG system prompt, then ONE SOURCE PACK system node, then the continuity node only if `continuityOn`, then the transcript, then the new user turn. The pack is pushed right after the system prompt, **before the transcript**, so it never moves and the growing transcript is appended after it. The post-transcript splice is gone.

**Fix 2 — the pack is byte-stable.** `ragPackWireBlock` no longer carries per-question text: no "for this turn", no answer rules, no date, no keyword score, no question text. Same vault bytes produce the same string. It still marks gloss and situating lines `ROUTING (not evidence)`, labels each page `SOURCE: <name> / page <n>`, and marks the overhang as overlap.

**Fix 3 — the rules moved into the stable system prompt.** `ragAskInstruction()` is now appended by the RAG branch of `effectiveSystemPrompt`, so it describes the mode rather than the question: cite source/page, overlap is not evidence, routing is not evidence, the canon cannot satisfy a citation, no web search, and the exact miss wording. It is no longer appended to the pack.

**Fix 4 — no search, no date stamp.** Already true from the earlier search cut and re-verified: `ragMode` forces `search = null`, so `pickSearchTools` is never called and `stampLiveDateOnce` (inside the `if(search)` branch) never fires on a RAG send.

**Continuity is deliberately unchanged.** With continuity on the real order is `SYS, PACK, USER, ASSISTANT, CANON, USER` — the canon still rides immediately before the newest user turn, which is *after* the earlier transcript. That is continuity's own long-standing design and it was not touched. In a RAG chat the canon can therefore move between turns, so the stable prefix is the system prompt plus the pack, not the canon.

**Verified against the real builder.** Driving the shipped `buildOpenAIMessages`: the order is `SYS, PACK, USER, ASSISTANT, USER`; the rules appear only in the system prompt node and never after the pack; and across two sends with a grown transcript and a different question the shared prefix is system prompt + pack, with only the new turn fresh. The old behaviour placed the pack after the transcript and shared strictly fewer prefix nodes.
