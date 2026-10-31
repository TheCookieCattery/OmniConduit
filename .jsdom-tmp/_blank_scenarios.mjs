/* Scenario tests for the desktop blank-chat lifecycle.
   Drives the REAL functions extracted from Omniconduit_desktop.html through vm.
   All app internals are reached via runInContext expressions (let/const bindings
   are lexical and not visible on the context object). */

import fs from "node:fs";
import vm from "node:vm";

const SRC = "G:/AndroidApps/ChatbotCodeHTML/desktop/Omniconduit_desktop.html";
const lines = fs.readFileSync(SRC, "utf8").split(/\r?\n/);
// app <script> body: locate dynamically (line numbers shift as the file grows)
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
    focus(){}, blur(){} ,
    getBoundingClientRect(){ return {top:0,left:0,width:0,height:0}; },
    insertAdjacentHTML(){}, click(){}, scrollTo(){}, scrollIntoView(){} };
}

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
  console,
};
win.window=win; win.self=win; win.globalThis=win; win.top=win; win.parent=win;
win.structuredClone=(o)=>JSON.parse(JSON.stringify(o));
win.marked={ setOptions(){}, parse:(s)=>String(s) };
win.hljs={ highlight:(s)=>String(s) };
win.katex={ renderToString:(s)=>String(s) };
win.renderMathInElement=()=>{};
win.DOMPurify={ sanitize:(s)=>String(s), addHook(){}, isSupported:true };
win.mammoth={}; win.pdfjsLib={ GlobalWorkerOptions:{} };

const ctx = vm.createContext(win);
vm.runInContext(body, ctx, { filename:"app.js", timeout:20000 });
const E = (expr)=> vm.runInContext(expr, ctx);

const results = [];
function check(name, cond, detail){
  results.push({ name, pass:!!cond });
  console.log((cond?"PASS  ":"FAIL  ") + name + (detail?"   ["+detail+"]":""));
}

/* Install deterministic disk stubs into the app's lexical scope.
   chatReadFile / chatReadFileOpfs / index+body removal are the four seams the
   cleanup and settle depend on, so faking them isolates the logic under test. */
E(`
  var __diskBodies = new Map();
  var __removed = [];
  chatReadFile = function(c){ var id=String((c&&c.id)||c||""); return __diskBodies.get(id) || null; };
  chatReadFileOpfs = async function(c){ var id=String((c&&c.id)||c||""); return __diskBodies.get(id) || null; };
  chatsIndexAfterRemoval = async function(){};
  chatBodyRemove = async function(c){ __removed.push(String((c&&c.id)||c||"")); return true; };
  hydrateDeskFromDisk = function(){};
`);

E(`
  function __mk(over){
    var c = { id: uid(), title: t("chat.new.default"), model:"", systemPrompt:"",
              mode:"general", fav:false, messages:[], createdAt: Date.now() };
    if(over) for(var k in over) c[k] = over[k];
    return c;
  }
  function __reset(chats, activeId){
    state.chats = chats || [];
    state.activeChatId = (activeId !== undefined && activeId !== null) ? activeId
                        : (state.chats[0] ? state.chats[0].id : null);
    state.activeGeneralChatId = null; state.activePlanChatId = null;
    state.activeCodeChatId = null; state.activeRagChatId = null;
    _blankGeneralSettled = false; _blankCleanupRan = false;
    _userHasTakenControl = false; __diskBodies.clear(); __removed.length = 0;
  }
`);

// ============ 1. the isPrivateChat crash ============
{
  E(`__reset([])`);
  const r = E(`(function(){
     var c = __mk({ title:"hello", messages:[{role:"assistant",content:"hi"}] });
     return _resolveChatEmptiness(c);
  })()`);
  check("1a _resolveChatEmptiness no longer throws (proven:true)", r && r.proven===true && r.blank===false, JSON.stringify(r));

  const r2 = E(`_resolveChatEmptiness(__mk({ title:"New chat" }))`);
  check("1b empty general resolves blank+proven", r2.blank===true && r2.proven===true, JSON.stringify(r2));
}

