import { View, M, V, R, rgb } from './gl.js';
import { $, h, icon, ib, toast, sheet, onClose, control, colors, seg, toggle, more, time, COLORS } from './parts.js';
import * as host from './host.js';
import * as store from './store.js';
import { printerSheet, printerState, sendPrint, onPrinter } from './printer.js';
import { drawPad, photoGrey, trace } from './draw.js';

// The engine works in the background; questions are answered in order.
const worker = new Worker('engine.js'); let qn = 0; const asked = new Map(); let busy = 0;
worker.onmessage = ({ data }) => { const w = asked.get(data.id); asked.delete(data.id); showBusy(--busy); if (w) data.error ? w[1](new Error(data.error)) : w[0]({ ...data.ok, bytes: data.bytes }); };
export const engine = (call, args, file) => new Promise((ok, no) => { asked.set(++qn, [ok, no]); showBusy(++busy); worker.postMessage({ id: qn, call, args, file }); });
let bt; function showBusy(n, t = 'Working') { clearTimeout(bt); if (!n) { $('#busy').hidden = true; return; } bt = setTimeout(() => { if (busy) { $('#busy').hidden = false; $('#busy span').textContent = busyText || t; } }, 350); } let busyText = '';

export let cat; export const S = { p: null, sel: new Set(), one: false, mode: 'edit', tool: 'move', undo: [], redo: [], notes: [], bodies: [], set: store.load('set', {}) };
S.set = { printer: 'a1', material: 'PLA', quality: 'normal', strength: 'normal', support: 'auto', snap: true, price: 20, more: {}, ...S.set };
const keepSet = () => store.keep('set', S.set);
let view; const meshes = new Map(); const idOf = p => JSON.stringify([p.kind, p.p, p.mods]);
const printer = () => cat.printers.find(p => p.id === S.set.printer) || cat.printers[1];
const parts = () => S.p.parts; const chosen = () => parts().filter(p => S.sel.has(p.id)); const matrix = p => M.place(p.pos, p.rot, p.scale);
const clone = o => JSON.parse(JSON.stringify(o)); const nextId = () => 1 + Math.max(0, ...parts().map(p => p.id)); const nextGroup = () => 1 + Math.max(0, ...parts().map(p => p.group || 0));

// ---- showing the plate
let turn = 0, raw = false;
async function mesh(p) { const k = idOf(p); let m = meshes.get(k); if (m) return m; const r = await engine('part', { part: p }); m = view.solid(new Float32Array(r.bytes)); m.bounds = r.bounds; m.triangles = r.triangles; if (meshes.size > 220) for (const [q, o] of meshes) { if (!parts().some(p => idOf(p) === q)) { view.drop(o); meshes.delete(q); } } meshes.set(k, m); return m; }
function paint() {
  const it = []; const show = parts().filter(p => !p.hidden && p.mesh);
  if (S.bodies.length && !raw) for (const b of S.bodies) it.push({ mesh: b.mesh, m: M.id, rgb: rgb(b.color) }); else for (const p of show) if (!p.hole) it.push({ mesh: p.mesh, m: matrix(p), rgb: rgb(p.color) });
  if (S.mode === 'edit') for (const p of show) if (S.sel.has(p.id) || (p.hole && raw)) it.push({ mesh: p.mesh, m: matrix(p), rgb: rgb(p.hole ? '#ff5a5a' : '#19b5c4'), ghost: true, glow: p.hole ? 0 : 1 });
  view.items = it; view.dirty = true;
}
/** After every change: new skins first, then everything cut and joined. */
export async function sync(first) {
  const t = ++turn; const list = parts(); const errors = [];
  for (const p of list) { const k = idOf(p); if (p.key === k && p.mesh) continue; try { const m = await mesh(p); if (t !== turn) return; hide(p, { mesh: m, key: k, error: null }); } catch (e) { if (t !== turn) return; hide(p, { mesh: null, key: null, error: e.message }); errors.push({ kind: 'broken', part: p.id, text: e.message }); } }
  raw = true; paint(); grips();
  if (first) frame(false);
  let r; try { r = await engine('build', { project: S.p, bed: printer().bed }); } catch (e) { S.notes = [{ text: e.message }]; hint(); return; } if (t !== turn) return;
  for (const b of S.bodies) view.drop(b.mesh); S.bodies = r.bodies.map(b => ({ ...b, mesh: view.solid(new Float32Array(r.bytes, b.at, b.size / 4)) })); S.notes = r.notes; raw = false; paint(); hint(); if (S.mode === 'edit') keepSoon();
  S.settled?.();
}
const hide = (p, o) => { for (const k in o) Object.defineProperty(p, k, { value: o[k], writable: true, configurable: true, enumerable: false }); };
export function bounds(list = parts()) { let a = [1e9, 1e9, 1e9], b = [-1e9, -1e9, -1e9]; for (const p of list) { if (!p.mesh || p.hidden) continue; const m = matrix(p), f = p.mesh.f; const step = 6; for (let i = 0; i < f.length; i += step) for (let k = 0; k < 3; k++) { const v = m[k] * f[i] + m[4 + k] * f[i + 1] + m[8 + k] * f[i + 2] + m[12 + k]; if (v < a[k]) a[k] = v; if (v > b[k]) b[k] = v; } } return a[0] > b[0] ? null : [a, b]; }
const frame = (calm, all) => { const b = bounds(chosen().length && !all ? chosen() : parts().filter(p => !p.hole || all)) || [[-40, -40, 0], [40, 40, 30]]; view.fit(b, calm); };

// ---- changes that can be taken back
const snap = () => JSON.stringify({ parts: parts(), name: S.p.name, idea: S.p.idea });
export function mark() { S.undo.push(snap()); if (S.undo.length > 120) S.undo.shift(); S.redo = []; bar(); }
function go(from, to) { if (!from.length) return; to.push(snap()); const o = JSON.parse(from.pop()); Object.assign(S.p, o); const ids = new Set(parts().map(p => p.id)); for (const i of [...S.sel]) if (!ids.has(i)) S.sel.delete(i); bar(); panel(); sync(); }
const undo = () => go(S.undo, S.redo), redo = () => go(S.redo, S.undo);
let kt; function keepSoon() { clearTimeout(kt); kt = setTimeout(keepNow, 1200); }
export async function keepNow() { clearTimeout(kt); if (!S.p?.parts.length || !view || view.away) return; const c = view.picture(480, 360, false).toDataURL('image/webp', 0.8); await store.put({ id: S.p.id, name: S.p.name, parts: clone(parts()), idea: S.p.idea, time: Date.now(), picture: c }); }

// ---- home
async function home() {
  S.mode = 'home'; $('#work').hidden = true; const e = $('#home'); e.hidden = false; const mine = await store.all();
  const start = (i, t, s, f, main) => h('button', { class: 'start' + (main ? ' main' : ''), onclick: f }, icon(i), h('span', {}, h('b', {}, t), h('span', { class: 'small' }, s)));
  e.replaceChildren(h('div', { class: 'wide' }, h('div', { class: 'top' }, h('h1', {}, 'What do you want to make?'), ib('printer', 'My printer', () => printerSheet()), ib('help', 'How it works', guide)),
    h('div', { class: 'starts' }, start('cube', 'Start empty', 'Put shapes together', () => begin({ name: 'My model', parts: [] }), true), start('open', 'Open a file', 'STL, 3MF, OBJ or a Maker project', openFile), start('pen', 'From a picture', 'A logo or drawing becomes 3D', fromPicture)),
    mine.length ? [h('h2', {}, 'Your projects'), h('div', { class: 'grid' }, mine.map(p => { const t = h('div', { class: 'tile', role: 'button', tabindex: 0, onclick: () => begin(p), onkeydown: e => e.key === 'Enter' && e.target === t && begin(p) }, h('img', { class: 'pic', src: p.picture, alt: '' }), h('div', {}, h('b', {}, p.name)), h('button', { class: 'kill', 'aria-label': `Delete ${p.name}`, onclick: ev => { ev.stopPropagation(); const close = sheet(`Delete “${p.name}”?`, h('p', {}, 'It will be gone for good.'), h('div', { class: 'acts' }, h('button', { class: 'go second', onclick: () => close() }, 'Keep it'), h('button', { class: 'go', onclick: async () => { await store.kill(p.id); close(); home(); } }, 'Delete'))); } }, icon('bin'))); return t; }))] : null,
    h('h2', {}, 'Ready in a minute'), h('div', { class: 'grid' }, cat.ideas.map(i => h('button', { class: 'tile', onclick: () => idea(i.id) }, h('img', { class: 'pic', src: `ideas/${i.id}.webp`, alt: '', loading: 'lazy' }), h('div', {}, h('b', {}, i.name), h('span', { class: 'small' }, i.about)))))));
}
function begin(p) { S.p = { id: p.id || Date.now(), name: p.name, parts: clone(p.parts), idea: p.idea }; S.undo = []; S.redo = []; S.sel.clear(); S.bodies.forEach(b => view.drop(b.mesh)); S.bodies = []; open('edit'); sync(true); if (!p.parts.length) add(); }
function open(mode) { S.mode = mode; $('#home').hidden = true; $('#work').hidden = false; $('#work').dataset.mode = mode; if (mode !== 'print') { view.setLines(null); $('#layers').hidden = true; } view.bed = printer().bed; bar(); tools(); panel(); hint(); view.dirty = true; }

