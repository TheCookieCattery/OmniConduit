// throwaway probe: does prose ever get a bullet, and is the blank line still there?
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

async function rows(md) {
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
    out2.push({
      kind: txt.trim() === "" ? "EMPTY" : (head ? "HEADING" : (bul ? "BULLET" : "PROSE")),
      text: txt
    });
  }
  return out2;
}

const P = (n, c) => console.log(n.padEnd(56), c);
const show = ps => console.log("  " + ps.map(p => p.kind === "EMPTY" ? "·" : (p.kind === "TABLE" ? "[TBL]" : (p.kind === "BULLET" ? "*" : "") + p.text)).join("  "));

(async () => {
  console.log("=== prose blocks: no bullet, blank between ===");
  const a = await rows("First prose block.\n\nSecond prose block.");
  show(a);
  const prose = a.filter(p => p.kind === "PROSE");
  P("both prose lines are PROSE (no bullet):", prose.length === 2);
  P("no prose carries a bullet:", !a.some(p => p.kind === "BULLET" && p.text.startsWith("First")));
  const i = a.findIndex(p => p.text === "First prose block.");
  P("blank line between prose blocks:", a[i + 1] && a[i + 1].kind === "EMPTY");

  console.log("");
  console.log("=== bullets stay bullets ===");
  const b = await rows("- one\n- two\n- three");
  show(b);
  P("three bullets:", b.filter(p => p.kind === "BULLET").length === 3);
  P("no blank between bullets:", !b.some((p, k) => p.kind === "EMPTY" && b[k + 1] && b[k + 1].kind === "BULLET"));
  P("nothing became prose:", !b.some(p => p.kind === "PROSE"));

  console.log("");
  console.log("=== mixed: heading, prose, list, prose, table ===");
  const c = await rows("# Head\n\nProse one.\n\n- b1\n- b2\n\nProse two.\n\n| H | V |\n| --- | --- |\n| a | 1 |");
  show(c);
  const hs = c.findIndex(p => p.kind === "HEADING");
  P("blank after heading:", c[hs + 1] && c[hs + 1].kind === "EMPTY");
  const p1 = c.findIndex(p => p.text === "Prose one.");
  P("blank after prose one:", c[p1 + 1] && c[p1 + 1].kind === "EMPTY");
  P("prose one has no bullet:", c[p1].kind === "PROSE");
  const p2 = c.findIndex(p => p.text === "Prose two.");
  P("prose two has no bullet:", p2 >= 0 && c[p2].kind === "PROSE");
  P("blank after the list (before prose two):", c[p2 - 1] && c[p2 - 1].kind === "EMPTY");
  const bi = c.map((p, k) => p.kind === "BULLET" ? k : -1).filter(k => k >= 0);
  P("bullets adjacent, no blank between:", bi.length === 2 && bi[1] === bi[0] + 1);
  const ti = c.findIndex(p => p.kind === "TABLE");
  P("blank after prose two (before table):", c[ti - 1] && c[ti - 1].kind === "EMPTY");
  P("table order kept:", ti > p2);

  console.log("");
  console.log("=== a dash in prose is not a bullet ===");
  const d = await rows("The plan - as agreed - is final.");
  show(d);
  P("stays prose:", d.some(p => p.text === "The plan - as agreed - is final." && p.kind === "PROSE"));
  P("no bullet created:", !d.some(p => p.kind === "BULLET"));

  console.log("");
  console.log("=== numbered list stays a bullet list ===");
  const e = await rows("1. first\n2. second");
  show(e);
  P("numbered items are bullets:", e.filter(p => p.kind === "BULLET").length === 2);

  console.log("");
  console.log("=== pptx / xlsx untouched ===");
  const ps = sb.parseSpec(JSON.stringify({ format: "pptx", title: "D", slides: [{ title: "S", bullets: ["a"] }] }));
  P("pptx parses:", ps.slides.length === 1 && ps.slides[0].bullets.length === 1);
  const xs = sb.parseSpec(JSON.stringify({ format: "xlsx", title: "D", rows: [["h"], ["1"]] }));
  P("xlsx parses:", xs.rows.length === 2);
})().catch(e => console.log("ERROR:", e.message));
