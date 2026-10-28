/*
 * Behavioural tests for the cold-start blank-General settle, for BOTH ports.
 *
 * Run: node app/src/test/js/blankGeneralSettle.test.js
 *
 * These load the REAL functions out of each HTML file rather than a copy, so a
 * regression in either source fails the test. The harness stubs only the host-facing
 * dependencies (storage, the disk bridge, OPFS, and DOM rendering) — exactly what the
 * real page cannot provide outside its host.
 *
 * The two ports differ in ways the tests must respect, not paper over:
 *   android : synchronous settle(); has the index-shell layer and Back-resume guards.
 *   desktop : async settle() (OPFS is async); no shell layer, no Back-resume, and a
 *             dual store (sync bridge read, then OPFS).
 */
"use strict";
const fs = require("fs");
const path = require("path");
const vm = require("vm");

/* __dirname is <repo>/app/src/test/js, so the repo root is two levels up. */
const ROOT = path.join(__dirname, "..", "..", "..", "..");
const SOURCES = {
  android: path.join(ROOT, "app", "src", "main", "assets", "chatbot-code.html"),
  desktop: path.join(ROOT, "desktop", "Omniconduit_desktop.html"),
};

/* Pull one top-level function declaration out of a page by name. Brace counting is
   enough here: these functions contain no unbalanced braces inside strings/comments.
   The `async` prefix must be part of the slice — the desktop settle is async and
   returning a bare `function` would compile its `await` as a SyntaxError. */
function extractFunction(src, name) {
  const needle = "function " + name + "(";
  let at = src.indexOf(needle);
  if (at < 0) throw new Error("function not found in source: " + name);
  if (at >= 6 && src.slice(at - 6, at) === "async ") at -= 6;   // keep the modifier
  let i = src.indexOf("{", at);
  let depth = 0;
  for (let j = i; j < src.length; j++) {
    const ch = src[j];
    if (ch === "{") depth++;
    else if (ch === "}") {
      depth--;
      if (depth === 0) return src.slice(at, j + 1);
    }
  }
  throw new Error("unbalanced braces extracting " + name);
}

function readSource(file) {
  if (!fs.existsSync(file)) throw new Error("source missing: " + file);
  return fs.readFileSync(file, "utf8");
}

const HTML = {
  android: readSource(SOURCES.android),
  desktop: readSource(SOURCES.desktop),
};

/* Build a sandbox for one port.
   disk:  sync-store bodies (bridge)          -> chatReadFile
   opfs:  OPFS bodies                          -> chatReadFileOpfs (desktop only) */
