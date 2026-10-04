// throwaway probe: docx renders call one's sections
const fs = require("fs"), vm = require("vm"), zlib = require("zlib");

const sb = { console, setTimeout, clearTimeout, Promise, Date, Math, JSON, Object, Array,
  String, Number, Boolean, Error, Uint8Array, ArrayBuffer, Buffer, TextEncoder, TextDecoder,
  atob: b => Buffer.from(b, "base64").toString("binary"),
  btoa: s => Buffer.from(s, "binary").toString("base64"),
  navigator: { userAgent: "node" }, location: { href: "http://localhost/" } };
sb.window = sb; sb.self = sb; sb.global = sb;
sb.document = { getElementById: () => null, querySelector: () => null, querySelectorAll: () => [],
  createElement: () => ({ style: {}, setAttribute() {}, appendChild() {} }), body: { appendChild() {} } };
vm.createContext(sb);
for (const f of ["xlsx.full.min.js", "index.umd.js"]) vm.runInContext(fs.readFileSync(f, "utf8"), sb, { filename: f });
sb.docx.Packer.toBlob = d => sb.docx.Packer.toBuffer(d);

const t = fs.readFileSync("officedoc.html", "utf8");
const js = /<script>([\s\S]*?)<\/script>/.exec(t)[1];
const g = (a, b) => js.slice(js.indexOf(a), js.indexOf(b));
vm.runInContext("var XLSX_MIME='x'; var Blob=function(p,o){this.parts=p;this.type=o&&o.type;};", sb);
vm.runInContext(g("function stripFence(", "/* Compose bands, in inches"), sb, { filename: "a" });
vm.runInContext(g("/* Compose bands, in inches", "function parseSpec("), sb, { filename: "b" });
vm.runInContext(g("function asText(", '/* "Bold:" / "Bold'), sb, { filename: "c" });
vm.runInContext(g("function parseSpec(", "function callModel("), sb, { filename: "d" });
vm.runInContext(g("/* Column widths from the longest cell", "var MIME_FOR"), sb, { filename: "e" });

async function rows(spec) {
  const out = await sb.renderDocx(spec);
  const buf = out.blob.arrayBuffer ? Buffer.from(await out.blob.arrayBuffer()) : Buffer.from(out.blob);
  let off = 0, doc = "";
  while (off < buf.length - 4 && buf.readUInt32LE(off) === 0x04034b50) {
    const method = buf.readUInt16LE(off + 8), cs = buf.readUInt32LE(off + 18);
    const nl = buf.readUInt16LE(off + 26), el = buf.readUInt16LE(off + 28);
    const name = buf.slice(off + 30, off + 30 + nl).toString("utf8");
    const ds = off + 30 + nl + el;
    let data = buf.slice(ds, ds + cs);
    if (method === 8) { try { data = zlib.inflateRawSync(data); } catch (e) {} }
    if (name === "word/document.xml") doc = data.toString("utf8");
    off = ds + cs;
  }
  const body = (/<w:body>([\s\S]*)<\/w:body>/.exec(doc) || [, ""])[1];
  const out2 = [];
  const re = /<w:p\b[\s\S]*?<\/w:p>|<w:tbl>[\s\S]*?<\/w:tbl>/g;
  let m;
  while ((m = re.exec(body)) !== null) {
    const c = m[0];
    if (c.startsWith("<w:tbl")) { out2.push({ kind: "TABLE", text: "" }); continue; }
    const txt = [...c.matchAll(/<w:t[^>]*>([^<]*)<\/w:t>/g)].map(x => x[1]).join("");
    const head = /<w:pStyle w:val="Heading1"/.test(c);
    const bul = /<w:numPr>/.test(c);
    out2.push({ kind: txt.trim() === "" ? "EMPTY" : (head ? "HEADING" : (bul ? "BULLET" : "PROSE")), text: txt });
  }
  return out2;
}

const P = (n, c) => console.log(n.padEnd(56), c);
const show = ps => console.log("  " + ps.map(p => p.kind === "EMPTY" ? "·" : (p.kind === "TABLE" ? "[TBL]" : (p.kind === "BULLET" ? "*" : (p.kind === "HEADING" ? "H:" : "")) + p.text)).join("  "));