// ---- ready-made things
let it;
async function idea(id, p) { const c = cat.ideas.find(i => i.id === id); S.p = { id: Date.now(), name: c.name, parts: [], idea: { id, p: p || Object.fromEntries(c.p.map(q => [q.key, q.default])) } }; S.undo = []; S.redo = []; S.sel.clear(); S.bodies.forEach(b => view.drop(b.mesh)); S.bodies = []; view.items = []; open('idea'); await fill(true); }
async function fill(first) {
  try { const r = await engine('idea', S.p.idea); S.p.parts = r.parts; const a = await engine('arrange', { project: S.p, bed: printer().bed }); for (const [g, x, y] of a.moves) for (const p of parts()) if (p.group === g) { p.pos[0] += x; p.pos[1] += y; } S.ideaError = null; await sync(first); }
  catch (e) { S.ideaError = e.message; S.notes = [{ text: e.message, kind: 'ask' }]; hint(); }
}
function ideaPanel() {
  const c = cat.ideas.find(i => i.id === S.p.idea.id), p = S.p.idea.p; const later = () => { clearTimeout(it); it = setTimeout(() => fill(), 140); };
  const ask = c.p.filter(q => !q.when || Object.entries(q.when).every(([k, v]) => p[k] === v)).map(q => control(q, p[q.key], v => { const shape = c.p.some(o => o.when?.[q.key]); p[q.key] = v; if (q.key === 'text' || q.key === 'net') S.p.name = String(v).split('\n')[0].slice(0, 40) || c.name; later(); if (shape || q.type === 'photo' || q.type === 'drawing') panel(); }, { photo: photoGrey, draw: drawPad }));
  return [h('div', {}, h('h2', {}, c.name), h('p', { class: 'small' }, c.about)), ask, h('div', { class: 'foot' }, h('button', { class: 'go second', onclick: () => { mark(); open('edit'); } }, 'Change more'), h('button', { class: 'go', onclick: toPrint }, icon('print'), 'Print'))];
}

// ---- the bar, the tools, the line at the bottom
function bar() {
  const name = h('input', { type: 'text', value: S.p.name, 'aria-label': 'Name', maxlength: 60, onchange: e => { S.p.name = e.target.value.trim() || 'My model'; keepSoon(); }, onkeydown: e => e.key === 'Enter' && e.target.blur() });
  $('#bar').replaceChildren(ib('back', S.mode === 'print' ? 'Back to the model' : 'Home', async () => { if (S.mode === 'print') { open(S.from || 'edit'); sync(); } else { if (S.mode === 'edit' || S.p.parts.length) await keepNow(); home(); } }), name,
    ...(S.mode === 'edit' ? [ib('undo', 'Undo', undo, !S.undo.length), ib('redo', 'Redo', redo, !S.redo.length), ib('save', 'Save as a file', files), h('button', { class: 'go', onclick: toPrint }, 'Print')] : [ib('printer', 'My printer', () => printerSheet())]));
}
function tools() {
  const t = (i, l, f, on, off) => h('button', { class: 'tool' + (on ? ' on' : ''), onclick: f, disabled: off, 'aria-pressed': on == null ? null : String(!!on) }, icon(i), l); const e = $('#tools'); if (S.mode !== 'edit') return e.replaceChildren(); const n = S.sel.size;
  const set = k => () => { S.tool = k; tools(); grips(); panel(); };
  e.replaceChildren(h('div', { class: 'pill' }, t('plus', 'Add', add)), h('div', { class: 'pill' }, t('move', 'Move', set('move'), S.tool === 'move'), t('turn', 'Turn', set('turn'), S.tool === 'turn'), t('size', 'Size', set('size'), S.tool === 'size'), t('brush', 'Sculpt', set('sculpt'), S.tool === 'sculpt')), n ? h('div', { class: 'pill' }, t('copy', 'Copy', copy), t('bin', 'Delete', remove)) : '');
}
function hint() {
  const e = $('#hint'); e.className = ''; const b = S.notes.find(n => n.kind !== 'empty'); const fix = { shrink: 'Make it fit', arrange: 'Arrange', drop: 'Put it down', repair: 'Repair' };
  if (S.mode === 'print') return e.replaceChildren();
  if (b) { e.className = 'bad'; e.replaceChildren(b.text, fix[b.fix] && S.mode === 'edit' ? h('button', { onclick: () => repair(b.fix) }, fix[b.fix]) : ''); return; }
  const tips = S.mode === 'edit' ? (S.tool === 'sculpt' ? (S.sel.size === 1 ? 'Paint on the shape to pull it out.' : 'Tap one shape first, then paint on it.') : !parts().length ? 'The plate is empty. Tap Add.' : !S.sel.size ? 'Tap a shape to change it. Drag the empty space to look around.' : store.load('moved', 0) < 3 ? 'Drag the shape to move it. Tap again to pick a single piece.' : '') : store.load('looked', 0) < 3 ? 'Drag to look around. Pinch or scroll to zoom.' : '';
  e.replaceChildren(tips);
}
async function repair(how) {
  mark();
  if (how === 'shrink') { const b = bounds(), s = V.sub(b[1], b[0]), bed = printer().bed; const k = Math.min(...[0, 1, 2].map(i => (bed[i] - 8) / s[i])), c = [(b[0][0] + b[1][0]) / 2, (b[0][1] + b[1][1]) / 2, b[0][2]]; for (const p of parts()) { p.scale = p.scale.map(v => v * k); p.pos = V.add(V.mul(V.sub(p.pos, c), k), [0, 0, 0]); } }
  if (how === 'drop') drop(things()); if (how === 'arrange' || how === 'shrink') await arrange(); if (how === 'repair') toast('Maker already closed what it could. If the print looks odd, make the shape a little thicker.'); panel(); sync();
}
/** Parts that belong together, as lists. */
const things = (l = parts()) => { const g = new Map(); for (const p of l) { const k = p.group ? 'g' + p.group : 'p' + p.id; g.has(k) ? g.get(k).push(p) : g.set(k, [p]); } return [...g.values()]; };
function drop(list) { for (const t of list) { const b = bounds(t.filter(p => !p.hole)) || bounds(t); if (b) for (const p of t) p.pos[2] = Math.round((p.pos[2] - b[0][2]) * 1e4) / 1e4; } }
async function arrange() { const t = things(parts().filter(p => !p.hole || p.group)); const fake = clone(S.p); let n = 1000; const map = []; t.forEach(l => { n++; map.push([n, l]); for (const p of l) fake.parts.find(q => q.id === p.id).group = n; }); fake.parts = fake.parts.filter(p => p.group >= 1000); const a = await engine('arrange', { project: fake, bed: printer().bed }); for (const [g, x, y] of a.moves) for (const p of map.find(q => q[0] === g)?.[1] || []) { p.pos[0] += x; p.pos[1] += y; } }

