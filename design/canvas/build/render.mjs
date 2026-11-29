// Renders .dc.html boards headless at their real size and checks them.
//
//   node design/canvas/build/render.mjs <boardsDir> <outDir> [--boards A,B] [--combos all|default]
//
// For every board and every tweak combination it: sets the props through the runtime
// (window.__dcSetProps), waits for fonts, screenshots, and runs checks:
//   - unresolved {{ placeholders }} (runtime warnings and literal braces in text)
//   - scroll regions that overflow by less than 80px (should be tightened) or clip content
//   - text contrast below WCAG AA (4.5:1, 3:1 for large text) against the painted background
//   - touch targets below 48dp (phone: 48 px; watch boards are 2 px per dp: 96 px)
//   - links to boards that don't exist
// Writes <outDir>/report.json and PNGs <outDir>/<Board>__<combo>.png.
// support.js is served from this folder; the boards reference ./support.js like the canvas host.
import { createServer } from "node:http";
import { readFileSync, existsSync, mkdirSync, writeFileSync, readdirSync } from "node:fs";
import { join, extname, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { createRequire } from "node:module";

const here = dirname(fileURLToPath(import.meta.url));
const require = createRequire(import.meta.url);
const { chromium } = require(process.env.PLAYWRIGHT_DIR ?? "playwright") // set PLAYWRIGHT_DIR to a node_modules/playwright folder, or `npm i playwright`;

const [dir, out, ...rest] = process.argv.slice(2);
const opt = Object.fromEntries(rest.map((a, i) => (a.startsWith("--") ? [a.slice(2), rest[i + 1]] : null)).filter(Boolean));
mkdirSync(out, { recursive: true });

const files = readdirSync(dir).filter((f) => f.endsWith(".dc.html"));
const only = opt.boards ? new Set(opt.boards.split(",")) : null;
const boards = files.map((f) => f.replace(/\.dc\.html$/, "")).filter((b) => !only || only.has(b));

const MIME = { ".html": "text/html", ".js": "text/javascript", ".json": "application/json", ".css": "text/css" };
const srv = createServer((req, res) => {
  const p = decodeURIComponent(req.url.split("?")[0]);
  const file = p === "/support.js" ? join(here, "support.js") : join(dir, p);
  if (!existsSync(file)) { res.writeHead(404); return res.end(); }
  res.writeHead(200, { "content-type": MIME[extname(file)] ?? "application/octet-stream" });
  res.end(readFileSync(file));
});
await new Promise((r) => srv.listen(0, "127.0.0.1", r));
const port = srv.address().port;

function propsMeta(name) {
  const src = readFileSync(join(dir, name + ".dc.html"), "utf8");
  const m = src.match(/data-props='([^']*)'/);
  return m ? JSON.parse(m[1]) : {};
}

function combos(meta) {
  const keys = Object.keys(meta).filter((k) => !k.startsWith("$") && meta[k].editor === "enum");
  const all = keys.reduce((acc, k) => acc.flatMap((c) => meta[k].options.map((o) => ({ ...c, [k]: o }))), [{}]);
  if (opt.combos === "all") return all;
  // default: the defaults, then each option of each key varied alone (covers every value once)
  const def = Object.fromEntries(keys.map((k) => [k, meta[k].default ?? meta[k].options[0]]));
  const list = [def];
  for (const k of keys) for (const o of meta[k].options) if (o !== def[k]) list.push({ ...def, [k]: o });
  return list;
}

// Playwright's own Chromium if it is installed, else the system Google Chrome (no browser download needed).
const browser = await chromium.launch(process.env.PW_CHANNEL ? { channel: process.env.PW_CHANNEL } : {})
  .catch(() => chromium.launch({ channel: "chrome" }));