// The done-when: exec summary with 2 paragraphs and 5 bullets; a section with bullets: [].
const shaped = {
  title: "Report",
  sections: [
    { heading: "Executive Summary",
      paragraphs: ["First summary paragraph.", "Second summary paragraph."],
      bullets: ["point one", "point two", "point three", "point four", "point five"] },
    { heading: "No Bullets Here",
      paragraphs: ["Just prose."], bullets: [] },
    { heading: "With a Table",
      paragraphs: ["Before the table."], bullets: ["one item"],
      table: { title: "", headers: ["Factor", "Detail"], rows: [["Weather", "Dry spring"]] } }
  ]
};

(async () => {
  console.log("=== blocks built from call one's sections ===");
  const spec = sb.sectionsToDocxSpec(shaped, "");
  spec.blocks.forEach((b, i) => {
    const label = b.kind === "table" ? "TABLE " + JSON.stringify(b.item.headers) : b.kind + " " + JSON.stringify(b.item.text);
    console.log("  [" + i + "] " + label);
  });
  const execParas = spec.blocks.filter(b => b.kind === "paragraph" && /summary paragraph/.test(b.item.text));
  const execBullets = spec.blocks.filter(b => b.kind === "bullet" && /^point/.test(b.item.text));
  P("exec summary has two paragraphs:", execParas.length === 2);
  P("exec summary has five bullets:", execBullets.length === 5);
  P("no paragraph carries a bullet:", spec.blocks.filter(b => b.kind === "paragraph").every(b => !b.item.bullet));
  P("no bullet carries a leading '- ':", !spec.blocks.some(b => /^\s*-/.test(b.item && b.item.text || "")));
  P("bullets: [] yields no bullets for that section:", (() => {
    const i = spec.blocks.findIndex(b => b.kind === "heading" && b.item.text === "No Bullets Here");
    for (let k = i + 1; k < spec.blocks.length; k++) {
      if (spec.blocks[k].kind === "heading") break;
      if (spec.blocks[k].kind === "bullet") return false;
    }
    return true;
  })());
  const ti = spec.blocks.findIndex(b => b.kind === "table");
  const hi = spec.blocks.findIndex(b => b.kind === "heading" && b.item.text === "With a Table");
  P("table stays on its section:", ti > hi);

  console.log("");
  console.log("=== leading '- ' stripped ===");
  const messy = sb.sectionsToDocxSpec({
    title: "T",
    sections: [{ heading: "H", paragraphs: ["- looks like a bullet", "plain prose"],
      bullets: ["- already dashed", "clean"] }]
  }, "");
  messy.blocks.filter(b => b.kind !== "table").forEach(b => console.log("  ", b.kind, JSON.stringify(b.item.text)));
  P("paragraph '- ' stripped:", messy.blocks.find(b => b.kind === "paragraph").item.text === "looks like a bullet");
  P("bullet '- ' stripped:", messy.blocks.filter(b => b.kind === "bullet")[0].item.text === "already dashed");
  P("stripped paragraph is still not a bullet:", messy.blocks.find(b => b.kind === "paragraph").item.bullet === undefined);

  console.log("");
  console.log("=== rendered document ===");
  const r = await rows(spec);
  show(r);
  const bullets = r.filter(p => p.kind === "BULLET");
  const prose = r.filter(p => p.kind === "PROSE");
  P("five bullets rendered:", bullets.filter(p => /^point/.test(p.text)).length === 5);
  P("summary paragraphs rendered as prose:", prose.filter(p => /summary paragraph/.test(p.text)).length === 2);
  P("no prose begins with '- ':", !prose.some(p => /^\s*-/.test(p.text)));
  P("no text still contains '- ' marker:", !r.some(p => /^-\s/.test((p.text || "").trim())));
  console.log("");
  const noBulletIdx = r.findIndex(p => p.text === "No Bullets Here");
  P("section with bullets:[] has no bullets after it:", (() => {
    for (let k = noBulletIdx + 1; k < r.length; k++) {
      if (r[k].kind === "HEADING") break;
      if (r[k].kind === "BULLET") return false;
    }
    return true;
  })());
  P("table rendered once:", r.filter(p => p.kind === "TABLE").length === 1);

  console.log("");
  console.log("=== pptx / xlsx untouched ===");
  const ps = sb.parseSpec(JSON.stringify({ format: "pptx", title: "D", slides: [{ title: "S", bullets: ["a"] }] }));
  P("pptx parses:", ps.slides.length === 1 && ps.slides[0].bullets.length === 1);
  const xs = sb.parseSpec(JSON.stringify({ format: "xlsx", title: "D", rows: [["h"], ["1"]] }));
  P("xlsx parses:", xs.rows.length === 2);
})().catch(e => console.log("ERROR:", e.message));
