# Prompt stubs — Grok sightseeing + DeepSeek implement

Copy the block that matches the turn. Always name both files. Always say “read desktop/NOTE-TO-AI.md first.”

Paths in the Android project:

- Mobile: `app/src/main/assets/chatbot-code.html`
- Desktop: `desktop/Omniconduit_desktop.html`
- Rules: `desktop/NOTE-TO-AI.md`
- Serve desktop: `desktop/start-omniconduit.bat` + localhost

Two ports, one project. Shared logic is patched in both HTML files. Host I/O is not.

---

## Grok — sightseeing only (no feature, no code)

Use when mapping before a polish/bug turn.

```
Read desktop/NOTE-TO-AI.md first.

This Android project has two OmniConduit ports, not one file:

1) app/src/main/assets/chatbot-code.html — Android WebView + native bridge
2) desktop/Omniconduit_desktop.html — Chrome / localhost, OPFS bodies+media, localStorage = settings + chat index only

Map only. No intended feature. Do not write or rewrite either HTML.

Task to locate (fill in): ________

Report:
- which file(s) own the behaviour
- SHARED vs DESKTOP-ONLY vs MOBILE-ONLY
- function / comment anchors to search
- what must not be copied across hosts (OPFS, Android bridge, chatLsEvict, photo dataUrl path)
```

---

## Grok — instruction prompt for DeepSeek (human pastes to DeepSeek)

```
Read desktop/NOTE-TO-AI.md first. Then do only this task.

Two ports in this repo. Patch shared logic in BOTH HTML files. Do not unify hosts.

- Mobile WebView: app/src/main/assets/chatbot-code.html
- Desktop Chrome: desktop/Omniconduit_desktop.html

Task: ________
Class: SHARED / DESKTOP-ONLY / MOBILE-ONLY  (pick one)

Rules:
- Small hunks. No full-file rewrite.
- No drive-by refactors.
- SHARED = same intent in both files; show both diffs.
- DESKTOP-ONLY or MOBILE-ONLY = edit that file only and say so.
- Do not copy OPFS into the Android asset.
- Do not copy Android bridge calls into the desktop file.
- Do not arm chatLsEvict.
- Do not invent phone↔PC chat/settings sync.
```

---

## After DeepSeek returns

Human: paste diffs / claims + screenshots if any.
Grok: check host bleed (OPFS in mobile, bridge in desktop), rewrite size, and whether SHARED really hit both files.