function buildSandbox(port, diskFiles, opfsFiles) {
  diskFiles = diskFiles || {};
  opfsFiles = opfsFiles || {};
  let uidN = 0;
  const sandbox = {
    console,
    JSON, Math, Date, Array, Object, Number, String, Boolean, Set, Map, Promise,
    state: { chats: [], activeChatId: null, activeGeneralChatId: null,
             activePlanChatId: null, activeCodeChatId: null, activeRagChatId: null },
    appMode: "plan",
    _chatDiskReady: true,
    _blankGeneralSettled: false,
    _pendingLastSession: null,
    normalizeChatMode: (m) => (m === "code" ? "code" : m === "general" ? "general"
      : m === "rag" ? "rag" : "plan"),
    isPrivateChat: (c) => !!(c && c.private === true),
    chatHasWritableContent: (chat) => {
      const sources = (chat && Array.isArray(chat.sources)) ? chat.sources : null;
      if (sources && sources.length > 0) return true;
      const msgs = (chat && Array.isArray(chat.messages)) ? chat.messages : null;
      if (!msgs || !msgs.length) return false;
      return msgs.some((m) => m && typeof m.content === "string" && m.content.length > 0);
    },
    // Sync store. A body with no messages is a shell on disk and reads as null,
    // exactly like the real chatReadFile.
    chatReadFile: (idOrChat) => {
      const id = String((idOrChat && typeof idOrChat === "object") ? idOrChat.id : idOrChat);
      const body = diskFiles[id];
      if (!body || !body.messages || !body.messages.length) return null;
      return JSON.parse(JSON.stringify(body));
    },
    // OPFS store (async), desktop only.
    chatReadFileOpfs: async (idOrChat) => {
      const id = String((idOrChat && typeof idOrChat === "object") ? idOrChat.id : idOrChat);
      const body = opfsFiles[id];
      if (!body || !body.messages || !body.messages.length) return null;
      return JSON.parse(JSON.stringify(body));
    },
    hydrateDeskFromDisk: () => {},
    uid: () => "gen" + (++uidN),
    t: (k) => k,
    lastModelForMode: () => "",
    systemPromptForMode: () => "sys",
    saveState: () => {},
    renderChatList: () => {},
    renderMessages: () => {},
    updateTopBar: () => {},
    applyModeUI: () => {},
    populateModelSelect: () => {},
    updateNewChatBtnLabel: () => {},
    syncComposerUI: () => {},
    chatsIndexAfterRemoval: () => {},
  };
  sandbox.window = sandbox;
  vm.createContext(sandbox);
  const fns = port === "android"
    ? ["_isShellChat", "_resolveChatEmptiness", "settleColdStartGeneralChat"]
    : ["_resolveChatEmptiness", "settleColdStartGeneralChat"];
  for (const fn of fns) {
    vm.runInContext(extractFunction(HTML[port], fn), sandbox, { filename: port + ":" + fn + ".js" });
  }
  return sandbox;
}

/* The settle is sync on android, async on desktop. Every test awaits this. */
async function settle(s) {
  return await s.settleColdStartGeneralChat();
}

let failures = 0;
let passes = 0;
async function test(port, name, fn) {
  const label = "[" + port + "] " + name;
  try {
    await fn();
    passes++;
    console.log("PASS  " + label);
  } catch (e) {
    failures++;
    console.log("FAIL  " + label + "\n      " + (e && e.message));
  }
}
function eq(actual, expected, label) {
  const a = JSON.stringify(actual), b = JSON.stringify(expected);
  if (a !== b) throw new Error((label || "value") + ": expected " + b + " got " + a);
}

const msg = (text) => ({ role: "user", content: text });
const blankGeneral = (id, extra) =>
  Object.assign({ id, mode: "general", messages: [], createdAt: 1 }, extra || {});
const usedGeneral = (id, extra) =>
  Object.assign({ id, mode: "general", messages: [msg("hi")], createdAt: 2 }, extra || {});

