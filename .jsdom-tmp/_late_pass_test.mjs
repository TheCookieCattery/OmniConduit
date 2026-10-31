/* Late-pass scheduling test for cleanupBlankGeneralChats.
   Uses REAL timers through the real scheduleBlankCleanup()/blankCleanupBootArmed()
   path, and reproduces the reported failure: the early pass runs while state.chats
   holds no removable blanks, and the extra rows appear afterwards.

   Before the fix the early pass burned _blankCleanupRan and the late pass never ran.
   After the fix the early pass leaves the flag false and the late pass cleans up. */

import fs from "node:fs";
import vm from "node:vm";

const SRC = "G:/AndroidApps/ChatbotCodeHTML/desktop/Omniconduit_desktop.html";
const lines = fs.readFileSync(SRC, "utf8").split(/\r?\n/);
const _open = lines.findIndex((l, i) => i > 1000 && /^\s*<script>\s*$/.test(l));
const _close = lines.findIndex((l, i) => i > _open && /^\s*<\/script>\s*$/.test(l));
const body = lines.slice(_open + 1, _close).join("\n");

function mk(){
  return { style:{}, dataset:{},
    classList:{ add(){}, remove(){}, contains(){return false;}, toggle(){} },
    children:[], innerHTML:"", textContent:"", value:"", checked:false, disabled:false,
    appendChild(c){ this.children.push(c); return c; }, removeChild(){}, remove(){},
    setAttribute(){}, getAttribute(){return null;},
    addEventListener(){}, removeEventListener(){},
    querySelector(){return null;}, querySelectorAll(){return [];}, closest(){return null;},
    focus(){}, blur(){}, getBoundingClientRect(){ return {top:0,left:0,width:0,height:0}; },
    insertAdjacentHTML(){}, click(){}, scrollTo(){}, scrollIntoView(){} };
}

const LOGS = [];
function makeLaunch(){
  const els = new Map();
  const store = new Map();
  const doc = {
    documentElement: mk(), body: mk(), head: mk(),
    createElement: mk, createTextNode: (t)=>({textContent:t}),
    getElementById: (id)=>{ if(!els.has(id)) els.set(id, mk()); return els.get(id); },
    querySelector: ()=>null, querySelectorAll: ()=>[],
    addEventListener(){}, removeEventListener(){},
    visibilityState:"visible", readyState:"complete",
    fonts:{ ready: Promise.resolve() }, execCommand(){},
  };
  const capture = (lvl)=>(...args)=> LOGS.push(lvl + " " + args.map(a=>String(a)).join(" "));
  const win = {
    document: doc,
    localStorage: {
      getItem:(k)=> store.has(k)? store.get(k): null,
      setItem:(k,v)=>{ store.set(k,String(v)); }, removeItem:(k)=>store.delete(k),
      clear:()=>store.clear(), key:(i)=>[...store.keys()][i] ?? null,
      get length(){ return store.size; },
    },
    sessionStorage:{ getItem:()=>null, setItem(){}, removeItem(){} },
    navigator:{ userAgent:"node", maxTouchPoints:0, clipboard:{writeText:async()=>{}}, languages:["en"], onLine:true },
    location:{ href:"http://localhost/", origin:"http://localhost", protocol:"http:", search:"", hash:"", pathname:"/" },
    matchMedia:()=>({ matches:false, addEventListener(){}, removeEventListener(){}, addListener(){}, removeListener(){} }),
    addEventListener(){}, removeEventListener(){},
    setTimeout, clearTimeout, setInterval, clearInterval,
    requestAnimationFrame:(cb)=>setTimeout(()=>cb(Date.now()),0),
    cancelAnimationFrame:(id)=>clearTimeout(id),
    alert(){}, confirm:()=>true, prompt:()=>null,
    getComputedStyle:()=>({ getPropertyValue:()=>"" }),
    URL:{ createObjectURL:()=>"blob:x", revokeObjectURL(){} },
    Blob:class{}, File:class{}, FileReader:class{ readAsDataURL(){} readAsText(){} },
    indexedDB:undefined,
    crypto:{ randomUUID:()=>"u"+Math.random().toString(36).slice(2) },
    innerWidth:1280, innerHeight:800, devicePixelRatio:1, scrollY:0, pageYOffset:0,
    CSS:{ supports:()=>false },
    fetch: async()=>{ throw new Error("no net"); },
    console: { log:capture("LOG"), info:capture("INFO"), warn:capture("WARN"), error:capture("ERR"), debug:capture("DBG") },
  };
  win.window=win; win.self=win; win.globalThis=win; win.top=win; win.parent=win;
  win.structuredClone=(x)=>JSON.parse(JSON.stringify(x));
  win.marked={ setOptions(){}, parse:(s)=>String(s) };
  win.hljs={ highlight:(s)=>String(s) };
  win.katex={ renderToString:(s)=>String(s) };
  win.renderMathInElement=()=>{};
  win.DOMPurify={ sanitize:(s)=>String(s), addHook(){}, isSupported:true };
  win.mammoth={}; win.pdfjsLib={ GlobalWorkerOptions:{} };

  const ctx = vm.createContext(win);
  vm.runInContext(body, ctx, { filename:"app.js", timeout:20000 });
  const E = (expr)=> vm.runInContext(expr, ctx);
  return { E, ctx };
}

