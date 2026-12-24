// The 3D view: bodies, plate, shadow and printed lines. Plain WebGL 2, no libraries.
export const M = {
  mul(a, b) { const o = new Float32Array(16); for (let c = 0; c < 4; c++) for (let r = 0; r < 4; r++) o[c * 4 + r] = a[r] * b[c * 4] + a[4 + r] * b[c * 4 + 1] + a[8 + r] * b[c * 4 + 2] + a[12 + r] * b[c * 4 + 3]; return o; },
  persp(f, asp, n, fr) { const t = 1 / Math.tan(f / 2); return new Float32Array([t / asp, 0, 0, 0, 0, t, 0, 0, 0, 0, (fr + n) / (n - fr), -1, 0, 0, 2 * fr * n / (n - fr), 0]); },
  look(e, c, u) { const z = V.unit(V.sub(e, c)), x = V.unit(V.cross(u, z)), y = V.cross(z, x); return new Float32Array([x[0], y[0], z[0], 0, x[1], y[1], z[1], 0, x[2], y[2], z[2], 0, -V.dot(x, e), -V.dot(y, e), -V.dot(z, e), 1]); },
  // Column-major from position, turns in degrees (x, then y, then z) and size: the same order as in the engine.
  place(p, r, s) { const m = R.of(r); return new Float32Array([m[0] * s[0], m[3] * s[0], m[6] * s[0], 0, m[1] * s[1], m[4] * s[1], m[7] * s[1], 0, m[2] * s[2], m[5] * s[2], m[8] * s[2], 0, p[0], p[1], p[2], 1]); },
  at(m, p) { const w = m[3] * p[0] + m[7] * p[1] + m[11] * p[2] + m[15]; return [0, 1, 2].map(i => (m[i] * p[0] + m[4 + i] * p[1] + m[8 + i] * p[2] + m[12 + i]) / w); },
  id: new Float32Array([1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1]),
  inv(m) { const a = new Float64Array(32); for (let i = 0; i < 4; i++) { for (let j = 0; j < 4; j++) a[i * 8 + j] = m[j * 4 + i]; a[i * 8 + 4 + i] = 1; } for (let c = 0; c < 4; c++) { let p = c; for (let r = c + 1; r < 4; r++) if (Math.abs(a[r * 8 + c]) > Math.abs(a[p * 8 + c])) p = r; for (let k = 0; k < 8; k++) { const t = a[c * 8 + k]; a[c * 8 + k] = a[p * 8 + k]; a[p * 8 + k] = t; } const d = a[c * 8 + c] || 1e-20; for (let k = 0; k < 8; k++) a[c * 8 + k] /= d; for (let r = 0; r < 4; r++) if (r !== c) { const f = a[r * 8 + c]; for (let k = 0; k < 8; k++) a[r * 8 + k] -= f * a[c * 8 + k]; } } const o = new Float32Array(16); for (let i = 0; i < 4; i++) for (let j = 0; j < 4; j++) o[j * 4 + i] = a[i * 8 + 4 + j]; return o; },
};
export const V = { add: (a, b) => [a[0] + b[0], a[1] + b[1], a[2] + b[2]], sub: (a, b) => [a[0] - b[0], a[1] - b[1], a[2] - b[2]], mul: (a, k) => [a[0] * k, a[1] * k, a[2] * k], dot: (a, b) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2], cross: (a, b) => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]], len: a => Math.hypot(...a), unit: a => { const l = Math.hypot(...a) || 1; return [a[0] / l, a[1] / l, a[2] / l]; } };
export const R = { // 3 x 3 turns, row by row
  of(r) { const [x, y, z] = r.map(d => d * Math.PI / 180), [sx, cx, sy, cy, sz, cz] = [Math.sin(x), Math.cos(x), Math.sin(y), Math.cos(y), Math.sin(z), Math.cos(z)]; return [cy * cz, sx * sy * cz - cx * sz, cx * sy * cz + sx * sz, cy * sz, sx * sy * sz + cx * cz, cx * sy * sz - sx * cz, -sy, sx * cy, cx * cy]; },
  mul(a, b) { const o = []; for (let i = 0; i < 3; i++) for (let j = 0; j < 3; j++) o.push(a[i * 3] * b[j] + a[i * 3 + 1] * b[3 + j] + a[i * 3 + 2] * b[6 + j]); return o; },
  at: (m, p) => [0, 3, 6].map(i => m[i] * p[0] + m[i + 1] * p[1] + m[i + 2] * p[2]),
  deg(m) { const c = v => Math.max(-1, Math.min(1, v)), y = Math.asin(-c(m[6])); const k = Math.abs(m[6]) < 0.99999; return [k ? Math.atan2(m[7], m[8]) : 0, y, k ? Math.atan2(m[3], m[0]) : Math.atan2(-m[1], m[4])].map(v => Math.round(v * 180 / Math.PI * 1000) / 1000); },
  about(u, a) { const [x, y, z] = V.unit(u), c = Math.cos(a), s = Math.sin(a), t = 1 - c; return [t * x * x + c, t * x * y - s * z, t * x * z + s * y, t * x * y + s * z, t * y * y + c, t * y * z - s * x, t * x * z - s * y, t * y * z + s * x, t * z * z + c]; },
};
export const rgb = h => { const n = parseInt((h || '#ffffff').slice(1, 7), 16) || 0; return [n >> 16 & 255, n >> 8 & 255, n & 255].map(v => Math.pow(v / 255, 2.2)); };

