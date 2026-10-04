// throwaway probe: empty paragraph placement in the docx body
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

async function bodyOf(md) {
  const spec = sb.markdownToDocxSpec(md, "T");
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
  // Walk paragraphs in order. Record text, whether it is empty, a heading, or a bullet.
  const body = (/<w:body>([\s\S]*)<\/w:body>/.exec(doc) || [, ""])[1];
  const paras = [];
  const re = /<w:p\b[\s\S]*?<\/w:p>|<w:tbl>[\s\S]*?<\/w:tbl>/g;
  let m;
  while ((m = re.exec(body)) !== null) {
    const chunk = m[0];
    if (chunk.startsWith("<w:tbl")) { paras.push({ kind: "TABLE" }); continue; }
    const txt = [...chunk.matchAll(/<w:t[^>]*>([^<]*)<\/w:t>/g)].map(x => x[1]).join("");
    const heading = /<w:pStyle w:val="Heading1"/.test(chunk);
    const bullet = /<w:numPr>/.test(chunk);
    paras.push({
      kind: txt.trim() === "" ? "EMPTY" : (heading ? "HEADING" : (bullet ? "BULLET" : "PROSE")),
      text: txt
    });
  }
  return paras;
}

  const P = (n, c) => console.log(n.padEnd(58), c);
  const show = ps => console.log("  " + ps.map(p => p.kind === "EMPTY" ? "·" : (p.kind === "TABLE" ? "[TBL]" : (p.kind === "BULLET" ? "*" : "") + p.text)).join("  "));
  // body_ drops the leading document-title paragraph so counts cover content only.
  const body_ = ps => {
    const i = ps.findIndex(p => p.kind !== "EMPTY" && p.text !== "T");
    let out = i > 0 ? ps.slice(i) : ps.slice();
    // A trailing spacer is expected after a table; ignore it for "trailing" checks.
    return out;
  };

(async () => {
  console.log("=== two prose blocks ===");
  const a = await bodyOf("First prose block.\n\nSecond prose block.");
  show(a);
  const i1 = a.findIndex(p => p.text === "First prose block.");
  P("blank paragraph between them:", a[i1 + 1] && a[i1 + 1].kind === "EMPTY");
  P("two prose paragraphs kept:", a.filter(p => p.kind === "PROSE").length === 2);

  console.log("");
  console.log("=== bullet list ===");
  const b = await bodyOf("- one\n- two\n- three");
  show(b);
  P("no empty between bullets:", !b.some((p, i) => p.kind === "EMPTY" && b[i + 1] && b[i + 1].kind === "BULLET"));
  P("all three bullets present:", b.filter(p => p.kind === "BULLET").length === 3);
  P("bullets are adjacent:", (() => {
    const idx = b.map((p, i) => p.kind === "BULLET" ? i : -1).filter(i => i >= 0);
    return idx.every((v, k) => k === 0 || v === idx[k - 1] + 1);
  })());

  console.log("");
  console.log("=== heading + paragraph + bullets + table ===");
  const c = await bodyOf("# Section\n\nIntro prose.\n\n- b1\n- b2\n\n| H | V |\n| --- | --- |\n| a | 1 |");
  show(c);
  const hs = c.findIndex(p => p.kind === "HEADING");
  P("blank after heading:", c[hs + 1] && c[hs + 1].kind === "EMPTY");
  const pr = c.findIndex(p => p.text === "Intro prose.");
  P("blank after paragraph:", c[pr + 1] && c[pr + 1].kind === "EMPTY");
  P("no blank between the two bullets:", (() => {
    const bi = c.map((p, i) => p.kind === "BULLET" ? i : -1).filter(i => i >= 0);
    return bi.length === 2 && bi[1] === bi[0] + 1;
  })());
  const ti = c.findIndex(p => p.kind === "TABLE");
  P("table order kept:", ti > pr);
  P("bullet rules kept (2 bullets):", c.filter(p => p.kind === "BULLET").length === 2);

  console.log("");
  console.log("=== heading directly before bullets ===");
  const d = await bodyOf("# Only A Heading\n\n- x\n- y");
  show(d);
  P("no blank between heading and its bullet list:", (() => {
    const h = d.findIndex(p => p.kind === "HEADING");
    return d[h + 1] && d[h + 1].kind === "BULLET";
  })());

  console.log("");
  console.log("=== table followed by prose ===");
  const e = await bodyOf("| H | V |\n| --- | --- |\n| a | 1 |\n\nAfter the table.");
  show(e);
  const te = e.findIndex(p => p.kind === "TABLE");
  P("blank after table:", e[te + 1] && e[te + 1].kind === "EMPTY");

  console.log("");
  console.log("=== trailing block ===");
  const f = await bodyOf("Just one block.");
  show(f);
  P("no trailing empty at the end:", f[f.length - 1].kind !== "EMPTY");

  console.log("");
  console.log("=== pptx / xlsx untouched ===");
  const ps = sb.parseSpec(JSON.stringify({ format: "pptx", title: "D", slides: [{ title: "S", bullets: ["a"] }] }));
  P("pptx spec parses:", ps.slides.length === 1 && ps.slides[0].bullets.length === 1);
  const xs = sb.parseSpec(JSON.stringify({ format: "xlsx", title: "D", rows: [["h"], ["1"]] }));
  P("xlsx spec parses:", xs.rows.length === 2);
})().catch(e => console.log("ERROR:", e.message));
