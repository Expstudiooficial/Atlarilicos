// Makes Maker-guide.pdf from GUIDE.md, with fresh pictures of the program. Usage: node tests/guide.js [out.pdf]
const { chromium } = require('playwright'), fs = require('fs'), path = require('path');
const root = path.join(__dirname, '..'), out = process.argv[2] || path.join(root, 'Maker-guide.pdf');
const inline = t => t.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/\*\*(.+?)\*\*/g, '<b>$1</b>').replace(/\*(.+?)\*/g, '<i>$1</i>').replace(/`(.+?)`/g, '<kbd>$1</kbd>');
function page(md, pics) {
  const o = []; let list = '', table = false; const end = () => { if (list) o.push(`</${list}>`); if (table) o.push('</tbody></table>'); list = ''; table = false; };
  for (const l of md.split('\n')) {
    let m; if (m = l.match(/^(#+) (.*)/)) { end(); o.push(`<h${m[1].length}>${inline(m[2])}</h${m[1].length}>`); if (pics[m[2]]) o.push(`<figure>${pics[m[2]].map(([b, t]) => `<div><img src="data:image/png;base64,${b}"><figcaption>${t}</figcaption></div>`).join('')}</figure>`); }
    else if (m = l.match(/^(\d+\.|-) (.*)/)) { const k = m[1] === '-' ? 'ul' : 'ol'; if (list !== k) { end(); o.push(`<${k}>`); list = k; } o.push(`<li>${inline(m[2])}</li>`); }
    else if (l[0] === '|') { const c = l.slice(1, -1).split('|').map(x => inline(x.trim())); if (/^\|[-|]+\|$/.test(l)) continue; if (!table) { end(); table = true; o.push(`<table><thead><tr>${c.map(x => `<th>${x}</th>`).join('')}</tr></thead><tbody>`); } else o.push(`<tr>${c.map(x => `<td>${x}</td>`).join('')}</tr>`); }
    else if (l[0] === '>') { end(); o.push(`<aside>${inline(l.slice(2))}</aside>`); }
    else if (l.trim()) { end(); o.push(`<p>${inline(l)}</p>`); }
  }
  end(); return o.join('\n');
}
(async () => {
  await require('./serve.js')(8140); const url = 'http://127.0.0.1:8140/'; const b = await chromium.launch({ args: ['--use-angle=swiftshader', '--enable-unsafe-swiftshader'] }); const p = await b.newPage({ viewport: { width: 1180, height: 760 }, deviceScaleFactor: 1.5 }); p.setDefaultTimeout(30000);
  const nap = ms => p.waitForTimeout(ms), pic = async () => (await p.screenshot()).toString('base64');
  await p.goto(url); await p.waitForSelector('[data-ready]'); await nap(500); const home = await pic();
  await p.locator('.grid .tile').first().click(); await nap(2500); const idea = await pic(); await p.locator('.foot .go').last().click(); await p.waitForFunction(() => maker.S.cost); await nap(1500); const print = await pic();
  await p.goto(url); await p.waitForSelector('[data-ready]'); await p.locator('.grid .tile').nth(4).click(); await nap(2500); await p.getByText('Change more').click(); await nap(1500); const edit = await pic();
  const html = page(fs.readFileSync(path.join(root, 'GUIDE.md'), 'utf8'), { 'Your first print in 10 minutes': [[home, 'Choose an idea'], [idea, 'Type a name'], [print, 'Look at the time and price, then print']], 'Make your own': [[edit, 'Everything can be changed later']] });
  const doc = await b.newPage(); await doc.setContent(`<!doctype html><html lang="en"><meta charset="utf-8"><title>Maker guide</title><style>
    @page { size: A4; margin: 18mm 17mm } body { font: 10.5pt/1.5 "Segoe UI", "Noto Sans", "DejaVu Sans", sans-serif; color: #10243a; margin: 0 }
    h1 { font-size: 30pt; letter-spacing: -.02em; margin: 0 0 4mm } h2 { font-size: 16pt; margin: 9mm 0 2mm; break-after: avoid } p { margin: 0 0 3mm } li { margin: 0 0 1.6mm } ol, ul { padding-left: 6mm; margin: 0 0 3mm }
    table { border-collapse: collapse; width: 100%; margin: 1mm 0 5mm; font-size: 9.6pt } th { text-align: left; border-bottom: 1.5px solid #0b6e78; padding: 1.5mm 3mm 1.5mm 0 } td { border-bottom: 1px solid #dde5e8; padding: 1.7mm 3mm 1.7mm 0; vertical-align: top } tr, li, aside, figure { break-inside: avoid }
    kbd { font: 9.5pt monospace; background: #edf2f3; border-radius: 3px; padding: 0 1.2mm } aside { background: #e2f0f1; border-radius: 3mm; padding: 3.5mm 4.5mm; margin: 3mm 0 5mm } figure { display: flex; gap: 4mm; margin: 2mm 0 5mm } figure div { flex: 1; max-width: 60% } img { width: 100%; border: 1px solid #dde5e8; border-radius: 2mm; display: block } figcaption { font-size: 8.8pt; color: #56656f; margin-top: 1mm }
  </style>${html}</html>`); await doc.pdf({ path: out, preferCSSPageSize: true, printBackground: true, tagged: true, outline: true }); await b.close(); console.log(out); process.exit(0);
})().catch(e => { console.error(e); process.exit(1); });