/* Shared behaviour every port must satisfy (the product invariant). */
async function coreSuite(port) {
  await test(port, "reuses an existing empty General chat", async () => {
    const s = buildSandbox(port, {});
    s.state.chats = [usedGeneral("a"), blankGeneral("b")];
    s.state.activeChatId = "a";
    const out = await settle(s);
    eq(out.reused, true, "reused");
    eq(out.created, false, "created");
    eq(s.state.activeChatId, "b", "activeChatId");
    eq(s.state.activeGeneralChatId, "b", "activeGeneralChatId");
    eq(s.appMode, "general", "appMode");
    eq(s.state.chats.length, 2, "chat count");
  });

  await test(port, "creates exactly one empty General when none exists", async () => {
    const s = buildSandbox(port, {});
    s.state.chats = [usedGeneral("a"), usedGeneral("c")];
    s.state.activeChatId = "a";
    const out = await settle(s);
    eq(out.created, true, "created");
    eq(s.state.chats.length, 3, "chat count");
    const blanks = s.state.chats.filter((c) => c.mode === "general" && c.messages.length === 0);
    eq(blanks.length, 1, "blank count");
    eq(s.state.activeChatId, blanks[0].id, "landed on the new blank");
    eq(s.appMode, "general", "appMode");
  });

  await test(port, "does not reuse a non-empty General conversation", async () => {
    const s = buildSandbox(port, {});
    s.state.chats = [usedGeneral("a")];
    s.state.activeChatId = "a";
    const out = await settle(s);
    eq(out.reused, false, "reused");
    eq(out.created, true, "created");
    if (s.state.activeChatId === "a") throw new Error("landed on the used conversation");
  });

  await test(port, "collapses genuine duplicate empty General chats to one", async () => {
    const s = buildSandbox(port, {});
    s.state.chats = [blankGeneral("b1"), blankGeneral("b2"), blankGeneral("b3")];
    s.state.activeChatId = "b2";
    const out = await settle(s);
    eq(out.created, false, "created");
    eq(s.state.chats.length, 1, "chat count");
    eq(s.state.activeChatId, s.state.chats[0].id, "landed");
  });

  await test(port, "keeps the newest empty General among duplicates", async () => {
    const s = buildSandbox(port, {});
    s.state.chats = [
      blankGeneral("old", { createdAt: 10 }),
      blankGeneral("new", { createdAt: 99 }),
      blankGeneral("mid", { createdAt: 50 }),
    ];
    s.state.activeChatId = "old";
    await settle(s);
    eq(s.state.chats.length, 1, "one survivor");
    eq(s.state.chats[0].id, "new", "newest kept");
    eq(s.state.activeChatId, "new", "landed on newest");
  });

  await test(port, "Continuity, welcome and private chats are never the blank or pruned", async () => {
    const s = buildSandbox(port, {});
    s.state.chats = [
      blankGeneral("cont", { continuityEnabled: true }),
      blankGeneral("wel", { isWelcome: true }),
      blankGeneral("priv", { private: true }),
    ];
    s.state.activeChatId = "cont";
    const out = await settle(s);
    eq(out.created, true, "created");
    eq(out.pruned, 0, "pruned nothing");
    for (const id of ["cont", "wel", "priv"]) {
      if (!s.state.chats.some((c) => c.id === id)) throw new Error("removed " + id);
    }
  });

  await test(port, "a starred empty General chat is never pruned", async () => {
    const s = buildSandbox(port, {});
    s.state.chats = [blankGeneral("fav", { fav: true }), blankGeneral("b2")];
    s.state.activeChatId = "b2";
    await settle(s);
    eq(s.state.chats.some((c) => c.id === "fav"), true, "favourite kept");
    eq(s.state.chats.length, 1, "duplicate collapsed");
    eq(s.state.chats[0].messages.length, 0, "survivor is still an empty General");
  });

  await test(port, "second call on the same launch is a no-op", async () => {
    const s = buildSandbox(port, {});
    s.state.chats = [usedGeneral("a")];
    const first = await settle(s);
    const countAfterFirst = s.state.chats.length;
    const second = await settle(s);
    eq(first.created, true, "first created");
    eq(s.state.chats.length, countAfterFirst, "no growth on second call");
    eq(second.created, false, "second created");
    eq(second.targetId, null, "second is a no-op");
  });

  await test(port, "empty workspace yields exactly one empty General", async () => {
    const s = buildSandbox(port, {});
    s.state.chats = [];
    const out = await settle(s);
    eq(out.created, true, "created");
    eq(s.state.chats.length, 1, "chat count");
    eq(s.state.chats[0].mode, "general", "mode");
    eq(s.state.chats[0].messages.length, 0, "messages");
  });

  await test(port, "reuses an in-memory blank that has no disk file", async () => {
    const s = buildSandbox(port, {});
    s.state.chats = [blankGeneral("mem")];
    s.state.activeChatId = "mem";
    const out = await settle(s);
    eq(out.reused, true, "reused");
    eq(out.created, false, "created");
    eq(s.state.chats.length, 1, "chat count");
  });

  await test(port, "a premature call does not consume the one-shot flag", async () => {
    const s = buildSandbox(port, {});
    s.state.chats = [usedGeneral("a")];
    s.state.activeChatId = "a";
    s._chatDiskReady = false;
    const early = await settle(s);
    eq(early.targetId, null, "did nothing early");
    eq(s._blankGeneralSettled, false, "flag NOT burned");
    s._chatDiskReady = true;
    const late = await settle(s);
    eq(late.created, true, "late call still created");
    eq(late.targetId != null, true, "late call landed");
  });
}