// ---- adding
function add() {
  const put = async (kind, p, name) => { close(); mark(); const c = cat.shapes.find(s => s.kind === kind); const q = { id: nextId(), name: name || c.name, kind, p: { ...Object.fromEntries(c.p.map(o => [o.key, o.default])), ...p }, hole: false, hidden: false, color: COLORS[(parts().length * 5 + 7) % COLORS.length], pos: [0, 0, 0], rot: [0, 0, 0], scale: [1, 1, 1], mods: [], group: 0 }; try { hide(q, { mesh: await mesh(q), key: idOf(q) }); } catch (e) { return toast(e.message); } const b = bounds(), m = q.mesh.bounds; if (b && parts().length) q.pos[0] = Math.round(b[1][0] - m[0][0] + 6); parts().push(q); S.sel = new Set([q.id]); S.tool = S.tool === 'sculpt' ? 'move' : S.tool; tools(); panel(); await sync(); frame(true, true); };
  const pic = s => h('button', { class: 'shape', onclick: async () => { if (s.kind === 'draw') { const r = await drawPad(null, close); if (r) put('draw', { rings: r }); } else if (s.kind === 'photo') { const f = await photoGrey(); if (f) put('photo', { nx: f.nx, ny: f.ny, data: f.data }); } else put(s.kind); } }, h('img', { src: `ideas/s-${s.kind}.webp`, alt: '' }), s.name);
  const close = sheet('Add a shape', h('div', { class: 'shapes' }, cat.shapes.map(pic)), h('div', { class: 'acts' }, h('button', { class: 'go second', onclick: () => { close(); openFile(true); } }, icon('open'), 'From a file'), h('button', { class: 'go second', onclick: () => { close(); fromPicture(true); } }, icon('pen'), 'From a picture')));
}
async function openFile(into) {
  const f = await host.pick('.stl,.obj,.3mf,.maker,model/stl,model/3mf,application/octet-stream'); if (!f) return; const data = await f.arrayBuffer();
  try {
    if (/\.maker$/i.test(f.name)) { const p = JSON.parse(new TextDecoder().decode(data)); if (!Array.isArray(p.parts)) throw new Error('This is not a Maker project.'); return begin({ name: p.name || 'Project', parts: p.parts, idea: p.idea }); }
    const r = await engine('open', { name: f.name }, data); const name = f.name.replace(/\.[^.]+$/, ''); if (into !== true) begin({ name, parts: [{ id: 1, kind: 'box', p: {}, pos: [0, 0, 0], rot: [0, 0, 0], scale: [1, 1, 1], mods: [], color: '#1d8a99' }] }); else mark(); if (into !== true) S.p.parts = [];
    const g = r.parts.length > 1 ? nextGroup() : 0; const ids = []; for (const q of r.parts) { const id = nextId(); ids.push(id); parts().push({ id, name: r.parts.length > 1 ? q.name : name, kind: 'mesh', p: q.p, hole: false, hidden: false, color: q.color || '#1d8a99', pos: q.pos, rot: [0, 0, 0], scale: [1, 1, 1], mods: [], group: g }); } S.sel = new Set(ids); tools(); panel(); await sync(true); const gaps = r.parts.reduce((a, q) => a + q.gaps, 0); toast(gaps ? 'Opened. The file has gaps in its skin, so cutting it may not work.' : 'Opened.');
  } catch (e) { toast(e.message.startsWith('Unexpected') ? 'This project file is damaged.' : e.message); }
}
async function fromPicture(into) { const r = await trace(); if (!r) return; if (into !== true) begin({ name: 'From a picture', parts: [{ id: 1, kind: 'box', p: {}, pos: [0, 0, 0], rot: [0, 0, 0], scale: [1, 1, 1], mods: [], color: '#1d8a99' }] }); else mark(); if (into !== true) S.p.parts = []; const id = nextId(); parts().push({ id, name: 'Picture', kind: 'draw', p: { rings: r, h: 3, round: 0, wall: 0, spin: false }, hole: false, hidden: false, color: '#1d8a99', pos: [0, 0, 0], rot: [0, 0, 0], scale: [1, 1, 1], mods: [], group: 0 }); S.sel = new Set([id]); tools(); panel(); sync(true); }

function copy() { mark(); const l = chosen(), b = bounds(l), dx = Math.round(b[1][0] - b[0][0] + 6), map = new Map(); const n = l.map(p => { const q = clone(p); q.id = 0; if (q.group) { if (!map.has(q.group)) map.set(q.group, nextGroup() + map.size); q.group = map.get(q.group); } q.pos[0] += dx; return q; }); let id = nextId(); for (const q of n) q.id = id++; parts().push(...n); S.sel = new Set(n.map(q => q.id)); tools(); panel(); sync(); }
function remove() { mark(); S.p.parts = parts().filter(p => !S.sel.has(p.id)); S.sel.clear(); tools(); panel(); sync(); }

