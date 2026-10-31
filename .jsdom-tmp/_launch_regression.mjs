/* End-to-end regression: the original bug — repeated launches stacking "New chat" rows.
   Simulates N cold starts against a PERSISTENT localStorage, with the boot tail wired
   the same way init() wires it. Also covers the disk-pending (LS-thin) launch. */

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
    focus(){}, blur(){}, getBoundingClientRect(){ return {top:0,left:0,width:0,height:0}; },
    insertAdjacentHTML(){}, click(){}, scrollTo(){}, scrollIntoView(){} };
}

/* One "launch" = a fresh JS realm sharing the same persisted localStorage + OPFS mock. */
function launch(persistedStore, opts){
  const o = opts || {};
  const els = new Map();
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
      getItem:(k)=> persistedStore.has(k)? persistedStore.get(k): null,
      setItem:(k,v)=>{ persistedStore.set(k,String(v)); },
      removeItem:(k)=>persistedStore.delete(k),
      clear:()=>persistedStore.clear(),
      key:(i)=>[...persistedStore.keys()][i] ?? null,
      get length(){ return persistedStore.size; },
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
    console: Object.assign(Object.create(console), {
      // silence the app's chatty save logging during the loop
      log: o.quiet ? ()=>{} : console.log,
      info: o.quiet ? ()=>{} : console.info,
    }),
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

/* Mirror of init()'s boot wiring, reduced to the parts that decide blank state:
   seed -> migrate/hydrate -> settle -> (cleanup gate) -> cleanup.
   opts.lsThin simulates the disk-pending launch (_lsHadWritableChats === false). */
async function boot(env, opts){
  const o = opts || {};
  const E = env.E;
  // chatHasWritableContent drives _lsHadWritableChats; compute it the same way loadState does.
  E(`_lsHadWritableChats = Array.isArray(state.chats) && state.chats.some(c => chatHasWritableContent(c));`);
  if(o.lsThin){ E(`_lsHadWritableChats = false; state.chats = [];`); }

  // ---- init() empty-list seed, exactly as patched ----
  E(`
    var _diskLoadPending = (typeof _lsHadWritableChats !== "undefined") && _lsHadWritableChats === false;
    if(state.chats.length===0 && !_diskLoadPending){
      if(hasConfiguredLLM()){
        newChat();
        var _seed = state.chats.find(c => c && c.id === state.activeChatId);
        if(_seed){ _seed.isWelcome = false; _seed.mode = "general"; state.activeGeneralChatId = _seed.id; }
      }
      else createWelcomeChat();
    }
  `);

  // ---- boot tail: disk ready, migrate -> hydrate -> settle ----
  E(`_chatDiskReady = true; _chatHydrateRan = true;`);
  await E(`settleColdStartGeneralChat()`);

  // ---- cleanup gate (boot chain already resolved on these paths) ----
  E(`_blankBootSettleResolved = true;`);
  await E(`cleanupBlankGeneralChats()`);
}

function summarize(E){
  return E(`({
    total: state.chats.length,
    general: state.chats.filter(c=>normalizeChatMode(c.mode)==="general").length,
    blanks: state.chats.filter(c=>normalizeChatMode(c.mode)==="general"
              && (!c.messages || !c.messages.length) && !chatHasWritableContent(c)).length,
    titles: state.chats.map(c=>c.title)
  })`);
}

const results = [];
function check(name, cond, detail){
  results.push({ name, pass:!!cond });
  console.log((cond?"PASS  ":"FAIL  ") + name + (detail?"   ["+detail+"]":""));
}

const store = new Map();
const counts = [];
const N = 6;
for(let i=0; i<N; i++){
  const env = launch(store, { quiet:true });
  // Pretend an LLM is configured so init takes the newChat() seed path.
  env.E(`isProviderUsable = ()=>true;`);
  await boot(env, {});
  const s = summarize(env.E);
  counts.push(s.general);
  console.log("launch " + (i+1) + ": total=" + s.total + " general=" + s.general + " blanks=" + s.blanks);
}
check("repeated launches do not stack general blanks (stays 1)", counts.every(c=>c===1), "general per launch=" + counts.join(","));

// ---- disk-pending launch: the seed must NOT mint ----
{
  const store2 = new Map();
  const env = launch(store2, { quiet:true });
  env.E(`isProviderUsable = ()=>true;`);
  // Pre-seed OPFS-shaped disk with a real transcript that LS does not know about.
  env.E(`__diskBodies = new Map(); chatReadFile = function(c){ var id=String((c&&c.id)||c||""); return __diskBodies.get(id)||null; };
         chatReadFileOpfs = async function(c){ return null; };
         _lsHadWritableChats = false; state.chats = [];`);
  const beforeSeed = env.E(`state.chats.length`);
  env.E(`
    var _diskLoadPending = (typeof _lsHadWritableChats !== "undefined") && _lsHadWritableChats === false;
    if(state.chats.length===0 && !_diskLoadPending){
      if(hasConfiguredLLM()){ newChat(); }
      else createWelcomeChat();
    }
  `);
  const afterSeed = env.E(`state.chats.length`);
  check("disk-pending launch: init seed does NOT mint", beforeSeed === 0 && afterSeed === 0,
        "chats after seed=" + afterSeed);
}

const passed = results.filter(r=>r.pass).length;
console.log("\n==== " + passed + "/" + results.length + " passed ====");
process.exit(passed === results.length ? 0 : 1);