/* Android-only: the index-shell layer and the Back-resume guard. */
async function androidSuite() {
  await test("android", "a shell with a real body on disk is not treated as blank", async () => {
    const s = buildSandbox("android", { sh: usedGeneral("sh") });
    s.state.chats = [blankGeneral("sh", { fromIndexShell: true })];
    s.state.activeChatId = "sh";
    const out = await settle(s);
    eq(out.created, true, "created");
    eq(s.state.chats.some((c) => c.id === "sh"), true, "shell preserved");
  });

  await test("android", "a shell with an unreadable body is never pruned", async () => {
    const s = buildSandbox("android", {});
    s.state.chats = [
      blankGeneral("sh1", { fromIndexShell: true }),
      blankGeneral("sh2", { fromIndexShell: true }),
    ];
    s.state.activeChatId = "sh1";
    const out = await settle(s);
    eq(out.pruned, 0, "pruned");
    eq(s.state.chats.filter((c) => c.fromIndexShell).length, 2, "both shells kept");
  });

  await test("android", "does not override a pending Back-resume", async () => {
    const s = buildSandbox("android", {});
    s.state.chats = [usedGeneral("a"), blankGeneral("b")];
    s.state.activeChatId = "a";
    s._pendingLastSession = { id: "a", mode: "general" };
    const out = await settle(s);
    eq(out.targetId, null, "did nothing");
    eq(s.state.activeChatId, "a", "active unchanged");
  });

  await test("android", "a Back-resume deferral does not consume the one-shot flag", async () => {
    const s = buildSandbox("android", {});
    s.state.chats = [usedGeneral("a"), blankGeneral("b")];
    s.state.activeChatId = "a";
    s._pendingLastSession = { id: "a", mode: "general" };
    await settle(s);
    eq(s._blankGeneralSettled, false, "flag NOT burned while Back is pending");
  });
}

/* Desktop-only: the dual-store read. A transcript that exists ONLY in OPFS must be
   honoured — otherwise the desktop port would call a used chat "blank" and delete it. */
async function desktopSuite() {
  await test("desktop", "a transcript that lives only in OPFS is not treated as blank", async () => {
    const s = buildSandbox("desktop", {}, { sh: usedGeneral("sh") });
    s.state.chats = [blankGeneral("sh")];          // body-less in memory, body in OPFS
    s.state.activeChatId = "sh";
    const out = await settle(s);
    eq(out.created, true, "created a real blank");
    eq(s.state.chats.some((c) => c.id === "sh"), true, "OPFS chat preserved");
    eq(s.state.activeChatId === "sh", false, "did not land on the used chat");
  });

  await test("desktop", "an OPFS transcript is hydrated into the slot", async () => {
    const s = buildSandbox("desktop", {}, { sh: usedGeneral("sh") });
    s.state.chats = [blankGeneral("sh")];
    s.state.activeChatId = "sh";
    await settle(s);
    const slot = s.state.chats.find((c) => c.id === "sh");
    eq(slot.messages.length, 1, "hydrated from OPFS");
  });

  await test("desktop", "blank in memory and blank in both stores is a real blank", async () => {
    const s = buildSandbox("desktop", {}, {});
    s.state.chats = [blankGeneral("x")];
    s.state.activeChatId = "x";
    const out = await settle(s);
    eq(out.reused, true, "reused");
    eq(out.created, false, "created");
  });
}

(async () => {
  for (const port of ["android", "desktop"]) await coreSuite(port);
  await androidSuite();
  await desktopSuite();
  console.log("\n" + passes + " passed, " + failures + " failed");
  process.exit(failures ? 1 : 0);
})();
