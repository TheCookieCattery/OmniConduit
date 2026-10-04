// throwaway probe: xlsx row 1 = headers, and docx pipe table -> real table
const fs = require("fs");
const vm = require("vm");
const zlib = require("zlib");

const sb = { console, setTimeout, clearTimeout, Promise, Date, Math, JSON, Object, Array,
  String, Number, Boolean, Error, Uint8Array, ArrayBuffer, Buffer, TextEncoder, TextDecoder,
  atob: b => Buffer.from(b, "base64").toString("binary"),
  btoa: s => Buffer.from(s, "binary").toString("base64"),
  navigator: { userAgent: "node" }, location: { href: "http://localhost/" } };
sb.window = sb; sb.self = sb; sb.global = sb;
sb.document = { getElementById: () => null, querySelector: () => null, querySelectorAll: () => [],
  createElement: () => ({ style: {}, setAttribute() {}, appendChild() {} }), body: { appendChild() {} } };
vm.createContext(sb);

for (const f of ["xlsx.full.min.js", "index.umd.js"]) {
  vm.runInContext(fs.readFileSync(f, "utf8"), sb, { filename: f });
}
console.log("XLSX:", typeof sb.XLSX, "| docx:", typeof sb.docx);

const t = fs.readFileSync("officedoc.html", "utf8");
const js = /<script>([\s\S]*?)<\/script>/.exec(t)[1];
const g = (a, b) => js.slice(js.indexOf(a), js.indexOf(b));

vm.runInContext("var XLSX_MIME='application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'; var DOCX_MIME='application/x'; var Blob=function(p,o){this.parts=p;this.type=o&&o.type;};", sb);
vm.runInContext(g("function stripFence(", "/* Compose bands, in inches"), sb, { filename: "a" });
vm.runInContext(g("/* Compose bands, in inches", "function parseSpec("), sb, { filename: "b" });
vm.runInContext(g("function asText(", '/* "Bold:" / "Bold'), sb, { filename: "c" });
vm.runInContext(g("function parseSpec(", "function callModel("), sb, { filename: "d" });
vm.runInContext(g("function renderXlsx(", "var MIME_FOR"), sb, { filename: "e" });
console.log("renderXlsx:", typeof sb.renderXlsx, "| renderDocx:", typeof sb.renderDocx, "| splitPipeTable:", typeof sb.splitPipeTable);

// ---------- xlsx ----------
console.log("\n=== xlsx: row 1 = headers, row 2 = first fact ===");
const xspec = sb.parseSpec(JSON.stringify({
  format: "xlsx",
  title: "Costs",
  sheets: [
    { name: "Prices", headers: ["Tea", "Cost"], rows: [["Assam", "120"], ["Darjeeling", "180"]] },
    { name: "Factors", headers: ["Factor", "Detail"], rows: [["Weather", "Dry spring"]] }
  ]
}));
console.log("sheets parsed:", xspec.sheets.length);
xspec.sheets.forEach(s => console.log("  " + s.name + " headers=" + JSON.stringify(s.headers) + " rows=" + s.rows.length));

Promise.resolve(sb.renderXlsx(xspec)).then(function(out){
  const buf = Buffer.from(out.blob.parts[0]);
  console.log("xlsx bytes:", buf.length, "| zip:", buf[0] === 0x50 && buf[1] === 0x4b);
  const wb = sb.XLSX.read(buf, { type: "buffer" });
  console.log("sheet names:", JSON.stringify(wb.SheetNames));
  wb.SheetNames.forEach(function(n){
    const rows = sb.XLSX.utils.sheet_to_json(wb.Sheets[n], { header: 1, blankrows: false });
    console.log("  [" + n + "]");
    rows.forEach((r, i) => console.log("     row" + (i + 1) + ": " + JSON.stringify(r)));
  });
  const r1 = sb.XLSX.utils.sheet_to_json(wb.Sheets[wb.SheetNames[0]], { header: 1, blankrows: false });
  console.log("");
  console.log("row 1 is column names:", JSON.stringify(r1[0]) === '["Tea","Cost"]');
  console.log("row 2 is the first fact:", JSON.stringify(r1[1]) === '["Assam","120"]');
  const r2 = sb.XLSX.utils.sheet_to_json(wb.Sheets["Factors"], { header: 1, blankrows: false });
  console.log("key-value sheet is Factor/Detail:", JSON.stringify(r2[0]) === '["Factor","Detail"]');
});

// ---------- docx pipe table ----------
console.log("\n=== docx: pipe block becomes a real table ===");
const pipe = "| Factor | Detail |\n| --- | --- |\n| Weather | Dry spring |\n| Price | Up 4% |";
console.log("splitPipeTable:", JSON.stringify(sb.splitPipeTable(pipe)));
const sp = sb.splitPipeTable(pipe);
console.log("headers:", JSON.stringify(sp.headers), "rows:", JSON.stringify(sp.rows));
console.log("no separator row kept:", !JSON.stringify(sp.rows).includes("---"));

const dspec = sb.parseSpec(JSON.stringify({
  format: "docx", title: "Notes",
  paragraphs: ["Plain intro paragraph.", pipe],
  table: { title: "Real table", headers: ["A", "B"], rows: [["1", "2"]] }
}));
console.log("paragraphs parsed:", dspec.paragraphs.length, "| table:", !!dspec.table);

// docx's Packer defaults to a browser blob; force nodebuffer for the probe.
sb.docx.Packer.toBlob = function(doc){
  return sb.docx.Packer.toBuffer(doc);
};
Promise.resolve(sb.renderDocx(dspec)).then(function(out){
  return out.blob.arrayBuffer ? out.blob.arrayBuffer().then(b => Buffer.from(b)) : Buffer.from(out.blob);
}).then(function(buf){
  console.log("docx bytes:", buf.length, "| zip:", buf[0] === 0x50 && buf[1] === 0x4b);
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
  const tables = (doc.match(/<w:tbl>/g) || []).length;
  const texts = [...doc.matchAll(/<w:t[^>]*>([^<]*)<\/w:t>/g)].map(x => x[1]);
  console.log("Word tables in document:", tables, "(expect 2: pipe block + table object)");
  console.log("document texts:", JSON.stringify(texts));
  console.log("");
  console.log("no pipe left in the document:", !texts.some(x => x.includes("|")));
  console.log("pipe cells present as real cells:", texts.includes("Weather") && texts.includes("Dry spring"));
  console.log("table object also real:", texts.includes("A") && texts.includes("1"));
}).catch(e => console.log("ERROR:", e.message));