const BODY_V = `#version 300 es
layout(location=0) in vec3 p; layout(location=1) in vec3 n; uniform mat4 vp, m; uniform mat3 nm; out vec3 N, W; void main(){ vec4 w=m*vec4(p,1.); W=w.xyz; N=nm*n; gl_Position=vp*w; }`;
const BODY_F = `#version 300 es
precision highp float; in vec3 N, W; uniform vec3 color, eye; uniform float glow, alpha, dark; out vec4 o;
void main(){ vec3 n=normalize(N), v=normalize(eye-W); if(dot(n,v)<0.) n=-n;
 vec3 key=normalize(vec3(-.45,-.6,.9)), side=normalize(vec3(.8,.25,.35));
 float a=max(dot(n,key),0.), b=max(dot(n,side),0.), up=n.z*.5+.5;
 vec3 sky=mix(vec3(.30,.31,.34),vec3(.62,.65,.70),up);
 vec3 c=color*(sky*.72+vec3(1.,.97,.93)*a*.78+vec3(.75,.85,1.)*b*.22);
 vec3 h=normalize(key+v); float s=pow(max(dot(n,h),0.),42.)*.20+pow(1.-max(dot(n,v),0.),4.)*.16; c+=s*vec3(1.);
 c=mix(c,vec3(.05,.65,.75),glow*(.16+.6*pow(1.-max(dot(n,v),0.),2.5)));
 o=vec4(pow(c,vec3(1./2.2)),alpha); }`;
