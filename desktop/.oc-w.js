// throwaway probe: column widths, docx section table, debug pipe -> Word table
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
sb.docx.Packer.toBlob = function(doc){ return sb.docx.Packer.toBuffer(doc); };

const t = fs.readFileSync("officedoc.html", "utf8");
const js = /<script>([\s\S]*?)<\/script>/.exec(t)[1];
const g = (a, b) => js.slice(js.indexOf(a), js.indexOf(b));
vm.runInContext("var XLSX_MIME='application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'; var Blob=function(p,o){this.parts=p;this.type=o&&o.type;};", sb);
vm.runInContext(g("function stripFence(", "/* Compose bands, in inches"), sb, { filename: "a" });
vm.runInContext(g("/* Compose bands, in inches", "function parseSpec("), sb, { filename: "b" });
vm.runInContext(g("function asText(", '/* "Bold:" / "Bold'), sb, { filename: "c" });
vm.runInContext(g("function parseSpec(", "function callModel("), sb, { filename: "d" });
vm.runInContext(g("/* Column widths from the longest cell", "var MIME_FOR"), sb, { filename: "e" });

const P = (n, c) => console.log(n.padEnd(56), c);

// ---------- Excel column widths ----------
console.log("=== Excel: column fits its longest cell ===");
console.log("caps: min=" + sb.XLSX_MIN_W + " max=" + sb.XLSX_MAX_W);
const fits = sb.fitColumns([["Tea", "Cost"], ["Darjeeling first flush", "120"]]);
console.log("cols:", JSON.stringify(fits));
P("col 0 fits 'Darjeeling first flush' (22+2):", fits[0].wch === 24);
P("col 1 fits 'Cost' (4+2=6 -> min 8):", fits[1].wch === 8);
const huge = sb.fitColumns([["A very long cell that would otherwise take the entire sheet width and then some more"]])[0].wch;
P("capped so one column cannot take the sheet:", huge === sb.XLSX_MAX_W);

// Read the sheet XML out of the produced workbook.
function sheetXmlOf(buf, sheetNameHint){
  let off = 0, xml = "";
  while (off < buf.length - 4 && buf.readUInt32LE(off) === 0x04034b50) {
    const method = buf.readUInt16LE(off + 8), cs = buf.readUInt32LE(off + 18);
    const nl = buf.readUInt16LE(off + 26), el = buf.readUInt16LE(off + 28);
    const name = buf.slice(off + 30, off + 30 + nl).toString("utf8");
    const ds = off + 30 + nl + el;
    let data = buf.slice(ds, ds + cs);
    if (method === 8) { try { data = zlib.inflateRawSync(data); } catch (e) {} }
    if (/^xl\/worksheets\/sheet1\.xml$/.test(name)) xml = data.toString("utf8");
    off = ds + cs;
  }
  return xml;
}

const xspec = sb.parseSpec(JSON.stringify({
  format: "xlsx", title: "Costs",
  sheets: [{ name: "Prices", headers: ["Tea", "Cost"], rows: [["Darjeeling first flush", "120"]] }]
}));
Promise.resolve(sb.renderXlsx(xspec)).then(function (out) {
  const buf = Buffer.from(out.blob.parts[0]);
  const wb = sb.XLSX.read(buf, { type: "buffer" });
  const cells = sb.XLSX.utils.sheet_to_json(wb.Sheets["Prices"], { header: 1, blankrows: false });
  console.log("cells:", JSON.stringify(cells));
  P("row1 = headers:", JSON.stringify(cells[0]) === '["Tea","Cost"]');
  P("row2 = first fact:", JSON.stringify(cells[1]) === '["Darjeeling first flush","120"]');
  const sx = sheetXmlOf(buf);
  const cols = (/<cols>[\s\S]*?<\/cols>/.exec(sx) || [""])[0];
  console.log("sheet <cols>:", cols);
  P("widths written with customWidth:", /customWidth="1"/.test(cols));
  P("one column cannot take the whole sheet:", !/width="(1[0-9]{2,}|[5-9][0-9])/.test(cols));
  P("both columns sized (not default):", (cols.match(/<col /g) || []).length === 2);

  // fallback single-sheet path
  const fspec = sb.parseSpec(JSON.stringify({ format: "xlsx", title: "T", rows: [["Alpha", "Beta"], ["a much longer value", "b"]] }));
  return Promise.resolve(sb.renderXlsx(fspec)).then(function (o2) {
    const b2 = Buffer.from(o2.blob.parts[0]);
    const sx2 = sheetXmlOf(b2);
    const cols2 = (/<cols>[\s\S]*?<\/cols>/.exec(sx2) || [""])[0];
    console.log("fallback <cols>:", cols2);
    P("fallback also fitted:", /customWidth="1"/.test(cols2) && (cols2.match(/<col /g) || []).length === 2);
  });
}).then(function () {

  // ---------- docx ----------
  console.log("");
  console.log("=== Word: section table + debug pipe block ===");
  const pipe = "| Factor | Detail |\n| --- | --- |\n| Weather | Dry spring |";
  const dspec = sb.parseSpec(JSON.stringify({
    format: "docx", title: "Notes",
    sections: [
      { heading: "Findings", paragraphs: ["Intro text."], bullets: ["first point"],
        table: { title: "", headers: ["Factor", "Detail"], rows: [["Weather", "Dry spring"]] } },
      { heading: "Debug", paragraphs: [pipe], bullets: [] }
    ]
  }));
  console.log("paragraphs:", dspec.paragraphs.length, "| table:", !!dspec.table, "| extraTables:", (dspec.extraTables || []).length);
  dspec.paragraphs.forEach((p, i) => console.log("  [" + i + "] heading=" + !!p.heading + " bullet=" + !!p.bullet + " " + JSON.stringify(String(p.text).slice(0, 40))));
  P("section table filled the table slot:", !!dspec.table && JSON.stringify(dspec.table.headers) === '["Factor","Detail"]');
  P("heading became a heading paragraph:", dspec.paragraphs.some(p => p.heading && p.text === "Findings"));
  P("section bullet kept as bullet:", dspec.paragraphs.some(p => p.bullet && p.text === "first point"));
  P("pipe paragraph still present pre-render:", dspec.paragraphs.some(p => String(p.text).includes("|")));

  return Promise.resolve(sb.renderDocx(dspec)).then(function (out) {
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
    const tables = (doc.match(/<w:tbl>/g) || []).length;
    const texts = [...doc.matchAll(/<w:t[^>]*>([^<]*)<\/w:t>/g)].map(x => x[1]);
    console.log("Word tables:", tables, "| texts:", JSON.stringify(texts));
    P("pipe block is a real Word table (>=2 tables):", tables >= 2);
    P("no pipe left anywhere:", !texts.some(x => x.includes("|")));
    P("pipe cells are real cells:", texts.includes("Factor") && texts.includes("Weather"));
    P("table header row included:", texts.includes("Factor") && texts.includes("Detail"));
  });
}).catch(e => console.log("ERROR:", e.message));
