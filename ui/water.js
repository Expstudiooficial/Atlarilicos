// The small movements of the water look. Everything works without them.
const calm = matchMedia("(prefers-reduced-motion: reduce)");
addEventListener("pointerdown", (e) => {
  const b = e.target.closest?.(".start, .go, .ib, .tool, .chip, .shape"); if (!b || b.disabled || calm.matches) return;
  const r = b.getBoundingClientRect();
  for (let i = 0; i < 2; i++) { const o = document.createElement("span"); o.className = "ring"; o.ariaHidden = "true"; o.style.left = `${e.clientX - r.left}px`; o.style.top = `${e.clientY - r.top}px`; b.append(o); setTimeout(() => o.remove(), 1200); }
}, { passive: true });
// How far each river reaches. The app also moves sliders by itself, so this looks again now and then.
function reach(s) { const a = +s.min || 0, z = s.max === "" ? 100 : +s.max, p = z > a ? (s.value - a) / (z - a) : 0, v = `calc(${(p * 100).toFixed(2)}% + ${(15 - p * 30).toFixed(1)}px)`; if (s.at !== v) { s.at = v; s.style.setProperty("--at", v); } }
const all = () => document.querySelectorAll("input[type=range]").forEach(reach);
addEventListener("input", (e) => { if (e.target.type === "range") reach(e.target); }, true);
new MutationObserver(all).observe(document.body, { childList: true, subtree: true }); setInterval(() => { if (!document.hidden) all(); }, 400); all();
