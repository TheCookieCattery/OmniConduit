/* resolveSearchModelId parity check: desktop (patched) vs android, extracted from the HTML.
   getAllModels() is stubbed; state.general carries searchModel / titleModel. */
import fs from "node:fs";

const FILES = {
  desktop: process.env.DESK_OVERRIDE || "G:/AndroidApps/ChatbotCodeHTML/desktop/Omniconduit_desktop.html",
  android: "G:/AndroidApps/ChatbotCodeHTML/app/src/main/assets/chatbot-code.html",
};

function extractFunction(lines, name){
  const re = new RegExp("^function\\s+" + name + "\\s*\\(");
  const s = lines.findIndex(l => re.test(l));
  if(s < 0) return null;
  let d = 0, e = -1;
  for(let k = s; k < lines.length; k++){
    for(const ch of lines[k]){
      if(ch === "{") d++;
      else if(ch === "}" && --d === 0){ e = k; break; }
    }
    if(e >= 0) break;
  }
  return e >= 0 ? lines.slice(s, e + 1).join("\n") : null;
}

const ALL = [
  { id: "openai::deepseek-flash", model: "deepseek-flash" },
  { id: "openai::deepseek-v4-pro", model: "deepseek-v4-pro" },
  { id: "kimi::kimi-k2", model: "kimi-k2" },
];

const CASES = {
  "searchModel valid, titleModel valid": { searchModel: "kimi-k2", titleModel: "deepseek-v4-pro" },
  "searchModel empty -> titleModel":     { searchModel: "", titleModel: "deepseek-v4-pro" },
  "searchModel stale/invalid -> titleModel": { searchModel: "gone-model", titleModel: "kimi-k2" },
  "both empty -> all[0]":                { searchModel: "", titleModel: "" },
  "searchModel bare model name resolves": { searchModel: "deepseek-v4-pro", titleModel: "" },
};

function run(file, g){
  const lines = fs.readFileSync(file, "utf8").split(/\r?\n/);
  const src = extractFunction(lines, "resolveSearchModelId");
  if(!src) return { error: "not found" };
  const state = { general: { ...g } };
  const fn = new Function("getAllModels", "state", "resolveTitleModelId", "console",
    src + "\n;return resolveSearchModelId;");
  const f = fn(() => ALL, state, () => "", console);
  return { id: f(), src };
}

const out = {};
for(const [label, file] of Object.entries(FILES)){
  const acc = { cases: {}, src: null };
  for(const [name, g] of Object.entries(CASES)){
    const r = run(file, g);
    acc.cases[name] = r.error || r.id;
    acc.src = r.src;
  }
  out[label] = acc;
}

for(const label of Object.keys(FILES)){
  console.log("\n=== " + label + " ===");
  for(const [name, id] of Object.entries(out[label].cases)){
    console.log("  " + name.padEnd(40) + " -> " + JSON.stringify(id));
  }
}

let pass = true;
const check = (n, c, d) => { if(!c) pass = false; console.log((c ? "PASS  " : "FAIL  ") + n + (d ? "  [" + d + "]" : "")); };
const D = out.desktop, A = out.android;
console.log("\n--- assertions ---");
check("no hard-coded deepseek-flash left in desktop function", !/deepseek-flash/.test(D.src));
check("desktop function text identical to android", D.src === A.src);
check("missing searchModel goes straight to titleModel",
  D.cases["searchModel empty -> titleModel"] === "openai::deepseek-v4-pro" && A.cases["searchModel empty -> titleModel"] === "openai::deepseek-v4-pro",
  D.cases["searchModel empty -> titleModel"]);
check("invalid searchModel goes straight to titleModel",
  D.cases["searchModel stale/invalid -> titleModel"] === "kimi::kimi-k2");
check("valid searchModel still wins",
  D.cases["searchModel valid, titleModel valid"] === "kimi::kimi-k2");
check("bare model name still resolves via endsWith",
  D.cases["searchModel bare model name resolves"] === "openai::deepseek-v4-pro");
check("empty/empty still falls to all[0] (preserved)",
  D.cases["both empty -> all[0]"] === "openai::deepseek-flash");
check("every case matches android", Object.keys(CASES).every(k => D.cases[k] === A.cases[k]));
console.log(pass ? "\nALL CHECKS PASSED" : "\nSOME CHECKS FAILED");
process.exit(pass ? 0 : 1);
