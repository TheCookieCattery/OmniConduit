// throwaway probe: docx section order, bullet vs prose, bold stars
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

const P = (n, c) => console.log(n.padEnd(56), c);

const md = [
  "# Section One",
  "",
  "A prose line in section one.",
  "",
  "- bullet one",
  "- **bullet two bold**",
  "",
  "| Factor | Detail |",
  "| --- | --- |",
  "| **Weather** | Dry spring |",
  "",
  "# Section Two",
  "",
  "Prose in section two.",
  "",
  "| Name | Value |",
  "| --- | --- |",
  "| Alpha | 1 |",
  "",
  "- tail bullet"
].join("\n");

console.log("=== parser: blocks in source order ===");
const spec = sb.markdownToDocxSpec(md, "Doc");
spec.blocks.forEach((b, i) => {
  const label = b.kind === "table" ? "TABLE " + JSON.stringify(b.item.headers) : b.kind + " " + JSON.stringify(b.item.text);
  console.log("  [" + i + "] " + label);
});
const kinds = spec.blocks.map(b => b.kind);
P("blocks sequence matches source:", JSON.stringify(kinds) ===
  JSON.stringify(["heading","paragraph","bullet","bullet","table","heading","paragraph","table","bullet"]));
P("table 1 sits right after section one's bullets:", kinds[4] === "table");
P("table 2 sits under section two's heading:", kinds[6] === "heading" && kinds[7] === "table");
P("tables NOT collected at the end:", kinds[kinds.length - 1] !== "table");

console.log("");
console.log("=== bold stars ===");
const bi = spec.blocks.findIndex(b => b.kind === "bullet" && b.item.bold);
P("** run marked bold:", bi >= 0 && spec.blocks[bi].item.bold === true);
P("stars stripped from the text:", spec.blocks[bi].item.text === "bullet two bold");
const cell = spec.blocks[4].item.rows[0][0];
const c2 = sb.stripMarkdownEmphasis(cell);
P("cell ** strips and marks bold:", c2.text === "Weather" && c2.bold === true);
P("single * also works:", sb.stripMarkdownEmphasis("*hi*").text === "hi" && sb.stripMarkdownEmphasis("*hi*").bold === true);
P("plain text untouched:", sb.stripMarkdownEmphasis("plain").text === "plain" && sb.stripMarkdownEmphasis("plain").bold === false);

console.log("");
console.log("=== bullet vs prose ===");
const bulletKinds = spec.blocks.filter(b => b.kind === "bullet").length;
console.log("bullets:", bulletKinds, "| paragraphs:", spec.blocks.filter(b => b.kind === "paragraph").length);
P("prose lines are not bullets:", spec.blocks.filter(b => b.kind === "paragraph").every(b => !b.item.bullet));
P("bullet lines are bullets:", spec.blocks.filter(b => b.kind === "bullet").every(b => b.item.bullet === true));
const emDash = sb.markdownToDocxSpec("The plan - as agreed - is final.", "T");
P("prose with dashes stays prose:", emDash.blocks.length === 1 && emDash.blocks[0].kind === "paragraph");

console.log("");
console.log("=== rendered document order ===");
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
  // Walk the body in document order, recording text runs and table starts.
  const seq = [];
  const re = /<w:tbl>|<w:t[^>]*>([^<]*)<\/w:t>|<w:numPr>/g;
  let m;
  while ((m = re.exec(doc)) !== null) {
    if (m[0] === "<w:tbl>") seq.push("[TABLE]");
    else if (m[0] === "<w:numPr>") seq.push("[bullet]");
    else seq.push(m[1]);
  }
  console.log("  " + seq.join(" | "));
  const texts = seq.filter(x => x !== "[TABLE]" && x !== "[bullet]");
  const tables = seq.filter(x => x === "[TABLE]").length;
  P("two tables written:", tables === 2);
  P("no stars anywhere:", !texts.some(x => x.includes("*")));
  P("bold text kept as text:", texts.includes("bullet two bold") && texts.includes("Weather"));
  console.log("");
  const t1 = seq.indexOf("[TABLE]");
  const headingTwo = seq.indexOf("Section Two");
  P("table 1 comes before Section Two:", t1 >= 0 && headingTwo > t1);
  P("table 2 comes after Section Two:", seq.lastIndexOf("[TABLE]") > headingTwo);
  P("bullet appears as a list item:", seq.filter(x => x === "[bullet]").length >= 3);
  P("prose line has no bullet before it:", (() => {
    const i = seq.indexOf("A prose line in section one.");
    return i >= 0 && seq[i - 1] !== "[bullet]";
  })());
}).catch(e => console.log("ERROR:", e.message));
