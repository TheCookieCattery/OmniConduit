// throwaway probe: docx markdown -> Word table; pptx/xlsx unchanged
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
vm.runInContext(g("function composeShapeOne(", "function composeImageOne("), sb, { filename: "f" });
vm.runInContext(g("function composeSystemOne(", "/* The ids and captions call one is allowed to see."), sb, { filename: "g" });

const P = (n, c) => console.log(n.padEnd(58), c);

const md = [
  "# Findings",
  "",
  "The team reviewed the numbers.",
  "",
  "## Costs",
  "",
  "| Factor | Detail |",
  "| --- | --- |",
  "| Weather | Dry spring |",
  "| Price | Up 4% |",
  "",
  "- first bullet",
  "- second bullet",
  "",
  "Closing paragraph."
].join("\n");

console.log("=== markdown -> docx spec ===");
const spec = sb.markdownToDocxSpec(md, "Notes");
console.log("title:", JSON.stringify(spec.title));
spec.paragraphs.forEach((p, i) => console.log("  [" + i + "] heading=" + !!p.heading + " bullet=" + !!p.bullet + " " + JSON.stringify(p.text)));
console.log("  table headers:", JSON.stringify(spec.table && spec.table.headers));
console.log("  table rows:", JSON.stringify(spec.table && spec.table.rows));
P("headings detected:", spec.paragraphs.filter(p => p.heading).length === 2);
P("bullets detected:", spec.paragraphs.filter(p => p.bullet).length === 2);
P("table parsed:", !!spec.table && JSON.stringify(spec.table.headers) === '["Factor","Detail"]');
P("separator skipped:", JSON.stringify(spec.table.rows) === '[["Weather","Dry spring"],["Price","Up 4%"]]');
P("no pipe in any paragraph:", !spec.paragraphs.some(p => String(p.text).includes("|")));

console.log("");
console.log("=== edge cases ===");
const noSep = sb.markdownToDocxSpec("| A | B |\n| 1 | 2 |", "T");
P("pipe block without separator still a table:", !!noSep.table && noSep.table.rows.length === 1);
const prose = sb.markdownToDocxSpec("He said the cost | revenue split was unclear.", "T");
P("single prose line with a pipe stays prose:", !prose.table && prose.paragraphs.length === 1);
const pipeJson = sb.markdownToDocxSpec("Intro.\n\n| H1 | H2 |\n| --- | --- |\n| a | b |\n\nEnd.", "T");
P("JSON-style paragraph pipe also splits:", !!pipeJson.table && pipeJson.paragraphs.length === 2);

// The old JSON path must still work: a paragraph carrying a pipe block.
const jsonSpec = sb.parseSpec(JSON.stringify({
  format: "docx", title: "Legacy",
  paragraphs: ["Intro.", "| Factor | Detail |\n| --- | --- |\n| Weather | Dry spring |"]
}));
P("legacy JSON pipe paragraph splits at render:", !!sb.splitPipeTable(jsonSpec.paragraphs[1].text));

console.log("");
console.log("=== prompts ===");
const sd = sb.composeSystemOne("keep", "docx");
P("docx asks for markdown:", sd.includes("Return markdown, not JSON."));
P("docx has no JSON shape line:", !sd.includes("Required shape:"));
P("docx no 'Return JSON only':", !sd.includes("Return JSON only"));
P("docx describes the pipe block:", sd.includes("header line, a separator line of dashes"));
const sp = sb.composeSystemOne("straight", "pptx");
P("pptx still asks for the JSON shape:", sp.includes("Required shape:") && sp.includes("Return JSON only"));
const sx = sb.composeSystemOne("sheets", "xlsx");
P("xlsx still asks for the JSON shape:", sx.includes("Required shape:") && sx.includes("Return JSON only"));
P("xlsx shape unchanged:", sx.includes('"sheets":[{"name":"Tab name"'));

// ---------- render the docx ----------
console.log("");
console.log("=== rendered docx ===");
Promise.resolve(sb.renderDocx(spec)).then(function (out) {
  return out.blob.arrayBuffer ? out.blob.arrayBuffer().then(b => Buffer.from(b)) : Buffer.from(out.blob);
}).then(function (buf) {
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
  const texts = [...doc.matchAll(/<w:t[^>]*>([^<]*)<\/w:t>/g)].map(x => x[1]);
  const tables = (doc.match(/<w:tbl>/g) || []).length;
  console.log("Word tables:", tables);
  console.log("texts:", JSON.stringify(texts));
  P("markdown table became a Word table:", tables === 1);
  P("header row present:", texts.includes("Factor") && texts.includes("Detail"));
  P("body rows present:", texts.includes("Weather") && texts.includes("Up 4%"));
  P("no pipe anywhere:", !texts.some(x => x.includes("|")));
  P("headings/paragraphs/bullets kept:", texts.includes("Findings") && texts.includes("Closing paragraph.") && texts.includes("first bullet"));

  // ---------- pptx / xlsx unchanged ----------
  console.log("");
  console.log("=== pptx and xlsx unaffected ===");
  const pspec = sb.parseSpec(JSON.stringify({ format: "pptx", title: "D", slides: [{ title: "S", bullets: ["a", "b"] }] }));
  P("pptx spec parses:", pspec.slides.length === 1 && pspec.slides[0].bullets.length === 2);
  const xspec = sb.parseSpec(JSON.stringify({ format: "xlsx", title: "D", sheets: [{ name: "T", headers: ["h"], rows: [["1"]] }] }));
  return Promise.resolve(sb.renderXlsx(xspec)).then(function (o) {
    const wb = sb.XLSX.read(Buffer.from(o.blob.parts[0]), { type: "buffer" });
    const cells = sb.XLSX.utils.sheet_to_json(wb.Sheets["T"], { header: 1, blankrows: false });
    console.log("xlsx cells:", JSON.stringify(cells));
    P("xlsx row1 = headers, row2 = fact:", JSON.stringify(cells) === '[["h"],["1"]]');
  });
}).catch(e => console.log("ERROR:", e.message));