// ---- the panel
function panel() { const e = $('#panel'), y = e.scrollTop; const c = S.mode === 'idea' ? ideaPanel() : S.mode === 'print' ? printPanel() : editPanel(); e.replaceChildren(...c.flat(9).filter(Boolean)); e.scrollTop = y; }
let once = null; const step = () => { if (once !== turnKey()) { mark(); once = turnKey(); } clearTimeout(step.t); step.t = setTimeout(() => once = null, 700); }; const turnKey = () => [...S.sel].join() + S.mode;
let later; const soon = () => { clearTimeout(later); later = setTimeout(() => sync(), 60); };
function partList() {
  const row = p => { const e = h('div', { class: 'item' + (S.sel.has(p.id) ? ' on' : '') }, h('i', { class: p.hole ? 'hole' : '', style: `background:${p.color}` }), h('button', { onclick: ev => { if (ev.shiftKey || ev.ctrlKey || ev.metaKey) S.sel.has(p.id) ? S.sel.delete(p.id) : S.sel.add(p.id); else S.sel = new Set([p.id]); S.one = true; pickDone(); } }, p.name), ib(p.hidden ? 'off' : 'eye', p.hidden ? `Show ${p.name}` : `Hide ${p.name}`, () => { mark(); p.hidden = !p.hidden; panel(); sync(); })); return e; };
  return more(`Pieces (${parts().length})`, S.list ?? false, h('div', { class: 'list' }, parts().map(row)));
}
function editPanel() {
  const l = chosen(); const list = partList(); list.addEventListener('toggle', () => S.list = list.open);
  if (S.tool === 'sculpt') return [sculptPanel(), list];
  if (!l.length) return [h('div', {}, h('h2', {}, parts().length ? 'Nothing is selected' : 'Start with a shape'), h('p', { class: 'small' }, parts().length ? 'Tap a shape on the plate, or choose one in the list.' : 'Add a box, a text or something from a file. Put a hole into it, and it is yours.')), parts().length ? h('button', { class: 'go second full', onclick: async () => { mark(); drop(things()); await arrange(); sync(); frame(true); } }, 'Arrange everything') : h('button', { class: 'go full', onclick: add }, icon('plus'), 'Add a shape'), S.p.idea ? h('button', { class: 'go second full', onclick: () => idea(S.p.idea.id, S.p.idea.p) }, 'Back to the questions') : null, parts().length ? list : null];
  const p = l[0], one = l.length === 1; const c = one && cat.shapes.find(s => s.kind === p.kind); const out = [];
  out.push(h('div', {}, h('h2', {}, one ? p.name : `${l.length} pieces`), one && p.error ? h('p', { class: 'note' }, p.error) : null));
  out.push(seg(l.every(q => q.hole) ? 'hole' : l.some(q => q.hole) ? '' : 'solid', [['solid', 'Solid', 'adds material'], ['hole', 'Hole', 'cuts it away']], v => { mark(); for (const q of l) q.hole = v === 'hole'; panel(); sync(); }, true));
  if (c) { out.push(c.p.map(q => control(q, p.p[q.key], v => { step(); p.p[q.key] = v; if (p.kind === 'text' && q.key === 'text') p.name = v.split('\n')[0].slice(0, 30) || 'Text'; soon(); }, {}))); if (p.kind === 'draw') out.push(h('button', { class: 'go second full', onclick: async () => { const r = await drawPad(p.p.rings); if (r) { mark(); p.p.rings = r; sync(); } } }, icon('pen'), 'Change the drawing')); }
  if (!l.every(q => q.hole)) out.push(h('div', { class: 'f' }, h('span', { class: 'l' }, 'Colour'), colors(p.color, v => { step(); for (const q of l) q.color = v; soon(); })));
  if (one) out.push(more('Reshape', p.mods.length > 0 || S.reshape, p.mods.map((m, i) => { const d = m.kind === 'sculpt' ? { name: 'Sculpted', p: [] } : cat.mods.find(q => q.kind === m.kind); return h('div', { class: 'mod' }, h('header', {}, d.name, ib('bin', `Remove ${d.name}`, () => { mark(); p.mods.splice(i, 1); panel(); sync(); })), d.p.map(q => control(q, m[q.key], v => { step(); m[q.key] = v; soon(); }))); }), h('div', { class: 'chips' }, cat.mods.map(d => h('button', { class: 'chip', onclick: () => { mark(); S.reshape = true; p.mods.push({ kind: d.kind, ...Object.fromEntries(d.p.map(q => [q.key, q.default])) }); panel(); sync(); } }, d.name)))));
  const b = bounds(l); if (b) { const s = V.sub(b[1], b[0]); const three = (t, v, f) => h('div', { class: 'f' }, h('span', { class: 'l' }, t), h('div', { class: 'three' }, ['Width', 'Depth', 'Height'].map((n, i) => { const lab = t === 'Size in mm' ? n : ['Sideways', 'Back', 'Up'][i]; return h('label', {}, lab, h('input', { type: 'number', step: 'any', inputmode: 'decimal', value: String(Math.round(v[i] * 100) / 100), onchange: e => { const x = parseFloat(e.target.value.replace(',', '.')); if (isFinite(x)) { mark(); f(i, x); panel(); sync(); } } })); })));
    out.push(more('Exact numbers', S.exact ?? false, three('Size in mm', s, (i, x) => { if (x > 0.05 && s[i] > 0.001) scale(l, [0, 1, 2].map(k => k === i ? x / s[i] : 1), [(b[0][0] + b[1][0]) / 2, (b[0][1] + b[1][1]) / 2, b[0][2]]); settle(l); }), three('Place in mm', [(b[0][0] + b[1][0]) / 2, (b[0][1] + b[1][1]) / 2, b[0][2]], (i, x) => { const d = x - (i < 2 ? (b[0][i] + b[1][i]) / 2 : b[0][2]); for (const q of l) q.pos[i] += d; }), one ? three('Turn in degrees', p.rot, (i, x) => { p.rot[i] = x; }) : null, toggle('Snap to full steps', S.set.snap, v => { S.set.snap = v; keepSet(); }))); out.at(-1).addEventListener('toggle', e => S.exact = e.target.open); }
  const g = [...new Set(l.map(q => q.group || 0))]; const joined = g.length === 1 && g[0] > 0;
  out.push(h('div', { class: 'chips' }, h('button', { class: 'chip', onclick: () => { mark(); drop(things(l)); sync(); } }, 'Put down'), h('button', { class: 'chip', onclick: () => { mark(); const c = bounds(l); for (const q of l) { q.pos[0] -= (c[0][0] + c[1][0]) / 2; q.pos[1] -= (c[0][1] + c[1][1]) / 2; } sync(); } }, 'Centre'), h('button', { class: 'chip', onclick: () => { mark(); flip(l); sync(); } }, 'Mirror'), l.length > 1 && !joined ? h('button', { class: 'chip', onclick: () => { mark(); const n = nextGroup(); for (const q of l) q.group = n; panel(); sync(); toast('These pieces now stay together.'); } }, 'Join') : null, joined ? h('button', { class: 'chip', onclick: () => { mark(); for (const q of l) q.group = 0; panel(); sync(); } }, 'Take apart') : null));
  out.push(list); return out;
}
const flip = l => { const b = bounds(l), c = (b[0][0] + b[1][0]) / 2; for (const p of l) { p.pos[0] = 2 * c - p.pos[0]; const m = R.of(p.rot); const q = [1, -1, -1, -1, 1, 1, -1, 1, 1].map((s, i) => s * m[i]); p.rot = R.deg(q); p.scale[0] *= -1; } };
function scale(l, k, c) { for (const p of l) { const even = k[0] === k[1] && k[1] === k[2]; if (even) p.scale = p.scale.map(v => v * k[0]); else { const m = R.of(p.rot); p.scale = p.scale.map((v, j) => { const a = [m[j], m[3 + j], m[6 + j]]; return v * Math.hypot(a[0] * k[0], a[1] * k[1], a[2] * k[2]); }); } p.pos = [0, 1, 2].map(i => c[i] + (p.pos[i] - c[i]) * k[i]); } }
/** After stretching a plain shape its own numbers take over the new size, so round corners stay round. */
function settle(l) {
  const r = v => Math.round(v * 100) / 100;
  for (const p of l) { const [x, y, z] = p.scale, q = p.p; if (p.mods.length || x < 0 || y < 0 || z < 0) continue; const same = Math.abs(x - y) < 1e-6;
    if (p.kind === 'box' || p.kind === 'wedge') { q.w = r((q.w ?? 20) * x); q.d = r((q.d ?? 20) * y); q.h = r((q.h ?? 20) * z); p.scale = [1, 1, 1]; }
    else if (same && ['cylinder', 'cone', 'tube', 'prism', 'pyramid', 'star', 'heart'].includes(p.kind)) { q.d = r(q.d * x); if (p.kind === 'cylinder') q.top = r(q.top * x); q.h = r(q.h * z); p.scale = [1, 1, 1]; }
    else if (same && Math.abs(x - z) < 1e-6 && p.kind === 'ball') { q.d = r(q.d * x); q.flat = r((q.flat || 0) * x); p.scale = [1, 1, 1]; }
    else if (same && p.kind === 'text' && !q.arc) { q.size = r(q.size * x); q.h = r(q.h * z); p.scale = [1, 1, 1]; }
    else if (['gear', 'screw', 'draw', 'qr'].includes(p.kind)) { q.h = r(q.h * z); p.scale[2] = 1; } }
}
function spin(l, axis, a, c) { const t = R.about(axis, a); for (const p of l) { p.rot = R.deg(R.mul(t, R.of(p.rot))); p.pos = V.add(c, R.at(t, V.sub(p.pos, c))); } }

// ---- sculpting
const brush = { kind: 0, size: 12, force: 1 };
function sculptPanel() { return [h('div', {}, h('h2', {}, 'Sculpt'), h('p', { class: 'small' }, S.sel.size === 1 ? 'Paint on the shape. Two fingers, or the right mouse button, turn the view.' : 'Tap one shape first.')), seg(brush.kind, [[0, 'Pull'], [1, 'Push'], [2, 'Smooth'], [3, 'Flatten']], v => brush.kind = v), control({ key: 's', label: 'Brush size', type: 'mm', min: 2, max: 60, step: 1, default: 12 }, brush.size, v => brush.size = v), control({ key: 'f', label: 'Strength', type: 'mm', min: 0.1, max: 5, step: 0.1, default: 1, unit: '' }, brush.force, v => brush.force = v)]; }
let stroke = null; const f32 = a => host.base64(new Float32Array(a).buffer), un32 = s => s ? new Float32Array(Uint8Array.from(atob(s), c => c.charCodeAt(0)).buffer) : new Float32Array(0);
function dab(x, y) { const p = chosen()[0]; if (!p?.mesh) return; const r = view.hit(view.ray(x, y), { mesh: p.mesh, m: matrix(p) }); if (!r) return; const k = (Math.abs(p.scale[0]) + Math.abs(p.scale[1]) + Math.abs(p.scale[2])) / 3; const size = brush.size / k; if (stroke.last && V.len(V.sub(r.local, stroke.last)) < size * 0.3) return; stroke.last = r.local; stroke.list.push(...r.local, size, brush.kind > 1 ? Math.min(1, brush.force / 2) : brush.force * 0.35 / k, brush.kind); flush(p); }
let flushing = false; async function flush(p) { if (flushing) { stroke.more = true; return; } flushing = true; const st = stroke; do { st.more = false; let m = p.mods.at(-1); if (m?.kind !== 'sculpt') p.mods.push(m = { kind: 'sculpt', s: '' }); m.s = f32([...st.base, ...st.list]); try { const q = await mesh(p); hide(p, { mesh: q, key: idOf(p) }); raw = true; paint(); } catch (e) { toast(e.message); break; } } while (st.more); flushing = false; if (st.done) { panel(); sync(); } }