// ============ 2. newChat boot tag ============
{
  E(`__reset([]); _chatDiskReady = false; newChat();`);
  const seed = E(`({ n: state.chats.length, w: state.chats[0].isWelcome })`);
  check("2a seed minted before disk-ready carries isWelcome:true", seed.w === true, "isWelcome=" + seed.w);
  E(`__reset([]); _chatDiskReady = true; newChat();`);
  const real = E(`({ w: state.chats[0].isWelcome })`);
  check("2b real mint (disk-ready) is NOT tagged", real.w === false, "isWelcome=" + real.w);
  check("2c newChat sets _userHasTakenControl", E(`_userHasTakenControl`) === true);
}

// ============ 3. settle ============
await (async ()=>{
  E(`_chatDiskReady = true;`);

  { // reuse existing real blank
    E(`__reset([__mk({isWelcome:false})]);`);
    const r = await E(`settleColdStartGeneralChat()`);
    const n = E(`state.chats.length`);
    check("3a settle reuses an existing real blank (1 -> 1)", n === 1 && r.reused === true, "n=" + n);
  }
  { // lone boot placeholder promoted in place
    E(`__reset([__mk({isWelcome:true})]);`);
    const r = await E(`settleColdStartGeneralChat()`);
    const n = E(`state.chats.length`);
    const w = E(`state.chats[0].isWelcome`);
    check("3b settle promotes a lone placeholder without minting a duplicate", n === 1, "n=" + n + " created=" + r.created);
    check("3b2 promoted placeholder is untagged", w === false, "isWelcome=" + w);
  }
  { // nothing at all
    E(`__reset([]);`);
    const r = await E(`settleColdStartGeneralChat()`);
    const n = E(`state.chats.length`);
    const w = E(`state.chats[0] && state.chats[0].isWelcome`);
    check("3c settle creates exactly one when none exists", n === 1 && r.created === true, "n=" + n);
    check("3c2 created blank is untagged", w === false, "isWelcome=" + w);
  }
  { // real blank + placeholder -> prefer real, prune placeholder
    E(`__reset([__mk({isWelcome:true, createdAt: Date.now()}),
                __mk({isWelcome:false, createdAt: Date.now()-5000})]);`);
    await E(`settleColdStartGeneralChat()`);
    const n = E(`state.chats.length`);
    const w = E(`state.chats[0] && state.chats[0].isWelcome`);
    check("3d settle prefers the real blank and prunes the placeholder", n === 1 && w === false, "n=" + n + " kept.isWelcome=" + w);
  }
})();