const PLATE_V = `#version 300 es
layout(location=0) in vec2 p; uniform mat4 vp; uniform vec2 size; out vec2 u; void main(){ u=p*(size*.5+60.); gl_Position=vp*vec4(u,-.02,1.); }`;
const PLATE_F = `#version 300 es
precision highp float; in vec2 u; uniform vec2 size; uniform vec3 paper, ink; uniform sampler2D sh; uniform vec4 box; uniform float soft; out vec4 o;
float line(vec2 q,float s,float w){ vec2 g=abs(fract(q/s-.5)-.5)*s; vec2 f=fwidth(q); vec2 a=1.-smoothstep(vec2(0.),f*w,g); return max(a.x,a.y)*clamp(1.5-max(f.x,f.y)/s*4.,0.,1.); }
void main(){ vec2 h=size*.5; vec2 d=abs(u)-h+4.; float e=length(max(d,0.))+min(max(d.x,d.y),0.)-4.; float in_=1.-smoothstep(-.4,.4,e);
 float g=line(u,10.,1.2)*.16+line(u,50.,1.4)*.22; vec3 c=mix(paper,ink,g); float rim=1.-smoothstep(0.,1.2,abs(e)); c=mix(c,ink,rim*.45);
 vec2 s=(u-box.xy)/(box.zw-box.xy); float k=0.; if(s.x>0.&&s.x<1.&&s.y>0.&&s.y<1.) k=texture(sh,s).r; 
 float fall=smoothstep(26.,0.,e)*.10; float a=in_; o=vec4(mix(c,vec3(.03,.06,.10),k*soft),a); if(a<.5) o=vec4(vec3(.03,.06,.10),max(fall,k*soft*.8)*(1.-smoothstep(20.,55.,e))); }`;
const DEEP_V = `#version 300 es
layout(location=0) in vec3 p; uniform mat4 vp, m; out float z; void main(){ vec4 w=m*vec4(p,1.); z=w.z; gl_Position=vp*w; }`;
const DEEP_F = `#version 300 es
precision highp float; in float z; out vec4 o; void main(){ o=vec4(exp(-max(z,0.)/9.),0.,0.,1.); }`;
const BLUR_V = `#version 300 es
layout(location=0) in vec2 p; out vec2 u; void main(){ u=p*.5+.5; gl_Position=vec4(p,0.,1.); }`;
const BLUR_F = `#version 300 es
precision highp float; in vec2 u; uniform sampler2D t; uniform vec2 d; out vec4 o; void main(){ float s=0.,w=0.; for(int i=-7;i<=7;i++){ float k=exp(-float(i*i)/22.); s+=texture(t,u+d*float(i)).r*k; w+=k; } o=vec4(s/w,0.,0.,1.); }`;
const LINE_V = `#version 300 es
layout(location=0) in vec2 c; layout(location=1) in vec4 ab; layout(location=2) in vec4 zwhk; uniform mat4 vp; uniform vec3 pal[9]; uniform float top; out vec3 N, C, W; out float T;
void main(){ vec2 a=ab.xy,b=ab.zw; vec2 d=b-a; float l=length(d); d=l>1e-5?d/l:vec2(1.,0.); vec2 s=vec2(-d.y,d.x); float an=c.y*6.2831853; float w=zwhk.y*.5,h=zwhk.z*.5; vec2 q=mix(a-d*w*.6,b+d*w*.6,c.x); vec3 p=vec3(q+s*cos(an)*w,zwhk.x-h+sin(an)*h); N=normalize(vec3(s*cos(an)/w,sin(an)/h)); C=pal[int(zwhk.w+.5)]; T=zwhk.x>top-.001?1.:0.; W=p; gl_Position=vp*vec4(p,1.); }`;
const LINE_F = `#version 300 es
precision highp float; in vec3 N, C, W; in float T; uniform vec3 eye; out vec4 o; void main(){ vec3 n=normalize(N), v=normalize(eye-W); float a=max(dot(n,normalize(vec3(-.45,-.6,.9))),0.); float s=pow(max(dot(n,normalize(normalize(vec3(-.45,-.6,.9))+v)),0.),30.)*.18; vec3 c=C*(.42+.5*(n.z*.5+.5)*.6+a*.6)+s; c=mix(c*.86,c*1.06,T); o=vec4(pow(c,vec3(1./2.2)),1.); }`;

