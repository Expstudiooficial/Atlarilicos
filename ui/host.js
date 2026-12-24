// What only the machine around the page can do: files, Bambu Studio, and talking to printers.
let n = 0; const waiting = new Map(); const ears = [];
export const kind = window.MakerHost ? 'android' : window.ipc ? 'windows' : 'web';
window.__host = (id, a) => { if (id === 0) return ears.forEach(f => f(a)); const w = waiting.get(id); waiting.delete(id); if (w) a.error ? w[1](new Error(a.error)) : w[0](a.ok); };
export const call = (name, args = {}) => { if (kind === 'web') return Promise.reject(new Error('This needs the Maker app.')); return new Promise((ok, no) => { waiting.set(++n, [ok, no]); const m = JSON.stringify({ id: n, call: name, with: args }); kind === 'android' ? window.MakerHost.call(m) : window.ipc.postMessage(m); }); };
export const listen = f => ears.push(f);
export const base64 = b => { const u = new Uint8Array(b); let s = ''; for (let i = 0; i < u.length; i += 0x8000) s += String.fromCharCode(...u.subarray(i, i + 0x8000)); return btoa(s); };
/** Saves a file where the person wants it. */
export async function save(name, bytes, how = 'save') {
  if (kind === 'web') { const a = document.createElement('a'); a.href = URL.createObjectURL(new Blob([bytes])); a.download = name; a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 5000); return true; }
  // Large files go over in pieces.
  const b = base64(bytes), step = 900000; const { file } = await call('file.begin', { name, size: bytes.byteLength }); for (let i = 0; i < b.length; i += step) await call('file.more', { file, data: b.slice(i, i + step) }); return call('file.' + how, { file });
}
export const put = async (name, bytes) => { const b = base64(bytes), step = 900000; const { file } = await call('file.begin', { name, size: bytes.byteLength }); for (let i = 0; i < b.length; i += step) await call('file.more', { file, data: b.slice(i, i + step) }); return file; };
export const pick = accept => new Promise(ok => { const i = document.createElement('input'); i.type = 'file'; if (accept) i.accept = accept; i.onchange = () => ok(i.files[0] || null); i.oncancel = () => ok(null); i.click(); });