// ============ 4. cleanup ============
await (async ()=>{
  const ready = `_chatDiskReady=true; _chatHydrateRan=true; _blankBootSettleResolved=true; _blankGeneralSettled=true;`;

  { // two blanks, one active
    E(`__reset([__mk({title:"New chat"}), __mk({title:"New chat"})]); var __a = state.chats[0].id; ${ready} _blankCleanupRan=false; state.activeChatId=__a;`);
    const r = await E(`cleanupBlankGeneralChats()`);
    const n = E(`state.chats.length`);
    const kept = E(`state.chats[0] && state.chats[0].id === __a`);
    check("4a removes the non-active proven-empty default blank", r.removed.length === 1 && n === 1, "removed=" + r.removed.length + " left=" + n);
    check("4a2 the ACTIVE chat survived", kept === true);
    check("4a3 removal used the delete helpers", E(`__removed.length`) === 1, "bodyRemove calls=" + E(`__removed.length`));
  }
  { // messages protect
    E(`__reset([__mk({title:"New chat"}), __mk({title:"New chat", messages:[{role:"user",content:"keep"}]})]); ${ready} _blankCleanupRan=false; state.activeChatId=state.chats[0].id; var __b=state.chats[1].id;`);
    await E(`cleanupBlankGeneralChats()`);
    check("4b never removes a chat that has messages", E(`state.chats.some(c=>c.id===__b)`) === true);
  }
  { // favourite immortal
    E(`__reset([__mk({title:"New chat"}), __mk({title:"New chat", fav:true})]); ${ready} _blankCleanupRan=false; state.activeChatId=state.chats[0].id; var __c=state.chats[1].id;`);
    await E(`cleanupBlankGeneralChats()`);
    check("4c never removes a favourite", E(`state.chats.some(c=>c.id===__c)`) === true);
  }
  { // body on disk protects
    E(`__reset([__mk({title:"New chat"}), __mk({title:"New chat"})]); ${ready} _blankCleanupRan=false; state.activeChatId=state.chats[0].id; var __d=state.chats[1].id; __diskBodies.set(__d, {id:__d, messages:[{role:"user",content:"disk transcript"}]});`);
    await E(`cleanupBlankGeneralChats()`);
    check("4d keeps a blank whose body is on disk (not proven empty)", E(`state.chats.some(c=>c.id===__d)`) === true);
  }
  { // one-shot
    E(`__reset([__mk({title:"New chat"}), __mk({title:"New chat"}), __mk({title:"New chat"})]); ${ready} _blankCleanupRan=false; state.activeChatId=state.chats[0].id;`);
    await E(`cleanupBlankGeneralChats()`);
    const afterFirst = E(`state.chats.length`);
    E(`state.chats.push(__mk({title:"New chat"}));`);
    await E(`cleanupBlankGeneralChats()`);
    const final = E(`state.chats.length`);
    check("4e cleanup is one-shot per launch", final === afterFirst + 1, "afterFirst=" + afterFirst + " final=" + final);
  }
  { // closed gate
    E(`__reset([__mk({title:"New chat"}), __mk({title:"New chat"})]); _chatHydrateRan=false; _chatDiskReady=true; _blankBootSettleResolved=true; _blankCleanupRan=false;`);
    const r = await E(`cleanupBlankGeneralChats()`);
    check("4f closed gate does no work and does not burn the one-shot",
          r.removed.length === 0 && E(`_blankCleanupRan`) === false, "removed=" + r.removed.length);
  }
  { // a live (titled, non-empty) chat is never a candidate
    E(`__reset([__mk({title:"New chat"}), __mk({title:"My real chat", messages:[{role:"user",content:"x"}]})]); ${ready} _blankCleanupRan=false; state.activeChatId=state.chats[0].id;`);
    await E(`cleanupBlankGeneralChats()`);
    check("4g never touches a chat with a real title/messages", E(`state.chats.length`) === 2, "n=" + E(`state.chats.length`));
  }
})();

// ============ 5. sidebar shows every chat of the mode (render filter REVERTED) ============
{
  E(`__reset([__mk({title:"Real conversation", messages:[{role:"user",content:"x"}]}),
              __mk({title:"New chat"}), __mk({title:"New chat"})]);
     state.activeChatId = state.chats[0].id; _chatListSig = null;`);
  let rows = E(`(function(){
    var list = document.getElementById("chatList");
    var n = 0;
    list.appendChild = function(c){ n++; return c; };
    renderChatList();
    return n;
  })()`);
  check("5a sidebar shows INACTIVE blank 'New chat' rows again (3 chats -> 3 rows)", rows === 3, "rows=" + rows);

  rows = E(`(function(){
    state.activeChatId = state.chats[1].id; _chatListSig = null;
    var list = document.getElementById("chatList");
    var n = 0; list.appendChild = function(c){ n++; return c; };
    renderChatList();
    return n;
  })()`);
  check("5b the ACTIVE blank is still drawn (all 3 rows)", rows === 3, "rows=" + rows);

  // favs-only view still filters, independently of the removed blank-hide
  rows = E(`(function(){
    state.general.favsOnly = true;
    state.chats[2].fav = true;
    state.activeChatId = state.chats[0].id; _chatListSig = null;
    var list = document.getElementById("chatList");
    var n = 0; list.appendChild = function(c){ n++; return c; };
    renderChatList();
    state.general.favsOnly = false;
    return n;
  })()`);
  check("5c favs-only filter still applies (only the favourite = 1 row)", rows === 1, "rows=" + rows);
}

const passed = results.filter(r=>r.pass).length;
console.log("\n==== " + passed + "/" + results.length + " passed ====");
const failed = results.filter(r=>!r.pass);
if(failed.length) console.log("FAILED: " + failed.map(f=>f.name).join("; "));
process.exit(failed.length ? 1 : 0);