export class View {
  constructor(canvas) {
    this.c = canvas; const g = this.g = canvas.getContext('webgl2', { antialias: true, alpha: true, premultipliedAlpha: false }); if (!g) throw new Error('no webgl');
    this.kept = new Set(); this.lost = 0; this.setup();
    // Graphics can go away for a moment: after sleep, a driver update, or on a weak machine. Then everything is sent again, and what is hard for weak machines is left out.
    canvas.addEventListener('webglcontextlost', e => { e.preventDefault(); this.lost++; this.away = true; });
    canvas.addEventListener('webglcontextrestored', () => { this.away = false; if (this.lost > 1) this.plain = true; this.setup(); for (const o of this.kept) Object.assign(o, this.upload(o.f)); if (this.lines) { const { from, to, top, f } = this.lines; this.lines = null; this.setLines(f); Object.assign(this.lines, { from, to, top }); } this.dirty = true; });
    this.items = []; this.lines = null; this.bed = [256, 256, 256]; this.cam = { yaw: -0.65, tilt: 0.62, far: 380, at: [0, 0, 20] }; this.goal = null; this.dirty = true; this.after = () => {};
    const loop = t => { requestAnimationFrame(loop); if (this.goal) { const c = this.cam, q = this.goal; let d = 0; for (const k of ['yaw', 'tilt', 'far']) { const e = q[k] - c[k]; c[k] += e * 0.2; d += Math.abs(e) / (k === 'far' ? 100 : 1); } for (let i = 0; i < 3; i++) { const e = q.at[i] - c.at[i]; c.at[i] += e * 0.2; d += Math.abs(e) / 50; } if (d < 0.002) this.goal = null; this.dirty = true; } const w = Math.round(this.c.clientWidth * Math.min(devicePixelRatio, 2)), h = Math.round(this.c.clientHeight * Math.min(devicePixelRatio, 2)); if (w && h && (w !== this.c.width || h !== this.c.height)) { this.c.width = w; this.c.height = h; this.dirty = true; } if (this.dirty && w && h && !this.away) { this.dirty = false; this.draw(); this.after(); } }; requestAnimationFrame(loop);
  }
  setup() {
    const g = this.g; const make = (v, f) => { const p = g.createProgram(); for (const [t, s] of [[g.VERTEX_SHADER, v], [g.FRAGMENT_SHADER, f]]) { const o = g.createShader(t); g.shaderSource(o, s); g.compileShader(o); if (!g.getShaderParameter(o, g.COMPILE_STATUS)) throw new Error(g.getShaderInfoLog(o)); g.attachShader(p, o); } g.linkProgram(p); const u = {}; for (let i = 0; i < g.getProgramParameter(p, g.ACTIVE_UNIFORMS); i++) { const n = g.getActiveUniform(p, i).name; u[n.replace('[0]', '')] = g.getUniformLocation(p, n); } return { p, u }; };
    this.body = make(BODY_V, BODY_F); this.plate = make(PLATE_V, PLATE_F); this.deep = make(DEEP_V, DEEP_F); this.blur = make(BLUR_V, BLUR_F); this.line = make(LINE_V, LINE_F);
    this.quad = this.buffer(new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]), a => { g.enableVertexAttribArray(0); g.vertexAttribPointer(0, 2, g.FLOAT, false, 0, 0); });
    const ring = []; for (let i = 0; i <= 6; i++) ring.push(0, i / 6, 1, i / 6); this.tube = g.createBuffer(); g.bindBuffer(g.ARRAY_BUFFER, this.tube); g.bufferData(g.ARRAY_BUFFER, new Float32Array(ring), g.STATIC_DRAW);
    this.maps = [0, 1].map(() => { const t = g.createTexture(); g.bindTexture(g.TEXTURE_2D, t); g.texImage2D(g.TEXTURE_2D, 0, g.RGBA8, 512, 512, 0, g.RGBA, g.UNSIGNED_BYTE, null); for (const [k, v] of [[g.TEXTURE_MIN_FILTER, g.LINEAR], [g.TEXTURE_MAG_FILTER, g.LINEAR], [g.TEXTURE_WRAP_S, g.CLAMP_TO_EDGE], [g.TEXTURE_WRAP_T, g.CLAMP_TO_EDGE]]) g.texParameteri(g.TEXTURE_2D, k, v); const f = g.createFramebuffer(); g.bindFramebuffer(g.FRAMEBUFFER, f); g.framebufferTexture2D(g.FRAMEBUFFER, g.COLOR_ATTACHMENT0, g.TEXTURE_2D, t, 0); return { t, f }; }); g.bindFramebuffer(g.FRAMEBUFFER, null);
  }
  buffer(data, set) { const g = this.g, a = g.createVertexArray(); g.bindVertexArray(a); const b = g.createBuffer(); g.bindBuffer(g.ARRAY_BUFFER, b); g.bufferData(g.ARRAY_BUFFER, data, g.STATIC_DRAW); set(a); g.bindVertexArray(null); return { a, b }; }
  // Triangles with directions: x y z nx ny nz for every corner.
  solid(f) { const o = { ...this.upload(f), n: f.length / 6, f }; this.kept.add(o); return o; }
  upload(f) { const g = this.g; return this.buffer(f, () => { g.enableVertexAttribArray(0); g.vertexAttribPointer(0, 3, g.FLOAT, false, 24, 0); g.enableVertexAttribArray(1); g.vertexAttribPointer(1, 3, g.FLOAT, false, 24, 12); }); }
  drop(o) { if (o) { this.kept.delete(o); this.g.deleteVertexArray(o.a); this.g.deleteBuffer(o.b); } }
  setLines(f) { const g = this.g; if (this.lines) this.drop(this.lines); this.lines = null; if (f) { this.lines = this.buffer(f, () => { g.enableVertexAttribArray(1); g.vertexAttribPointer(1, 4, g.FLOAT, false, 32, 0); g.vertexAttribDivisor(1, 1); g.enableVertexAttribArray(2); g.vertexAttribPointer(2, 4, g.FLOAT, false, 32, 16); g.vertexAttribDivisor(2, 1); g.bindBuffer(g.ARRAY_BUFFER, this.tube); g.enableVertexAttribArray(0); g.vertexAttribPointer(0, 2, g.FLOAT, false, 0, 0); }); this.lines.f = f; this.lines.n = f.length / 8; this.lines.from = 0; this.lines.to = this.lines.n; this.lines.top = 1e9; } this.dirty = true; }
  eye() { const c = this.cam, s = Math.cos(c.tilt); return V.add(c.at, [Math.sin(c.yaw) * s * c.far, -Math.cos(c.yaw) * s * c.far, Math.sin(c.tilt) * c.far]); }
  matrix(w = this.c.width, h = this.c.height) { const c = this.cam; const wide = w / h; const f = wide < 1 ? 2 * Math.atan(Math.tan(0.31) / Math.max(wide, 0.55) * 0.75) : 0.62; return M.mul(M.persp(f, wide, Math.max(c.far / 100, 0.5), c.far * 8 + 800), M.look(this.eye(), c.at, [0, 0, 1])); }
  toScreen(p) { const q = M.at(this.vp || this.matrix(), p); return [(q[0] + 1) / 2 * this.c.clientWidth, (1 - q[1]) / 2 * this.c.clientHeight, q[2]]; }
  ray(x, y) { const i = M.inv(this.matrix()), u = x / this.c.clientWidth * 2 - 1, v = 1 - y / this.c.clientHeight * 2; const a = M.at(i, [u, v, -1]), b = M.at(i, [u, v, 1]); return { o: a, d: V.unit(V.sub(b, a)) }; }
  // The nearest triangle under a ray.
  hit(r, item) { const q = M.inv(item.m), o = M.at(q, r.o), e = M.at(q, V.add(r.o, r.d)), d = V.sub(e, o), f = item.mesh.f; let best = null; for (let i = 0; i < f.length; i += 18) { const ax = f[i], ay = f[i + 1], az = f[i + 2], ux = f[i + 6] - ax, uy = f[i + 7] - ay, uz = f[i + 8] - az, vx = f[i + 12] - ax, vy = f[i + 13] - ay, vz = f[i + 14] - az, px = d[1] * vz - d[2] * vy, py = d[2] * vx - d[0] * vz, pz = d[0] * vy - d[1] * vx, det = ux * px + uy * py + uz * pz; if (Math.abs(det) < 1e-12) continue; const k = 1 / det, tx = o[0] - ax, ty = o[1] - ay, tz = o[2] - az, u = (tx * px + ty * py + tz * pz) * k; if (u < 0 || u > 1) continue; const qx = ty * uz - tz * uy, qy = tz * ux - tx * uz, qz = tx * uy - ty * ux, v = (d[0] * qx + d[1] * qy + d[2] * qz) * k; if (v < 0 || u + v > 1) continue; const t = (vx * qx + vy * qy + vz * qz) * k; if (t > 0 && (!best || t < best.t)) best = { t, n: V.unit([uy * vz - uz * vy, uz * vx - ux * vz, ux * vy - uy * vx]) }; } if (best) { best.local = V.add(o, V.mul(d, best.t)); best.world = V.add(r.o, V.mul(r.d, best.t)); } return best; }
  fit(b, calm) { const s = V.sub(b[1], b[0]); const r = Math.max(V.len(s) / 2, 12); const asp = this.c.clientWidth / Math.max(1, this.c.clientHeight); const g = { yaw: this.cam.yaw, tilt: this.cam.tilt, far: r * (asp < 1 ? 4.3 / Math.max(asp, 0.75) * 0.95 : 3.9) + 20, at: V.mul(V.add(b[0], b[1]), 0.5) }; if (calm) this.goal = g; else { Object.assign(this.cam, g); this.goal = null; } this.dirty = true; }
  shadow() {
    const g = this.g, s = this.items.filter(i => !i.ghost && i.alpha !== 0); if (!s.length || this.lines || this.plain) return false;
    const w = this.bed[0] / 2 + 50, h = this.bed[1] / 2 + 50; this.box = [-w, -h, w, h]; const vp = new Float32Array([1 / w, 0, 0, 0, 0, 1 / h, 0, 0, 0, 0, 1 / 700, 0, 0, 0, 0, 1]);
    g.viewport(0, 0, 512, 512); g.bindFramebuffer(g.FRAMEBUFFER, this.maps[0].f); g.clearColor(0, 0, 0, 1); g.clear(g.COLOR_BUFFER_BIT); g.disable(g.DEPTH_TEST); g.disable(g.CULL_FACE); g.enable(g.BLEND); g.blendEquation(g.MAX); g.useProgram(this.deep.p); g.uniformMatrix4fv(this.deep.u.vp, false, vp);
    for (const i of s) { g.uniformMatrix4fv(this.deep.u.m, false, i.m); g.bindVertexArray(i.mesh.a); g.drawArrays(g.TRIANGLES, 0, i.mesh.n); } g.blendEquation(g.FUNC_ADD); g.disable(g.BLEND);
    g.useProgram(this.blur.p); g.bindVertexArray(this.quad.a); for (let k = 0; k < 4; k++) { const [a, b] = k % 2 ? [1, 0] : [0, 1]; g.bindFramebuffer(g.FRAMEBUFFER, this.maps[b].f); g.bindTexture(g.TEXTURE_2D, this.maps[a].t); const r = (k < 2 ? 0.7 : 1.6) / 512; g.uniform2f(this.blur.u.d, k % 2 ? 0 : r, k % 2 ? r : 0); g.drawArrays(g.TRIANGLE_STRIP, 0, 4); } g.bindFramebuffer(g.FRAMEBUFFER, null); return true;
  }
  draw(w = this.c.width, h = this.c.height, bare) {
    const g = this.g, css = getComputedStyle(document.documentElement), col = n => { const v = css.getPropertyValue(n).trim(); return v ? rgb(v).map(x => Math.pow(x, 1 / 2.2)) : [1, 1, 1]; }; const sh = this.shadow(); const vp = this.vp = this.matrix(w, h), eye = this.eye();
    g.viewport(0, 0, w, h); g.clearColor(0, 0, 0, 0); g.clear(g.COLOR_BUFFER_BIT | g.DEPTH_BUFFER_BIT); g.enable(g.DEPTH_TEST); g.enable(g.BLEND); g.blendFuncSeparate(g.SRC_ALPHA, g.ONE_MINUS_SRC_ALPHA, g.ONE, g.ONE_MINUS_SRC_ALPHA);
    const plate = () => { g.useProgram(this.plate.p); const u = this.plate.u; g.uniformMatrix4fv(u.vp, false, vp); g.uniform2f(u.size, this.bed[0], this.bed[1]); g.uniform3fv(u.paper, col('--plate')); g.uniform3fv(u.ink, col('--plate-ink')); g.uniform4fv(u.box, this.box || [-1, -1, 1, 1]); g.uniform1f(u.soft, sh ? 0.42 : 0); g.bindTexture(g.TEXTURE_2D, this.maps[0].t); g.bindVertexArray(this.quad.a); g.depthMask(false); g.drawArrays(g.TRIANGLE_STRIP, 0, 4); g.depthMask(true); };
    if (!bare) plate();
    g.useProgram(this.body.p); const u = this.body.u; g.uniformMatrix4fv(u.vp, false, vp); g.uniform3fv(u.eye, eye);
    const body = i => { const m = i.m, d = [m[0], m[4], m[8], m[1], m[5], m[9], m[2], m[6], m[10]]; const c = [d[4] * d[8] - d[5] * d[7], d[5] * d[6] - d[3] * d[8], d[3] * d[7] - d[4] * d[6], d[2] * d[7] - d[1] * d[8], d[0] * d[8] - d[2] * d[6], d[1] * d[6] - d[0] * d[7], d[1] * d[5] - d[2] * d[4], d[2] * d[3] - d[0] * d[5], d[0] * d[4] - d[1] * d[3]]; g.uniformMatrix4fv(u.m, false, m); g.uniformMatrix3fv(u.nm, false, new Float32Array([c[0], c[3], c[6], c[1], c[4], c[7], c[2], c[5], c[8]])); g.uniform3fv(u.color, i.rgb); g.uniform1f(u.glow, i.glow || 0); g.uniform1f(u.alpha, i.ghost ? 0.34 : 1); g.bindVertexArray(i.mesh.a); g.drawArrays(g.TRIANGLES, 0, i.mesh.n); };
    if (!this.lines) { for (const i of this.items) if (!i.ghost) body(i); g.depthMask(false); for (const i of this.items) if (i.ghost) body(i); g.depthMask(true); }
    if (this.lines && this.lines.to > this.lines.from) { g.useProgram(this.line.p); const u = this.line.u; g.uniformMatrix4fv(u.vp, false, vp); g.uniform3fv(u.eye, eye); g.uniform1f(u.top, this.lines.top); g.uniform3fv(u.pal, this.palette); g.bindVertexArray(this.lines.a); g.drawArraysInstanced(g.TRIANGLE_STRIP, 0, 14, this.lines.to); }
    g.bindVertexArray(null);
  }
  // A picture of the plate, for saved projects and for the printer's screen.
  picture(w, h, bare) { const c = this.c, ow = c.width, oh = c.height; c.width = w; c.height = h; this.draw(w, h, bare); const o = document.createElement('canvas'); o.width = w; o.height = h; o.getContext('2d').drawImage(c, 0, 0); c.width = ow; c.height = oh; this.dirty = true; return o; }
}