// ---- fingers and mouse
const ptr = new Map(); let act = null;
function pickAt(x, y) { const r = view.ray(x, y); let best = null; for (const p of parts()) { if (p.hidden || !p.mesh) continue; const q = view.hit(r, { mesh: p.mesh, m: matrix(p) }); if (q && (!best || q.t < best.q.t - (p.hole ? 0.05 : 0))) best = { p, q }; } return best; }
const pickDone = () => { tools(); panel(); paint(); grips(); hint(); };
const pos = e => { const r = $('#stage').getBoundingClientRect(); return [e.clientX - r.left, e.clientY - r.top]; };
const onPlane = (x, y, z) => { const r = view.ray(x, y); if (Math.abs(r.d[2]) < 0.02) return null; const t = (z - r.o[2]) / r.d[2]; return t > 0 ? V.add(r.o, V.mul(r.d, t)) : null; };
function stage() {
  const c = $('#view');
  c.addEventListener('pointerdown', e => { c.setPointerCapture(e.pointerId); const [x, y] = pos(e); ptr.set(e.pointerId, [x, y]); view.goal = null;
    if (ptr.size === 2) { if (act?.kind === 'drag' && act.moved) end(); if (act?.kind === 'paint') endPaint(); const [a, b] = [...ptr.values()]; act = { kind: 'two', d: Math.hypot(a[0] - b[0], a[1] - b[1]), m: [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2] }; return; }
    if (e.button === 2 || e.button === 1 || e.shiftKey && !S.sel.size) { act = { kind: e.button === 2 && S.tool === 'sculpt' ? 'turn' : 'pan', x, y }; return; }
    if (S.mode === 'edit' && S.tool === 'sculpt' && S.sel.size === 1) { const p = chosen()[0]; if (p.mesh && view.hit(view.ray(x, y), { mesh: p.mesh, m: matrix(p) })) { mark(); const m = p.mods.at(-1); stroke = { list: [], base: m?.kind === 'sculpt' ? un32(m.s) : [], last: null }; act = { kind: 'paint' }; dab(x, y); return; } }
    const hit = S.mode === 'edit' ? pickAt(x, y) : null; act = { kind: hit ? 'maybe' : 'turn', x, y, x0: x, y0: y, hit, add: e.shiftKey || e.ctrlKey || e.metaKey };
  });
  c.addEventListener('pointermove', e => { if (!ptr.has(e.pointerId)) return; const [x, y] = pos(e); ptr.set(e.pointerId, [x, y]); if (!act) return; const k = view.cam;
    if (act.kind === 'two') { const [a, b] = [...ptr.values()]; if (!b) return; const d = Math.hypot(a[0] - b[0], a[1] - b[1]), m = [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2]; k.far = Math.min(2500, Math.max(15, k.far * act.d / d)); if (S.tool === 'sculpt') { k.yaw -= (m[0] - act.m[0]) * 0.008; k.tilt = Math.min(1.55, Math.max(-0.4, k.tilt + (m[1] - act.m[1]) * 0.008)); } else pan(m[0] - act.m[0], m[1] - act.m[1]); act.d = d; act.m = m; view.dirty = true; return; }
    if (act.kind === 'paint') return dab(x, y); if (act.kind === 'pan') { pan(x - act.x, y - act.y); act.x = x; act.y = y; view.dirty = true; return; }
    if (act.kind === 'maybe' && Math.hypot(x - act.x0, y - act.y0) > 6) { const p = act.hit.p; if (S.tool === 'sculpt') act.kind = 'turn'; else { if (!S.sel.has(p.id)) { choose(p); } act.kind = 'drag'; act.z = act.hit.q.world[2]; act.from = onPlane(act.x0, act.y0, act.z); act.start = chosen().map(p => [...p.pos]); } }
    if (act.kind === 'drag') { const q = onPlane(x, y, act.z); if (!q || !act.from) return; if (!act.moved) { mark(); act.moved = true; } let d = [q[0] - act.from[0], q[1] - act.from[1]]; if (S.set.snap) d = d.map(Math.round); chosen().forEach((p, i) => { p.pos[0] = act.start[i][0] + d[0]; p.pos[1] = act.start[i][1] + d[1]; }); raw = true; paint(); return; }
    if (act.kind === 'turn') { k.yaw -= (x - act.x) * 0.0085; k.tilt = Math.min(1.55, Math.max(-0.4, k.tilt + (y - act.y) * 0.0085)); act.x = x; act.y = y; act.moved = true; view.dirty = true; }
  });
  const up = e => { if (!ptr.delete(e.pointerId) || !act) return; const a = act; if (ptr.size && a.kind === 'two') { const [q] = [...ptr.values()]; act = { kind: 'turn', x: q[0], y: q[1], moved: true }; return; } act = null;
    if (a.kind === 'paint') { act = a; return endPaint(); } if (a.kind === 'drag') { act = a; store.keep('moved', store.load('moved', 0) + 1); return end(); } if (a.kind === 'turn' && a.moved) { store.keep('looked', store.load('looked', 0) + 1); if (S.mode !== 'edit') hint(); return; }
    if (S.mode !== 'edit') return; if (a.kind === 'maybe') { choose(a.hit.p, a.add, true); } else if (a.kind === 'turn' && !a.moved) { S.sel.clear(); S.one = false; pickDone(); } };
  c.addEventListener('pointerup', up); c.addEventListener('pointercancel', up); c.addEventListener('contextmenu', e => e.preventDefault());
  c.addEventListener('dblclick', () => S.mode !== 'print' && frame(true));
  c.addEventListener('wheel', e => { e.preventDefault(); view.goal = null; const [x, y] = pos(e); const a = onPlane(x, y, view.cam.at[2]); const k = Math.exp(Math.max(-60, Math.min(60, e.deltaY)) * (e.ctrlKey ? 0.012 : 0.0022)); const far = Math.min(2500, Math.max(15, view.cam.far * k)); if (a && V.len(V.sub(a, view.cam.at)) < 600) { const f = 1 - far / view.cam.far; view.cam.at = V.add(view.cam.at, V.mul(V.sub(a, view.cam.at), f)); } view.cam.far = far; view.dirty = true; }, { passive: false });
  view.after = grips;
  addEventListener('keydown', e => { if (S.mode !== 'edit' || $('#over').childElementCount || /INPUT|TEXTAREA|SELECT/.test(document.activeElement?.tagName) && document.activeElement.type !== 'range') return; const k = e.key.toLowerCase(), c = e.ctrlKey || e.metaKey; const hit = f => { e.preventDefault(); f(); };
    if (c && k === 'z') return hit(e.shiftKey ? redo : undo); if (c && k === 'y') return hit(redo); if (c && k === 'd') return S.sel.size && hit(copy); if (c && k === 'a') return hit(() => { S.sel = new Set(parts().map(p => p.id)); pickDone(); }); if (c) return; if (k === 'delete' || k === 'backspace') return S.sel.size && hit(remove); const t = { g: 'move', m: 'move', r: 'turn', s: 'size', b: 'sculpt' }[k]; if (t) return hit(() => { S.tool = t; tools(); panel(); grips(); hint(); }); if (k === 'a') return hit(add); if (k === 'f') return hit(() => frame(true)); if (k === 'escape') return hit(() => { S.sel.clear(); pickDone(); });
    const a = { arrowleft: [-1, 0], arrowright: [1, 0], arrowup: [0, 1], arrowdown: [0, -1], pageup: [0, 0, 1], pagedown: [0, 0, -1] }[k]; if (a && S.sel.size) hit(() => { step(); const m = e.shiftKey ? 10 : 1; for (const p of chosen()) for (let i = 0; i < 3; i++) p.pos[i] += (a[i] || 0) * m; soon(); }); });
  addEventListener('dragover', e => e.preventDefault()); addEventListener('drop', e => { e.preventDefault(); const f = e.dataTransfer?.files?.[0]; if (f) dropped(f); });
}
async function dropped(f) { const data = await f.arrayBuffer(); if (/\.maker$/i.test(f.name)) { try { const p = JSON.parse(new TextDecoder().decode(data)); return Array.isArray(p.parts) ? begin({ name: p.name || 'Project', parts: p.parts, idea: p.idea }) : toast('This is not a Maker project.'); } catch { return toast('This project file is damaged.'); } } try { const r = await engine('open', { name: f.name }, data); if (S.mode !== 'edit') begin({ name: f.name.replace(/\.[^.]+$/, ''), parts: r.parts.map((q, i) => ({ id: i + 1, name: q.name, kind: 'mesh', p: q.p, color: q.color || '#1d8a99', pos: q.pos, rot: [0, 0, 0], scale: [1, 1, 1], mods: [], group: r.parts.length > 1 ? 1 : 0 })) }); else { mark(); for (const q of r.parts) parts().push({ id: nextId(), name: q.name, kind: 'mesh', p: q.p, hole: false, hidden: false, color: q.color || '#1d8a99', pos: q.pos, rot: [0, 0, 0], scale: [1, 1, 1], mods: [], group: 0 }); sync(); } } catch (x) { toast(x.message); } }
function choose(p, add, tap) { const mates = p.group ? parts().filter(q => q.group === p.group).map(q => q.id) : [p.id]; if (add) { const has = S.sel.has(p.id); for (const i of mates) has ? S.sel.delete(i) : S.sel.add(i); } else if (tap && p.group && mates.every(i => S.sel.has(i)) && mates.length > 1) S.sel = new Set([p.id]); else S.sel = new Set(tap && S.sel.size === 1 && mates.includes([...S.sel][0]) ? [p.id] : mates); pickDone(); }
function pan(dx, dy) { const c = view.cam, k = c.far * 0.64 / $('#stage').clientHeight, e = view.eye(), z = V.unit(V.sub(e, c.at)), x = V.unit(V.cross([0, 0, 1], z)), y = V.cross(z, x); c.at = V.add(c.at, V.add(V.mul(x, -dx * k), V.mul(y, dy * k))); }
function end() { act = null; panel(); sync(); } function endPaint() { act = null; if (!stroke) return; stroke.done = true; if (!flushing) { panel(); sync(); } }