const report = [];
for (const b of boards) {
  const meta = propsMeta(b);
  const size = meta.$preview ?? { width: 390, height: 844 };
  const isWeb = size.width >= 1000 && !b.startsWith("A");
  const page = await browser.newPage({ viewport: { width: size.width, height: size.height }, deviceScaleFactor: 1 });
  let warns = [];
  page.on("console", (m) => { if (/never resolved|not an array|FAILED|Error/.test(m.text())) warns.push(m.text().slice(0, 200)); });
  page.on("pageerror", (e) => warns.push("pageerror: " + String(e).slice(0, 200)));
  for (let attempt = 0; attempt < 3; attempt++) {
    const loaded = await page.goto(`http://127.0.0.1:${port}/${b}.dc.html`, { waitUntil: "domcontentloaded", timeout: 60000 }).then(() => true).catch(() => false);
    if (!loaded) continue;
    const ok = await page.waitForFunction(() => typeof window.__dcSetProps === "function" && document.querySelector("#dc-root")?.childElementCount > 0, null, { timeout: 20000 }).then(() => true).catch(() => false);
    if (ok) break;
  }
  await page.evaluate(() => document.fonts.ready).catch(() => {});
  for (const c of combos(meta)) {
    warns = [];
    await page.evaluate(([n, p]) => window.__dcSetProps(n, p), [b, c]);
    const composite = await page.evaluate(() => !!document.querySelector(".cmp"));
    await page.waitForTimeout(composite ? 900 : 120);
    await page.evaluate(() => document.fonts.ready);
    await page.waitForTimeout(composite ? 400 : 60);
    await page.evaluate(() => document.fonts.ready);
    const checks = await page.evaluate(({ minTap }) => {
      const parse = (s) => { const c = s.match(/color\(srgb ([\d.e-]+) ([\d.e-]+) ([\d.e-]+)(?: \/ ([\d.]+))?\)/); if (c) return { r: +c[1] * 255, g: +c[2] * 255, b: +c[3] * 255, a: c[4] ? +c[4] : 1 }; const m = s.match(/rgba?\(([^)]+)\)/); if (!m) return null; const p = m[1].split(/[ ,/]+/).filter(Boolean).map(Number); return { r: p[0], g: p[1], b: p[2], a: p.length > 3 ? p[3] : 1 }; };
      const lum = ({ r, g, b }) => { const f = (c) => { c /= 255; return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4; }; return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b); };
      const ratio = (a, b) => { const x = lum(a), y = lum(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); };
      const bgOf = (el) => { const stack = []; for (let e = el; e; e = e.parentElement) { const c = parse(getComputedStyle(e).backgroundColor); if (c && c.a > 0) { stack.push(c); if (c.a >= 0.99) break; } } let out = { r: 255, g: 255, b: 255 }; for (const c of stack.reverse()) out = { r: c.r * c.a + out.r * (1 - c.a), g: c.g * c.a + out.g * (1 - c.a), b: c.b * c.a + out.b * (1 - c.a) }; return out; };
      const root = document.querySelector("#dc-root");
      const issues = [];
      // literal braces left in visible text
      if (/\{\{/.test(root.innerText)) issues.push({ kind: "placeholder", detail: "literal {{ in text" });
      // contrast
      const seen = new Set();
      for (const el of root.querySelectorAll("*")) {
        const own = [...el.childNodes].some((n) => n.nodeType === 3 && n.textContent.trim());
        if (!own) continue;
        const cs = getComputedStyle(el);
        if (cs.visibility === "hidden" || +cs.opacity === 0 || el.closest("[aria-hidden=true]") || el.closest("[data-skip-contrast]")) continue;
        const r = el.getBoundingClientRect(); if (r.width === 0 || r.height === 0) continue;
        const fg = parse(cs.color); if (!fg) continue;
        let op = 1; for (let e = el; e; e = e.parentElement) op *= +getComputedStyle(e).opacity;
        if (op < 0.99) continue; // disabled controls are exempt from 1.4.3
        const bg = bgOf(el); const fgb = { r: fg.r * fg.a + bg.r * (1 - fg.a), g: fg.g * fg.a + bg.g * (1 - fg.a), b: fg.b * fg.a + bg.b * (1 - fg.a) };
        const size = parseFloat(cs.fontSize); const bold = +cs.fontWeight >= 600;
        const need = size >= 24 || (bold && size >= 18.66) ? 3 : 4.5;
        const v = ratio(fgb, bg);
        const key = el.textContent.trim().slice(0, 30);
        if (v < need && !seen.has(key)) { seen.add(key); issues.push({ kind: "contrast", detail: `${v.toFixed(2)}:1 < ${need} "${key}"` }); }
      }
      // scroll regions
      for (const el of root.querySelectorAll("[data-scroll]")) {
        const over = el.scrollHeight - el.clientHeight;
        if (over > 0 && over < 80) issues.push({ kind: "overflow", detail: `${el.dataset.scroll} overflows by ${over}px` });
      }
      // horizontal overflow anywhere
      for (const el of root.querySelectorAll("[data-row], [data-frame]")) {
        if (el.scrollWidth - el.clientWidth > 1) issues.push({ kind: "hoverflow", detail: `${el.dataset.row || el.dataset.frame} wider by ${el.scrollWidth - el.clientWidth}px` });
      }
      // touch targets
      for (const el of root.querySelectorAll("a, button, [role=button], [role=tab], [role=switch], input, textarea, label[data-tap]")) {
        if (el.closest("[data-no-tap]") || el.hasAttribute("data-no-tap")) continue;
        const r = el.getBoundingClientRect(); if (r.width === 0) continue;
        const need = el.closest(".wear") ? 96 : 48; if (r.height < need - 0.5 || r.width < need - 0.5) issues.push({ kind: "tap", detail: `${Math.round(r.width)}x${Math.round(r.height)} "${(el.textContent || el.getAttribute("aria-label") || el.tagName).trim().slice(0, 24)}"` });
      }
      const links = [...root.querySelectorAll("a[href]")].map((a) => a.getAttribute("href"));
      return { issues, links };
    }, { minTap: isWeb ? 24 : 48 });
    for (const l of checks.links) {
      if (l.startsWith("http") || l.startsWith("#") || l.startsWith("mailto:")) continue;
      if (!existsSync(join(dir, l))) checks.issues.push({ kind: "deadlink", detail: l });
    }
    for (const w of warns) checks.issues.push({ kind: "runtime", detail: w });
    const tag = Object.values(c).join("-") || "default";
    const png = join(out, `${b}__${tag}.png`);
    await page.screenshot({ path: png, timeout: 120000 }).catch((e) => checks.issues.push({ kind: "screenshot", detail: String(e).slice(0, 120) }));
    report.push({ board: b, combo: c, png, issues: checks.issues });
  }
  await page.close();
  process.stderr.write(`rendered ${b}\n`);
}
await browser.close();
srv.close();
writeFileSync(join(out, "report.json"), JSON.stringify(report, null, 1));
const bad = report.filter((r) => r.issues.length);
console.log(`${report.length} renders, ${bad.length} with issues`);
const byKind = {};
for (const r of bad) for (const i of r.issues) (byKind[i.kind] ??= new Set()).add(`${r.board} [${Object.values(r.combo).join(' ')}]: ${i.detail}`);
for (const [k, s] of Object.entries(byKind)) { console.log(`\n[${k}] ${s.size}`); [...s].slice(0, 40).forEach((x) => console.log("  " + x)); }
