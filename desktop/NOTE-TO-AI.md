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
