// Projects stay on this device.
let db; const open = () => db ||= new Promise((ok, no) => { const r = indexedDB.open('maker', 1); r.onupgradeneeded = () => { r.result.createObjectStore('projects', { keyPath: 'id' }); r.result.createObjectStore('things'); }; r.onsuccess = () => ok(r.result); r.onerror = () => no(r.error); });
const go = async (s, m, f) => { const t = (await open()).transaction(s, m); const r = f(t.objectStore(s)); return new Promise((ok, no) => { t.oncomplete = () => ok(r?.result); t.onerror = () => no(t.error); }); };
export const all = async () => (await go('projects', 'readonly', s => s.getAll()).catch(() => []) || []).sort((a, b) => b.time - a.time);
export const put = p => go('projects', 'readwrite', s => s.put(p)).catch(e => console.warn(e));
export const get = id => go('projects', 'readonly', s => s.get(id));
export const kill = id => go('projects', 'readwrite', s => s.delete(id));
export const load = (k, d) => { try { return JSON.parse(localStorage.getItem(k)) ?? d; } catch { return d; } };
export const keep = (k, v) => { try { localStorage.setItem(k, JSON.stringify(v)); } catch {} };