// ---- handles around the selection
const NS = 'http://www.w3.org/2000/svg'; const sv = (t, a) => { const e = document.createElementNS(NS, t); for (const k in a) e.setAttribute(k, a[k]); return e; }; const AX = [['#e5484d', [1, 0, 0]], ['#30a46c', [0, 1, 0]], ['#0a84d6', [0, 0, 1]]];
let holding = null;
function grips() {
  const g = $('#grip'); if (holding) return; g.replaceChildren(); if (S.mode !== 'edit' || !S.sel.size || S.tool === 'sculpt' || act?.kind === 'drag') return; const b = bounds(chosen()); if (!b) return; const c = V.mul(V.add(b[0], b[1]), 0.5), s = V.sub(b[1], b[0]); const px = view.cam.far * 0.64 / $('#stage').clientHeight; const at = p => view.toScreen(p);
  const corner = (i) => [i & 1 ? b[1][0] : b[0][0], i & 2 ? b[1][1] : b[0][1], i & 4 ? b[1][2] : b[0][2]]; for (const [i, j] of [[0, 1], [1, 3], [3, 2], [2, 0], [4, 5], [5, 7], [7, 6], [6, 4], [0, 4], [1, 5], [2, 6], [3, 7]]) { const p = at(corner(i)), q = at(corner(j)); g.append(sv('line', { x1: p[0], y1: p[1], x2: q[0], y2: q[1], stroke: 'var(--main)', 'stroke-opacity': .45, 'stroke-width': 1.2 })); }
  const dot = (p, col, sign, f, label) => { const q = at(p); const e = sv('g', { class: 'h', transform: `translate(${q[0]} ${q[1]})` }); e.append(sv('circle', { r: 23, fill: 'transparent' }), sv('circle', { r: 13, fill: col, stroke: '#fff', 'stroke-width': 2.5 }), sv('path', { d: sign, stroke: '#fff', 'stroke-width': 2, fill: 'none', 'stroke-linecap': 'round', 'stroke-linejoin': 'round' })); e.append(sv('title', {})); e.lastChild.textContent = label; e.addEventListener('pointerdown', ev => hold(ev, f)); g.append(e); };
  const reach = 34 * px;
  if (S.tool === 'move') AX.forEach(([col, d], i) => { const from = i === 2 ? [c[0], c[1], b[1][2]] : [i === 0 ? b[1][0] : c[0], i === 1 ? b[1][1] : c[1], b[0][2]]; const to = V.add(from, V.mul(d, reach)); const p = at(from), q = at(to); g.append(sv('line', { x1: p[0], y1: p[1], x2: q[0], y2: q[1], stroke: col, 'stroke-width': 3 })); const a = Math.atan2(q[1] - p[1], q[0] - p[0]); const r = (x, y) => `${x * Math.cos(a) - y * Math.sin(a)} ${x * Math.sin(a) + y * Math.cos(a)}`; dot(to, col, `M${r(-5, 0)}L${r(5, 0)}M${r(1, -4)}L${r(5, 0)}L${r(1, 4)}`, (t, l0) => { let v = t; if (S.set.snap) v = Math.round(v); l0.forEach(([p, o]) => p.pos = V.add(o.pos, V.mul(d, v))); return `${v > 0 ? '+' : ''}${Math.round(v * 10) / 10} mm`; }, ['Move sideways', 'Move back', 'Move up'][i]); e_axis(d); });
  if (S.tool === 'turn') AX.forEach(([col, d], i) => { const r = Math.max(...s) / 2 + 16 * px; const u = [[0, 1, 0], [0, 0, 1], [1, 0, 0]][i], w = V.cross(d, u); const pts = []; for (let k = 0; k <= 48; k++) { const a = k / 48 * 2 * Math.PI; pts.push(at(V.add(c, V.add(V.mul(u, r * Math.cos(a)), V.mul(w, r * Math.sin(a)))))); } g.append(sv('polyline', { points: pts.map(p => p[0] + ',' + p[1]).join(' '), fill: 'none', stroke: col, 'stroke-width': 2, 'stroke-opacity': .7 })); const a0 = [0.8, 0.8, -0.8][i]; dot(V.add(c, V.add(V.mul(u, r * Math.cos(a0)), V.mul(w, r * Math.sin(a0)))), col, 'M-5 2A5.500 5.500 0 1 1 4 4M4 4l3-3M4 4L.5 1.500', { turn: d, c, r }, ['Turn forward', 'Turn sideways', 'Turn around'][i]); });
  if (S.tool === 'size') { const base = [c[0], c[1], b[0][2]]; AX.forEach(([col, d], i) => { const from = i === 2 ? [c[0], c[1], b[1][2]] : [i === 0 ? b[1][0] : c[0], i === 1 ? b[1][1] : c[1], b[0][2]]; const to = V.add(from, V.mul(d, reach * 0.6)); const p = at(from), q = at(to); g.append(sv('line', { x1: p[0], y1: p[1], x2: q[0], y2: q[1], stroke: col, 'stroke-width': 3 })); dot(to, col, 'M-4 -4h8v8h-8z', (t, l0) => { let n = Math.max(0.5, s[i] + t * (i === 2 ? 1 : 2)); if (S.set.snap) n = Math.max(0.5, Math.round(n)); const k = [1, 1, 1]; k[i] = n / Math.max(s[i], 1e-3); l0.forEach(([p, o]) => Object.assign(p, clone(o))); scale(l0.map(q => q[0]), k, base); return `${Math.round(n * 10) / 10} mm`; }, ['Width', 'Depth', 'Height'][i]); e_axis(d); }); const d = V.unit([1, -1, 0]); dot([b[1][0] + 10 * px, b[0][1] - 10 * px, b[0][2]], 'var(--main)', 'M-4 4L4 -4M4 -4h-4M4 -4v4M-4 4h4M-4 4v-4', (t, l0) => { const w = Math.hypot(s[0], s[1]) || 1; const k = Math.max(0.02, 1 + t * 2 / w); l0.forEach(([p, o]) => Object.assign(p, clone(o))); scale(l0.map(q => q[0]), [k, k, k], base); return `${Math.round(k * 100)} %`; }, 'Everything larger or smaller'); e_axis(d); }
  function e_axis(d) { const e = g.lastChild; e.dataset.d = d.join(); e.dataset.p = c.join(); }
}
/** Dragging a handle: along an arrow, or around a ring. */
function hold(ev, f) {
  ev.preventDefault(); ev.stopPropagation(); const e = ev.currentTarget; e.setPointerCapture(ev.pointerId); mark(); const [x0, y0] = pos(ev); const l0 = chosen().map(p => [p, clone(p)]); holding = e; const tip = $('#hint'); let say = '';
  let calc; if (f.turn) { const c2 = view.toScreen(f.c); const toEye = V.dot(V.sub(view.eye(), f.c), f.turn) > 0 ? -1 : 1; let last = Math.atan2(y0 - c2[1], x0 - c2[0]), sum = 0; const flat = Math.abs(V.dot(V.unit(V.sub(view.eye(), f.c)), f.turn)) < 0.25; calc = (x, y) => { if (flat) sum = (Math.abs(f.turn[2]) ? (x - x0) : (y - y0) + (x - x0)) * 0.01 * (Math.abs(f.turn[2]) ? 1 : toEye); else { const a = Math.atan2(y - c2[1], x - c2[0]); let d = a - last; if (d > Math.PI) d -= 2 * Math.PI; if (d < -Math.PI) d += 2 * Math.PI; sum += d * toEye; last = a; } let deg = sum * 180 / Math.PI; if (S.set.snap) deg = Math.round(deg / 5) * 5; l0.forEach(([p, o]) => { p.pos = [...o.pos]; p.rot = [...o.rot]; }); spin(l0.map(q => q[0]), f.turn, deg * Math.PI / 180, f.c); return `${Math.round(deg)}°`; }; }
  else { const d = e.dataset.d.split(',').map(Number), p = e.dataset.p.split(',').map(Number), a = view.toScreen(p), b = view.toScreen(V.add(p, V.mul(d, 10))), u = [(b[0] - a[0]) / 10, (b[1] - a[1]) / 10], n = u[0] * u[0] + u[1] * u[1]; calc = (x, y) => f(n < 0.002 ? -(y - y0) * 0.3 : ((x - x0) * u[0] + (y - y0) * u[1]) / n, l0); }
  const mv = q => { const [x, y] = pos(q); say = calc(x, y); tip.className = ''; tip.textContent = say; if (!f.turn) e.setAttribute('transform', `translate(${x} ${y})`); raw = true; paint(); }; const done = () => { e.removeEventListener('pointermove', mv); holding = null; if (!say) S.undo.pop(); else if (f.turn) drop(things(chosen())); else if (S.tool === 'size') settle(chosen()); panel(); sync(); }; e.addEventListener('pointermove', mv); e.addEventListener('pointerup', done, { once: true }); e.addEventListener('pointercancel', done, { once: true });
}

