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
