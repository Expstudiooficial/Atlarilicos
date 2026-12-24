// Runs the Rust engine beside the screen, so that dragging stays smooth while it works.
let wasm, e;
async function load() { if (!wasm) wasm = await WebAssembly.compile(await (await fetch('engine.wasm')).arrayBuffer()); e = (await WebAssembly.instantiate(wasm, {})).exports; }
const put = (b) => { const p = e.space(b.length); new Uint8Array(e.memory.buffer, p, b.length).set(b); return p; };
let ready = load();
onmessage = async ({ data: { id, call, args, file } }) => {
  try {
    await ready;
    if (file) { const b = new Uint8Array(file); e.give(put(b), b.length); }
    const q = new TextEncoder().encode(JSON.stringify({ call, with: args || {} }));
    const n = e.call(put(q), q.length);
    const a = JSON.parse(new TextDecoder().decode(new Uint8Array(e.memory.buffer, e.answer(), n).slice()));
    if (a.error) return postMessage({ id, error: a.error });
    const bytes = new Uint8Array(e.memory.buffer, e.bytes(), e.bytes_len()).slice().buffer;
    postMessage({ id, ok: a.ok, bytes }, [bytes]);
  } catch (x) {
    let why = ''; try { why = new TextDecoder().decode(new Uint8Array(e.memory.buffer, e.why(), e.why_len()).slice()); } catch {}
    console.error('engine', call, x, why);
    // A crash leaves the engine in an unknown state. A fresh one takes its place.
    ready = load();
    postMessage({ id, error: 'That was too much for this shape. The last step was not done.' });
  }
};
