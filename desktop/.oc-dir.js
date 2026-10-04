// throwaway probe: the format-scoped direction dropdown and prompts
const fs = require("fs");
const t = fs.readFileSync("officedoc.html", "utf8");
const js = /<script>([\s\S]*?)<\/script>/.exec(t)[1];
const grab = (a, b) => js.slice(js.indexOf(a), js.indexOf(b));

// Minimal DOM so composeFillDirections can run for real.
function makeSelect() {
  return {
    _opts: [], value: "",
    set innerHTML(v) { this._opts = []; },
    get innerHTML() { return ""; },
    appendChild(o) { this._opts.push(o); if (!this.value) this.value = o.value; },
    get options() { return this._opts; }
  };
}
const sel = makeSelect();
const els = { composeDirection: sel };
global.document = { createElement: () => ({ value: "", textContent: "" }) };
global.composeEl = (id) => els[id] || null;

const src = grab("/* The shape call one must return, per format.", "/* The ids and captions call one is allowed to see.");
eval(src);

const P = (n, c) => console.log(n.padEnd(56), c);
const labels = () => sel.options.map(o => o.textContent).join(", ");
const ids = () => sel.options.map(o => o.value).join(", ");

console.log("=== dropdown per format ===");
for (const f of ["pptx", "xlsx", "docx"]) {
  composeFillDirections(f);
  console.log("  " + f.padEnd(5) + " -> " + labels());
  console.log("        ids: " + ids() + " | selected: " + sel.value);
}
P("pptx offers six:", (composeFillDirections("pptx"), sel.options.length === 6));
P("xlsx offers Sheets + One list:", (composeFillDirections("xlsx"), labels() === "Sheets, One list"));
P("docx offers Keep, Brief, Record:", (composeFillDirections("docx"), labels() === "Keep, Brief, Record"));
P("xlsx picks first (sheets):", (composeFillDirections("xlsx"), sel.value === "sheets"));
P("docx picks first (keep):", (composeFillDirections("docx"), sel.value === "keep"));
P("pptx picks first (straight):", (composeFillDirections("pptx"), sel.value === "straight"));

console.log("");
console.log("=== pptx directions unchanged, no totals ===");
const pptxIds = composeDirectionsFor("pptx").map(d => d.id);
console.log("  " + pptxIds.join(", "));
P("still the six:", pptxIds.join(",") === "straight,teach,choose,make-the-case,update,short");
P("no totals anywhere:", !JSON.stringify(COMPOSE_DIRECTIONS).toLowerCase().includes("total"));

console.log("");
console.log("=== xlsx directions ===");
composeDirectionsFor("xlsx").forEach(d => console.log("  " + d.label + ": " + d.text));
P("Sheets says one tab per table:", composeDirectionsFor("xlsx")[0].text.includes("one tab per table"));
P("Sheets says tab name is the subject:", composeDirectionsFor("xlsx")[0].text.includes("tab name is the subject"));
P("Sheets forbids merging:", composeDirectionsFor("xlsx")[0].text.includes("Do not merge unrelated tables"));
P("One list says records on one sheet:", composeDirectionsFor("xlsx")[1].text.includes("one sheet"));
P("One list says columns repeat:", composeDirectionsFor("xlsx")[1].text.includes("fields that repeat"));
P("One list says remark is not a column:", composeDirectionsFor("xlsx")[1].text.includes("one-off remark is not a column"));

console.log("");
console.log("=== docx directions ===");
composeDirectionsFor("docx").forEach(d => console.log("  " + d.label + ": " + d.text));
P("Keep: in order as sections:", composeDirectionsFor("docx")[0].text.includes("in order, as sections"));
P("Brief: decision first:", composeDirectionsFor("docx")[1].text.includes("decision or the result first"));
P("Brief: not a slide outline:", /not a slide outline/i.test(composeDirectionsFor("docx")[1].text));
P("Record: headings, bullets, table:", composeDirectionsFor("docx")[2].text.includes("headings, then bullets, then a table"));

console.log("");
console.log("=== call one contracts ===");
const s1 = composeSystemOne("straight", "pptx");
P("same contract, transcript only:", s1.includes("Use only the transcript."));
P("instruction wins:", s1.includes("The instruction wins"));
P("JSON only:", s1.includes("Return JSON only, no markdown."));
P("no layout ban:", !s1.includes("six bullets") && !s1.includes("slide cap"));

const sx = composeSystemOne("sheets", "xlsx");
console.log("");
console.log("xlsx system prompt (tail):");
console.log("  " + sx.slice(sx.indexOf("Required shape")));
P("xlsx returns sheets+rows shape:", sx.includes('"sheets":[{"name":"Tab name"'));
P("xlsx: no chart:", sx.includes("No chart."));
P("xlsx: no formula unless asked:", sx.includes("Do not add formulas unless the instruction asks"));
P("xlsx: direction line used:", sx.includes("one tab per table already in the transcript"));
P("xlsx: no image slots:", sx.includes("Images are only used for pptx."));

const sd = composeSystemOne("record", "docx");
console.log("");
console.log("docx system prompt (tail):");
console.log("  " + sd.slice(sd.indexOf("Required shape")));
P("docx returns paragraphs+headings:", sd.includes('"heading":"","paragraphs":["text"],"bullets":["line"]'));
P("docx: no chart:", sd.includes("No chart."));
P("docx: table only when rows existed:", sd.includes("only where the transcript already had rows"));
P("docx: direction line used:", sd.includes("headings, then bullets, then a table"));

console.log("");
console.log("=== unknown direction falls back to the format's first ===");
P("unknown xlsx id -> Sheets text:", composeDirectionText("xlsx", "nope") === composeDirectionsFor("xlsx")[0].text);
P("unknown format -> pptx list:", composeDirectionsFor("bogus").length === 6);