const results = [];
function check(name, cond, detail){
  results.push({ name, pass:!!cond });
  console.log((cond?"PASS  ":"FAIL  ") + name + (detail?"   ["+detail+"]":""));
}
const sleep = (ms)=> new Promise(r=>setTimeout(r, ms));

const { E } = makeLaunch();

// deterministic disk seams: nothing on disk, removal is a no-op
E(`
  __diskBodies = new Map();
  chatReadFile = function(c){ return null; };
  chatReadFileOpfs = async function(c){ return null; };
  chatsIndexAfterRemoval = async function(){};
  chatBodyRemove = async function(c){ return true; };
  hydrateDeskFromDisk = function(){};
`);
E(`
  function __mk(over){
    var c = { id: uid(), title: t("chat.new.default"), model:"", systemPrompt:"",
              mode:"general", fav:false, messages:[], createdAt: Date.now() };
    if(over) for(var k in over) c[k] = over[k];
    return c;
  }
`);

// ---------------------------------------------------------------
// Scenario: cold start whose early pass finds nothing, then three
// extra blanks appear (as a hydrate merge / slow settle would).
// ---------------------------------------------------------------
E(`
  // one real conversation the user is on, alone in the list
  var __real = __mk({ title:"Real conversation", messages:[{role:"user",content:"hi"}] });
  state.chats = [__real];
  state.activeChatId = __real.id;
  state.activeGeneralChatId = null;
  _blankGeneralSettled = true;          // settle already ran
  _blankCleanupRan = false;
  _blankCleanupScheduled = false;
  _blankCleanupLateScheduled = false;
  _userHasTakenControl = false;
  // gates open immediately
  _chatDiskReady = true; _chatHydrateRan = true; _blankBootSettleResolved = true;
`);
check("setup: one real chat, no blanks yet", E(`state.chats.length`) === 1);

// arm via the real boot path
E(`blankCleanupBootArmed(null)`);

// The early pass fires at BANDAID_MS (1500). Inject the extra rows just BEFORE it,
// so the early pass is the one that sees them ... that would pass trivially.
// Instead: inject them just AFTER the early pass, which is the reported failure.

await sleep(1700);            // early pass has run by now
const afterEarly = {
  removed: E(`state.chats.length`),
  ran: E(`_blankCleanupRan`),
};
check("early pass ran on an empty-of-blanks list and removed nothing", afterEarly.removed === 1,
      "chats=" + afterEarly.removed);
check("early empty pass did NOT burn the one-shot", afterEarly.ran === false, "_blankCleanupRan=" + afterEarly.ran);
check("late pass was scheduled (log present)", LOGS.some(l=>l.includes("[desktop-phantom] late pass scheduled")),
      LOGS.filter(l=>l.includes("desktop-phantom")).join(" | ") || "no log");

// now the extra blanks land, exactly what a late hydrate/settle would push in
E(`
  var __b1 = __mk({ title:"New chat" });
  var __b2 = __mk({ title:"New chat" });
  var __b3 = __mk({ title:"New chat" });
  state.chats = [__b1, __b2, __b3, __real];
  state.activeChatId = __real.id;
`);
check("three extra blanks injected after the early pass", E(`state.chats.length`) === 4);

// late pass fires at LATE_MS (2500) from gates open. We are ~1700ms in.
await sleep(1400);

const finalChats = E(`state.chats.map(c=>({title:c.title, msgs:(c.messages||[]).length}))`);
const finalN = finalChats.length;
const realKept = E(`state.chats.some(c => c.id === __real.id)`);
const removedLogs = LOGS.filter(l=>l.includes("[desktop-phantom] removed"));

check("late pass removed every extra blank (4 -> 1)", finalN === 1, "final=" + finalN + " " + JSON.stringify(finalChats));
check("the chat with messages survived", realKept === true);
check("one '[desktop-phantom] removed <id>' log per removal",
      removedLogs.length === 3, "removedLogs=" + removedLogs.length);
check("removal logs use the required format",
      removedLogs.every(l=>/^LOG \[desktop-phantom\] removed \S+/.test(l)),
      removedLogs[0] || "none");
check("one-shot is now set (work actually happened)", E(`_blankCleanupRan`) === true);

// ---- a further manual call must now be a no-op ----
const beforeManual = E(`state.chats.length`);
await E(`cleanupBlankGeneralChats()`);
check("after a successful pass the one-shot blocks further runs",
      E(`state.chats.length`) === beforeManual, "n=" + E(`state.chats.length`));

const passed = results.filter(r=>r.pass).length;
console.log("\n==== " + passed + "/" + results.length + " passed ====");
if(passed !== results.length) process.exit(1);