// ---- getting it out
const safe = n => (n || 'Maker').replace(/[\\/:*?"<>|\u0000-\u001f]+/g, ' ').trim().slice(0, 60) || 'Maker';
const picture64 = () => { const c = view.picture(512, 512, true); return c.toDataURL('image/png').split(',')[1]; };
export async function file(kind) { const ext = { '3mf': '.3mf', stl: '.stl', obj: '.obj', gcode: '.gcode', print: '.gcode.3mf' }[kind]; if (!S.png) S.png = picture64(); const r = await engine('file', { kind, project: S.p, name: safe(S.p.name), printer: S.set.printer, png: /3mf|print/.test(kind) ? S.png : '' }); return { name: safe(S.p.name) + ext, bytes: r.bytes }; }
async function out(kind, how) { try { S.png = S.mode === 'print' ? S.png : picture64(); const f = await file(kind); const r = await host.save(f.name, f.bytes, how); if (r && how !== 'share') toast(host.kind === 'web' ? `${f.name} is in your downloads.` : typeof r === 'object' && r.where ? `Saved: ${r.where}` : 'Saved.'); } catch (e) { toast(e.message); } }
function files() { const b = (t, s, f) => h('button', { class: 'start', onclick: () => { close(); f(); } }, icon('save'), h('span', {}, h('b', {}, t), h('span', { class: 'small' }, s))); const close = sheet('Save as a file', b('3MF', 'For Bambu Studio and other slicers. Keeps colours.', () => out('3mf')), b('STL', 'The shape alone. Every 3D program opens it.', () => out('stl')), b('OBJ', 'For Blender and other 3D programs.', () => out('obj')), b('Maker project', 'To go on working on another device.', async () => { const p = JSON.stringify({ maker: 1, name: S.p.name, parts: parts(), idea: S.p.idea }); try { const r = await host.save(safe(S.p.name) + '.maker', new TextEncoder().encode(p).buffer); if (r) toast('Saved.'); } catch (e) { toast(e.message); } })); }

// ---- printing
const QUALITY = { fast: ['Fast', 0.28], normal: ['Normal', 0.2], fine: ['Fine', 0.12] }, STRONG = { light: ['Light', 2, 8, 4, 3], normal: ['Normal', 2, 15, 5, 3], strong: ['Strong', 4, 35, 6, 5], solid: ['Solid', 4, 100, 6, 5] };
function settings() { const q = QUALITY[S.set.quality], s = STRONG[S.set.strength], m = S.set.more; const base = { layer: q[1], first: Math.max(0.2, Math.min(q[1], 0.24)), line: 0.42, walls: s[1], fill: s[2], top: Math.round(s[3] * 0.2 / q[1]), bottom: Math.round(s[4] * 0.2 / q[1]), pattern: 'gyroid', support: S.set.support === 'on' || S.set.support === 'auto' && !!S.over, angle: 45, brim: 0, foot: 0.1, seam: 'back' }; return { ...base, ...m }; }
const machine = () => ({ printer: S.set.printer, material: S.set.material, price: S.set.price, ...(S.set.heat || {}) });
export async function toPrint() {
  if (S.ideaError) return toast(S.ideaError); if (!parts().length) return toast('The plate is empty.'); S.from = S.mode; clearTimeout(kt); S.sel.clear(); raw = false; paint(); S.png = picture64(); if (!S.undo.length && S.mode === 'idea') mark(); keepSoon(); S.cost = null; S.over = false; open('print'); frame(true); prepare(true);
}
let pt = 0;
async function prepare(first) {
  const t = ++pt; S.cost = null; S.why = ''; panel(); busyText = 'Preparing the print';
  try {
    let r = await engine('slice', { project: S.p, settings: settings(), machine: machine() }); if (t !== pt) return;
    if (S.set.support === 'auto') { const need = r.found.overhang > 14; if (need !== !!S.over) { S.over = need; r = await engine('slice', { project: S.p, settings: settings(), machine: machine() }); if (t !== pt) return; } }
    if (S.mode !== 'print') return; S.cost = r.cost; S.found = r.found; S.ready = r.ready; S.why = r.why; view.palette = new Float32Array([['#1d8a99', '#6cc3cf', '#e85d75', '#f2b134', '#f6c85f', '#7b6cf6', '#f08a5d', '#a9b6bd', '#c9d2d7'].map(rgb)].flat(2)); view.setLines(new Float32Array(r.bytes)); S.lay = r; layerBar(r); panel();
  } catch (e) { if (t !== pt) return; S.why = e.message; panel(); } finally { busyText = ''; }
}
function layerBar(r) { const n = r.heights.length; const e = $('#layers'); e.hidden = false; const lab = h('span', {}, ''); const set = i => { view.lines.to = r.layers[i]; view.lines.top = i < n ? r.heights[i - 1] : 1e9; view.dirty = true; lab.textContent = `${r.heights[i - 1].toFixed(1)} mm`; }; const s = h('input', { type: 'range', min: '1', max: String(n), 'aria-label': 'Height of the preview', oninput: e => set(+e.target.value) }); s.value = n; e.replaceChildren(lab, s); set(n); }
let pp; const again = () => { keepSet(); clearTimeout(pp); pp = setTimeout(() => prepare(), 250); };
function printPanel() {
  const p = printer(), m = cat.materials.find(q => q.id === S.set.material), c = S.cost, o = []; const now = settings();
  o.push(h('div', { class: 'cost' }, [[c ? time(c.seconds) : '…', 'Time'], [c ? `${Math.max(1, Math.round(c.grams))} g` : '…', 'Filament'], [c ? c.price.toFixed(2) : '…', 'Cost']].map(([v, t]) => h('div', {}, h('b', {}, v), t))));
  if (S.why) o.push(h('p', { class: 'note' }, S.why)); if (c && S.over && S.set.support === 'auto') o.push(h('p', { class: 'note good' }, 'Some parts hang in the air, so Maker added supports. Break them off after printing.')); if (c && S.found.contact < 60 && S.found.height > 25 && !now.brim) o.push(h('p', { class: 'note' }, 'It stands on a small foot and may fall over. ', h('button', { onclick: () => { S.set.more.brim = 5; again(); } }, 'Add a brim'))); if (m.id !== 'PLA' && ['ASA', 'ABS'].includes(m.id) && !p.closed) o.push(h('p', { class: 'note' }, `${m.name} needs a closed printer. On the ${p.name} it will probably warp.`));
  const cols = new Set(parts().filter(q => !q.hole && !q.hidden).map(q => q.color)); if (cols.size > 1) o.push(h('p', { class: 'note good' }, `This has ${cols.size} colours. Bambu Studio prints them with an AMS. Straight from Maker it prints in one colour.`));
  o.push(h('div', { class: 'f' }, h('span', { class: 'l' }, 'Printer'), seg(S.set.printer, cat.printers.slice(0, 5).concat(cat.printers.slice(5)).map(q => [q.id, q.name]), v => { S.set.printer = v; view.bed = printer().bed; again(); })));
  o.push(h('div', { class: 'f' }, h('span', { class: 'l' }, 'Filament'), seg(S.set.material, cat.materials.map(q => [q.id, q.name]), v => { S.set.material = v; again(); }), h('span', { class: 'small' }, m.about)));
  o.push(h('div', { class: 'f' }, h('span', { class: 'l' }, 'Look'), seg(S.set.quality, Object.entries(QUALITY).map(([k, v]) => [k, v[0], `${v[1]} mm`]), v => { S.set.quality = v; delete S.set.more.layer; again(); }, true))); o.push(h('div', { class: 'f' }, h('span', { class: 'l' }, 'Strength'), seg(S.set.strength, Object.entries(STRONG).map(([k, v]) => [k, v[0], `${v[2]} % full`]), v => { S.set.strength = v; for (const k of ['walls', 'fill', 'top', 'bottom']) delete S.set.more[k]; again(); }, true)));
  o.push(h('div', { class: 'f' }, h('span', { class: 'l' }, 'Supports'), seg(S.set.support, [['auto', 'When needed'], ['on', 'Always'], ['off', 'Never']], v => { S.set.support = v; again(); })));
  const n = (k, label, min, max, step, unit = 'mm', type = 'mm') => control({ key: k, label, type, min, max, step, default: now[k], unit }, now[k], v => { S.set.more[k] = v; again(); }); const heat = (k, label, d, min, max, unit) => control({ key: k, label, type: 'mm', min, max, step: unit === '°C' ? 5 : 1, default: d, unit }, S.set.heat?.[k] || d, v => { S.set.heat = { ...S.set.heat, [k]: v }; again(); });
  const adv = more('All settings', S.adv ?? false, n('layer', 'Layer height', 0.08, 0.32, 0.02), n('walls', 'Walls', 1, 10, 1, '', 'count'), n('fill', 'Filling', 0, 100, 1, '%'), h('div', { class: 'f' }, h('span', { class: 'l' }, 'Filling pattern'), seg(now.pattern, [['gyroid', 'Gyroid'], ['grid', 'Grid'], ['lines', 'Lines']], v => { S.set.more.pattern = v; again(); })), n('top', 'Layers on top', 0, 20, 1, '', 'count'), n('bottom', 'Layers below', 0, 20, 1, '', 'count'), n('line', 'Line width', 0.36, 0.7, 0.01), n('brim', 'Brim', 0, 15, 1), n('angle', 'Supports from this slope (degrees)', 20, 80, 5, ''), n('foot', 'Shrink the first layer', 0, 0.4, 0.05), h('div', { class: 'f' }, h('span', { class: 'l' }, 'Seam'), seg(now.seam, [['back', 'At the back'], ['near', 'Shortest way']], v => { S.set.more.seam = v; again(); })), heat('nozzle', 'Nozzle', m.nozzle, 180, 300, '°C'), heat('bed', 'Plate', m.bed, 0, 110, '°C'), heat('speed', 'Speed', 100, 20, 160, '%'), heat('flow', 'Flow', 98, 80, 120, '%'), control({ key: 'price', label: 'Price of 1 kg', type: 'mm', min: 5, max: 100, step: 1, default: 20, unit: '' }, S.set.price, v => { S.set.price = v; again(); }), toggle('Measure the plate first', S.set.heat?.level ?? true, v => { S.set.heat = { ...S.set.heat, level: v }; again(); }), h('button', { class: 'go second full', onclick: () => { S.set.more = {}; S.set.heat = {}; again(); panel(); } }, 'Back to the normal settings')); adv.addEventListener('toggle', () => S.adv = adv.open); o.push(adv);
  o.push(h('div', { class: 'foot' }, printButtons(p, c))); return o;
}
function printButtons(p, c) {
  const st = printerState(); const b = [];
  if (host.kind === 'windows') { b.push(h('button', { class: 'go', onclick: studio }, icon('print'), 'Print with Bambu Studio')); b.push(h('button', { class: 'go second', onclick: ways }, 'Other ways')); }
  else if (st?.on && p.direct) { b.push(h('button', { class: 'go', disabled: !c || !S.ready, onclick: () => sendPrint(file, S.cost, p, S.set.material, S.set.heat?.level ?? true) }, icon('print'), 'Print now')); b.push(h('button', { class: 'go second', onclick: ways }, 'Other ways')); }
  else b.push(h('button', { class: 'go', onclick: ways }, icon('print'), 'Print')); return b;
}
async function studio() { try { toast('Opening Bambu Studio…'); const f = await file('3mf'); const id = await host.put(f.name, f.bytes); const r = await host.call('studio', { file: id }); if (!r.opened) { const close = sheet('Bambu Studio is not on this PC', h('p', {}, 'It is free and made by Bambu Lab. Install it once, then press Print again. Your model comes over with colours and in the right place.'), h('div', { class: 'acts' }, h('button', { class: 'go', onclick: () => { host.call('web', { to: 'studio' }); close(); } }, 'Get Bambu Studio'), h('button', { class: 'go second', onclick: () => { close(); out('3mf'); } }, 'Save the file instead'))); } } catch (e) { toast(e.message); } }
function ways() {
  const p = printer(), st = printerState(); const way = (i, t, s, f, off) => h('button', { class: 'start', disabled: off, onclick: () => { close(); f(); } }, icon(i), h('span', {}, h('b', {}, t), h('span', { class: 'small' }, s))); const l = [];
  if (host.kind === 'windows') l.push(way('cube', 'Bambu Studio', 'The safest way. Colours work, every Bambu printer works.', studio));
  if (host.kind !== 'web' && p.direct) l.push(way('printer', st?.on ? `Straight to ${st.name || 'the printer'}` : 'Straight to my printer', 'Experimental. Over your Wi-Fi, without a PC. Needs Developer Mode on the printer.', () => st?.on ? S.ready ? sendPrint(file, S.cost, p, S.set.material, S.set.heat?.level ?? true) : toast(S.why || 'Wait until the print is prepared.') : printerSheet()));
  if (host.kind === 'windows' && p.direct) l.push(way('share', 'Bambu Connect', 'Experimental. Sends the finished print through Bambu’s own small program.', async () => { try { if (!S.ready) return toast(S.why || 'Wait until the print is prepared.'); const f = await file('print'); const id = await host.put(f.name, f.bytes); await host.call('connect', { file: id }); } catch (e) { toast(e.message); } }));
  if (host.kind === 'android') l.push(way('share', 'Send the model to my PC', 'As a 3MF file, by mail, Drive or anything else. Open it in Bambu Studio.', () => out('3mf', 'share')));
  l.push(way('save', 'Save the model (3MF)', 'For Bambu Studio on any computer.', () => out('3mf'))); if (p.direct) l.push(way('save', 'Save the finished print', 'Experimental. For a memory card in the printer.', () => S.ready ? out('print') : toast(S.why || 'Wait until the print is prepared.')));
  const close = sheet('How do you want to print?', l);
}
function guide() { sheet('How it works', h('ol', { class: 'steps' }, h('li', {}, h('b', {}, 'Choose something. '), 'A name tag, a box, a hook. Type your text and move the sliders.'), h('li', {}, h('b', {}, 'Look at it. '), 'Drag to turn it around. Pinch or scroll to zoom.'), h('li', {}, h('b', {}, 'Press Print. '), 'Maker picks good settings and shows time and cost.'), h('li', {}, h('b', {}, 'Send it. '), 'With Bambu Studio on a PC, or straight to your printer.'), h('li', {}, h('b', {}, 'Wait until the plate is cool, '), 'then bend it a little. The print pops off.')), h('h3', {}, 'Make your own'), h('p', {}, 'Start empty and tap Add. Put a second shape into the first one and make it a Hole: it cuts itself out. Reshape twists, bends and copies things. Sculpt works like clay.'), h('p', { class: 'small' }, `Keys on a PC: A add, G move, R turn, S size, B sculpt, F look at it, Ctrl+Z undo, Ctrl+D copy. Maker ${cat.version}. Not made by Bambu Lab.`)); }

// ---- start
async function start() {
  try { view = new View($('#view')); } catch { $('#home').replaceChildren(h('div', { class: 'wide' }, h('h1', {}, 'The 3D view does not start'), h('p', {}, 'Update the graphics driver or the Android WebView, then open Maker again.'))); return; }
  cat = await engine('catalog'); stage(); onPrinter(model => { if (model && cat.printers.some(p => p.id === model) && model !== S.set.printer) { S.set.printer = model; keepSet(); view.bed = printer().bed; if (S.mode === 'print') prepare(); } if (S.mode === 'print') panel(); }); addEventListener('resize', () => { view.dirty = true; }); matchMedia('(prefers-color-scheme: dark)').addEventListener('change', () => view.dirty = true); addEventListener('visibilitychange', () => { if (document.hidden && S.mode !== 'home') keepNow(); });
  window.maker = { S, view, engine, idea, begin, open, toPrint, frame, sync, home, parts, add }; window.__back = () => { if ($('#over').childElementCount) { document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' })); return true; } if (S.mode === 'home') return false; $('#bar button').click(); return true; };
  await home(); document.body.dataset.ready = '1'; window.__say = toast; window.__file = async (name, url) => { const r = await fetch(url); if (r.ok) dropped({ name, arrayBuffer: () => r.arrayBuffer() }); }; if (host.kind !== 'web') host.call('ready').then(r => r?.open && window.__file(r.open, 'incoming')).catch(() => {});
}
start();
