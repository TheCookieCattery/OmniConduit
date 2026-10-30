/* Scratch behavioural check for dedupeChatsById() — extracts the REAL functions out of
   the Android page and stubs only the host-facing deps, same approach as
   blankGeneralSettle.test.js. Run: node app/src/test/js/dedupeChatsById.scratch.test.js */
"use strict";
const fs = require("fs");
const path = require("path");
const vm = require("vm");

const ROOT = path.join(__dirname, "..", "..", "..", "..");
const SRC = path.join(ROOT, "app", "src", "main", "assets", "chatbot-code.html");
const HTML = fs.readFileSync(SRC, "utf8");

function extractFunction(src, name) {
  const needle = "function " + name + "(";
  const at = src.indexOf(needle);
  if (at < 0) throw new Error("function not found: " + name);
  const i = src.indexOf("{", at);
  let depth = 0;
  for (let j = i; j < src.length; j++) {
    if (src[j] === "{") depth++;
    else if (src[j] === "}") { depth--; if (depth === 0) return src.slice(at, j + 1); }
  }
  throw new Error("unbalanced: " + name);
}

function build(chats, ctx) {
  ctx = ctx || {};
  const calls = { bodyRemoved: [], indexRemoved: [], saved: 0, rendered: 0 };
  const sandbox = {
    console: { log: () => {}, info: () => {}, warn: () => {} },
    JSON, Math, Date, Array, Object, Number, String, Boolean, Set, Map,
    state: Object.assign({
      chats: chats, activeChatId: null, activeGeneralChatId: null,
      activePlanChatId: null, activeCodeChatId: null, activeRagChatId: null,
    }, ctx.state || {}),
    appMode: "general",
    normalizeChatMode: (m) => (m === "code" ? "code" : m === "general" ? "general"
      : m === "rag" ? "rag" : "plan"),
    setActiveIdForMode: (mode, id) => {
      const k = mode === "code" ? "activeCodeChatId" : mode === "general" ? "activeGeneralChatId"
        : mode === "rag" ? "activeRagChatId" : "activePlanChatId";
      sandbox.state[k] = id;
    },
    chatHasWritableContent: (c) => {
      const s = (c && Array.isArray(c.sources)) ? c.sources : null;
      if (s && s.length > 0) return true;
      const m = (c && Array.isArray(c.messages)) ? c.messages : null;
      if (!m || !m.length) return false;
      return m.some((x) => x && typeof x.content === "string" && x.content.length > 0);
    },
    chatReadFile: (c) => (ctx.disk && ctx.disk[c.id]) || null,
    chatsIndexAfterRemoval: (ids) => { calls.indexRemoved.push(ids.slice()); },
    chatBodyRemove: (c) => { calls.bodyRemoved.push(c.id); return true; },
    saveState: () => { calls.saved++; },
    renderChatList: () => { calls.rendered++; },
    renderMessages: () => { calls.rendered++; },
  };
  sandbox.window = sandbox;
  vm.createContext(sandbox);
  vm.runInContext("var _chatDedupRan = false;", sandbox);
  vm.runInContext(extractFunction(HTML, "_chatDedupeScore"), sandbox);
  vm.runInContext(extractFunction(HTML, "dedupeChatsById"), sandbox);
  return { sandbox, calls };
}

let fails = 0, passes = 0;
function check(name, cond, extra) {
  if (cond) { passes++; console.log("PASS  " + name); }
  else { fails++; console.log("FAIL  " + name + (extra ? "  -> " + extra : "")); }
}
const shell = (id) => ({ id, mode: "general", messages: [], createdAt: 1, fromIndexShell: true });
const real = (id, extra) => Object.assign({ id, mode: "general", model: "m", messages: [{ role: "user", content: "hi" }], createdAt: 2 }, extra || {});

// 1. shell + real duplicate: real copy kept, shell dropped, and NO body delete (survivor reads it)
{
  const s = shell("a"), r = real("a");
  const { sandbox, calls } = build([s, r], { state: { activeChatId: "a", activeGeneralChatId: "a" }, disk: { a: { messages: [{ content: "hi" }] } } });
  sandbox.dedupeChatsById();
  check("1 keeps exactly one copy", sandbox.state.chats.length === 1, sandbox.state.chats.length);
  check("1 keeps the real copy", sandbox.state.chats[0].messages.length === 1);
  check("1 does not delete the shared body", calls.bodyRemoved.length === 0, JSON.stringify(calls.bodyRemoved));
  check("1 removes the index id", JSON.stringify(calls.indexRemoved) === '[["a"]]', JSON.stringify(calls.indexRemoved));
  check("1 saves and renders once", calls.saved === 1 && calls.rendered === 2, calls.saved + "/" + calls.rendered);
}

// 2. unique chats are never touched, even empty ones
{
  const { sandbox, calls } = build([shell("x"), { id: "y", mode: "plan", messages: [], createdAt: 3 }], {});
  sandbox.dedupeChatsById();
  check("2 unique chats untouched", sandbox.state.chats.length === 2);
  check("2 no storage calls", calls.indexRemoved.length === 0 && calls.bodyRemoved.length === 0);
  check("2 no save when nothing dropped", calls.saved === 0, calls.saved);
}

// 3. never drop the copy that has messages
{
  const emptyButModel = { id: "z", mode: "general", model: "m", messages: [], createdAt: 9 };
  const withMsgs = { id: "z", mode: "general", messages: [{ role: "user", content: "keep me" }], createdAt: 1 };
  const { sandbox } = build([emptyButModel, withMsgs], {});
  sandbox.dedupeChatsById();
  check("3 keeps the copy with messages", sandbox.state.chats.length === 1 && sandbox.state.chats[0].messages.length === 1);
}

// 4. viewed/active copy dropped -> active pointer re-pointed to survivor, never left dangling
{
  const viewedShell = shell("v"), r = real("v");
  const { sandbox } = build([viewedShell, r], { state: { activeChatId: "v" }, disk: {} });
  sandbox.dedupeChatsById();
  const survivor = sandbox.state.chats[0];
  check("4 active id points at the surviving copy", sandbox.state.activeChatId === survivor.id && sandbox.state.chats.length === 1);
  check("4 active pointer is not a removed slot", sandbox.state.chats.some((c) => c.id === sandbox.state.activeChatId));
}

// 5. fav empty copy survives when the twin has no content either (no strictly better + content)
{
  const favEmpty = { id: "f", mode: "general", fav: true, model: "m", messages: [], createdAt: 5 };
  const otherEmpty = { id: "f", mode: "general", messages: [], createdAt: 6 };
  const { sandbox } = build([favEmpty, otherEmpty], {});
  sandbox.dedupeChatsById();
  check("5 protected copy not dropped without a content-bearing survivor",
    sandbox.state.chats.length === 1 && sandbox.state.chats[0].fav === true);
}

// 6. one-shot: a second call does nothing
{
  const { sandbox, calls } = build([shell("a"), real("a")], { disk: {} });
  sandbox.dedupeChatsById();
  const n = sandbox.state.chats.length;
  sandbox.dedupeChatsById();
  check("6 second call is a no-op", sandbox.state.chats.length === n && calls.saved === 1, calls.saved);
}

// 7. body IS removed when the survivor has no disk body (nothing to lose)
{
  const { sandbox, calls } = build([shell("q"), real("q")], { disk: {} });
  sandbox.dedupeChatsById();
  check("7 body removed when survivor has no disk body", calls.bodyRemoved.length === 1, JSON.stringify(calls.bodyRemoved));
}

console.log("\n" + passes + " passed, " + fails + " failed");
process.exit(fails ? 1 : 0);
