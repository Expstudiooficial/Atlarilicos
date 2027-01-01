package com.expstudio.atlarilic.kit

import android.animation.*
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.widget.ImageView
import android.widget.SeekBar
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp

/** The water look: how drops, bowls and rivers are drawn and how they move. The motion is worked out in Rust, the light on the graphics chip. */
object Water {
    init { Native.ui }
    @JvmStatic external fun flow(s: FloatArray, dt: Float, level: Float, lean: Float, thick: Float): Float
    @JvmStatic external fun pull(s: FloatArray, to: Float, stiff: Float, damp: Float, dt: Float): Float
    @JvmStatic external fun splash(s: FloatArray, at: Float, force: Float)
    /** True while water should rest: motion is off, or the phone saves power. */
    var still = false; private set
    /** A virtual phone on a phone: the processor does everything, so nothing moves by itself. */
    val slow = Build.HARDWARE.startsWith("cutf")
    /** True where the processor has to draw in place of a graphics chip, as in some virtual phones. Light and glass would take all of it, so the plain shapes are used. */
    val soft by lazy { slow || Build.HARDWARE in setOf("ranchu", "goldfish") && runCatching { chip() }.getOrDefault("").let { n -> listOf("swiftshader", "llvmpipe", "softpipe").any { it in n.lowercase() } } }
    /** What the graphics chip calls itself. */
    private fun chip(): String {
        val e = EGL14.eglGetDisplay(0); val v = IntArray(2); EGL14.eglInitialize(e, v, 0, v, 1); val f = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        EGL14.eglChooseConfig(e, intArrayOf(EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE), 0, f, 0, 1, n, 0)
        val x = EGL14.eglCreateContext(e, f[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0); val s = EGL14.eglCreatePbufferSurface(e, f[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        EGL14.eglMakeCurrent(e, s, s, x); val name = android.opengl.GLES20.glGetString(android.opengl.GLES20.GL_RENDERER).orEmpty()
        EGL14.eglMakeCurrent(e, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(e, s); EGL14.eglDestroyContext(e, x); return name  // The display stays open: Android draws with it too.
    }
    fun look(c: Context) { val l = Pearl.look; still = slow || l.motion <= 0f || l.calm && c.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true }

    // Older Androids do not know this class, and even a cast to it stops the app there. So it is only named where the version is checked.
    private var glass: Any? = null
    @android.annotation.TargetApi(33) private fun lens() = glass as RuntimeShader? ?: RuntimeShader(GLASS).also { glass = it }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val rim = Paint(Paint.ANTI_ALIAS_FLAG); private val path = Path(); private val whole = Path(); private val none = FloatArray(12); private val box = RectF()
    fun mix(a: Int, b: Int, t: Float) = ArgbEvaluator().evaluate(t, a, b) as Int
    /** A body of glass and water. [side] is where water stands on: -1 none, 0 the bottom, 1 the left. [blob] turns it into two drops that hang together: x, radius, x, radius. Use it on the main thread. */
    fun draw(c: Canvas, r: RectF, d: Float, radius: Float, fill: Int, side: Int = -1, h: FloatArray? = null, sea: Int = 0, blob: FloatArray? = null, drops: FloatArray? = null) {
        val l = Pearl.look; val round = radius.coerceAtMost(minOf(r.width(), r.height()) / 2)
        if (r.width() < 1 || r.height() < 1) return
        if (Build.VERSION.SDK_INT >= 33 && c.isHardwareAccelerated && !soft) { val g = lens()
            g.setFloatUniform("box", r.centerX(), r.centerY(), r.width() / 2, r.height() / 2); g.setFloatUniform("corner", round); g.setFloatUniform("d", d)
            g.setFloatUniform("turn", Math.toRadians(Tilt.angle.toDouble()).toFloat()); g.setFloatUniform("time", if (still) 3f else SystemClock.uptimeMillis() % 628_318 / 1000f); g.setFloatUniform("shine", l.shine); g.setFloatUniform("night", if (l.dark) 1f else 0f)
            colour(g, "fill", fill); colour(g, "sea", sea); g.setFloatUniform("side", side.toFloat()); if (blob == null) g.setFloatUniform("blob", 0f, 0f, 0f, 0f) else g.setFloatUniform("blob", blob)
            for (i in 0 until 12) flat[i] = h?.get(i) ?: 0f; g.setFloatUniform("h", flat); g.setFloatUniform("drop", drops ?: none)
            p.shader = g; box.set(r); box.inset(-7 * d, -7 * d); c.drawRect(box, p); p.shader = null; return
        }
        // Older Androids, and pictures made without the graphics chip: the same shapes with plain paint.
        whole.rewind(); if (blob == null) whole.addRoundRect(r, round, round, Path.Direction.CW) else { whole.addCircle(blob[0], r.centerY(), blob[1], Path.Direction.CW); path.rewind(); path.addCircle(blob[2], r.centerY(), blob[3], Path.Direction.CW); path.addRect(minOf(blob[0], blob[2]), r.centerY() - minOf(blob[1], blob[3]) * .9f, maxOf(blob[0], blob[2]), r.centerY() + minOf(blob[1], blob[3]) * .9f, Path.Direction.CW); whole.op(path, Path.Op.UNION) }
        p.style = Paint.Style.FILL; p.color = Pearl.alpha(0xFF0A2A44.toInt(), if (l.dark) .4f else .12f); c.save(); c.translate(0f, d * 1.4f); c.drawPath(whole, p); c.restore(); p.color = fill; c.drawPath(whole, p)
        if (side >= 0 && h != null && Color.alpha(sea) > 0) {
            path.rewind()
            if (side == 0) { path.moveTo(r.left, r.bottom); for (i in 0 until 12) path.lineTo(r.left + r.width() * i / 11, r.bottom - h[i] * r.height()); path.lineTo(r.right, r.bottom) } else { path.moveTo(r.left, r.top); for (i in 0 until 12) path.lineTo(r.left + h[i] * r.width(), r.top + r.height() * i / 11); path.lineTo(r.left, r.bottom) }
            path.close(); path.op(whole, Path.Op.INTERSECT); p.color = sea; c.drawPath(path, p)
        }
        if (drops != null) { c.save(); c.clipPath(whole); rim.style = Paint.Style.STROKE; rim.shader = null; rim.strokeWidth = d * 3; for (i in 0 until drops.size / 4) if (drops[i * 4 + 3] > 0) { rim.color = Pearl.alpha(if (Color.luminance(fill) > .5f) 0xFF7DB8E0.toInt() else Color.WHITE, (.45f * exp(-drops[i * 4 + 2] * 3.4f)).coerceIn(0f, 1f)); c.drawCircle(drops[i * 4], drops[i * 4 + 1], drops[i * 4 + 2] * 260 * d, rim) }; c.restore() }
        rim.style = Paint.Style.STROKE; rim.strokeWidth = d * 1.6f; rim.color = -1; rim.alpha = (230 * l.shine.coerceAtMost(1f)).toInt(); rim.shader = LinearGradient(r.left, r.top, r.right, r.bottom, intArrayOf(Pearl.alpha(-1, if (l.dark) .5f else 1f), Pearl.alpha(l.rim[1], .5f), Pearl.alpha(l.rim[3], .9f)), null, Shader.TileMode.CLAMP); c.drawPath(whole, rim)
    }
    private val flat = FloatArray(12)
    @android.annotation.TargetApi(33) private fun colour(g: RuntimeShader, n: String, c: Int) = g.setFloatUniform(n, Color.red(c) / 255f, Color.green(c) / 255f, Color.blue(c) / 255f, Color.alpha(c) / 255f)

    private var track: android.media.AudioTrack? = null
    /** A drop falls. Made in Rust once, then kept. */
    fun drip() {
        if (!Pearl.look.sound) return
        runCatching {
            val t = track ?: run { val s = Native.arr("water.drop").let { a -> ShortArray(a.length()) { a.getInt(it).toShort() } }
                android.media.AudioTrack.Builder().setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(android.media.AudioFormat.Builder().setSampleRate(22050).setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build()).setBufferSizeInBytes(s.size * 2).setTransferMode(android.media.AudioTrack.MODE_STATIC).build().also { it.write(s, 0, s.size); track = it } }
            if (t.playState == android.media.AudioTrack.PLAYSTATE_PLAYING) t.stop(); t.reloadStaticData(); t.play()
        }
    }
    private const val GLASS = """
uniform float4 box; uniform float corner; uniform float d; uniform float turn; uniform float time; uniform float shine; uniform float night;
uniform float4 fill; uniform float4 sea; uniform float4 blob; uniform float side; uniform float h[12]; uniform float4 drop[3];
float rect(float2 p) { float2 q = abs(p - box.xy) - box.zw + corner; return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - corner; }
float edge(float2 p) {
    if (blob.y <= 0.0) { return rect(p); }
    float a = length(p - float2(blob.x, box.y)) - blob.y; float b = length(p - float2(blob.z, box.y)) - blob.w; float k = blob.y * 0.9;
    float m = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0); return mix(b, a, m) - k * m * (1.0 - m) * 0.55;
}
float level(float at) { float s = 0.0; float w = 0.0; for (int i = 0; i < 12; i++) { float x = abs(at * 11.0 - float(i)); float k = x < 0.5 ? 0.75 - x * x : 0.5 * pow(max(0.0, 1.5 - x), 2.0); s += h[i] * k; w += k; } return s / max(w, 0.001); }
half4 main(float2 p) {
    float wave = 0.0; float2 push = float2(0.0);
    for (int i = 0; i < 3; i++) {
        if (drop[i].w > 0.0) {
            float2 v = p - drop[i].xy; float r = length(v); float far = r - drop[i].z * 260.0 * d;
            float a = drop[i].w * exp(-drop[i].z * 3.4) * exp(-far * far / (260.0 * d * d)) * min(1.0, drop[i].z * 14.0);
            float s = a * sin(far / (3.2 * d)); wave += s; push += v / max(r, 1.0) * s;
        }
    }
    float2 q = p + push * d * 1.6; float s = edge(q); float body = clamp(0.5 - s, 0.0, 1.0);
    float under = edge(p - float2(0.0, 1.6 * d)); float shade = exp(-max(under, 0.0) / (1.5 * d)) * mix(0.13, 0.4, night) * (1.0 - body) * step(under, 7.0 * d) * fill.a;
    if (body <= 0.0) { return half4(float4(float3(0.02, 0.10, 0.20) * shade, shade)); }
    float2 n = float2(edge(q + float2(0.7, 0.0)) - edge(q - float2(0.7, 0.0)), edge(q + float2(0.0, 0.7)) - edge(q - float2(0.0, 0.7))); n /= max(length(n), 0.001);
    float deep = min(min(box.z, box.w), 13.0 * d); float t = clamp(1.0 + s / deep, 0.0, 1.0); float rim = t * t * t; float thin = clamp(1.0 + s / (1.7 * d), 0.0, 1.0);
    float3 col = fill.rgb; float alpha = fill.a; float up = (q.y - box.y) / max(box.w, 1.0);
    if (side >= 0.0) {
        float across = side < 0.5 ? (q.x - box.x + box.z) / (2.0 * box.z) : (q.y - box.y + box.w) / (2.0 * box.w);
        float tall = side < 0.5 ? 2.0 * box.w : 2.0 * box.z; float deepness = (side < 0.5 ? box.y + box.w - q.y : q.x - box.x + box.z);
        float below = level(across) * tall - deepness; float wet = clamp(below + 0.5, 0.0, 1.0);
        float3 w = mix(sea.rgb, sea.rgb * mix(0.80, 0.72, night), clamp(below / tall, 0.0, 1.0) * 0.8);
        float net = sin(q.x / (9.0 * d) + 1.7 * sin(q.y / (13.0 * d) + time * 0.9)) + sin(q.y / (8.0 * d) - 1.5 * sin(q.x / (12.0 * d) - time * 0.7)); net = pow(max(0.0, 1.0 - abs(net) * 0.62), 5.0);
        w += net * 0.10 * shine * smoothstep(0.0, 12.0 * d, below); w += exp(-abs(below - 1.2 * d) / (1.1 * d)) * (0.18 + 0.30 * shine);
        col = mix(col, w, wet * sea.a); alpha = mix(alpha, 1.0, wet * sea.a);
    }
    float bright = dot(col, float3(0.3, 0.59, 0.11));
    col *= 1.0 - up * 0.035 - rim * mix(0.10, 0.05, bright);
    float2 sun = float2(-sin(turn), -cos(turn)); float front = max(dot(n, sun), 0.0); float back = max(dot(n, -sun), 0.0);
    float3 pearl = 0.5 + 0.5 * cos(float3(0.0, 1.9, 3.6) + atan(n.y, n.x) * 1.0 + turn * 2.0 + s / (7.0 * d));
    float3 tone = mix(float3(0.42, 0.74, 1.0), pearl, 0.45);
    col = mix(col, tone * mix(0.95, 0.75, night), rim * shine * mix(0.42, 0.34, night));
    col += back * back * rim * shine * float3(0.20, 0.30, 0.36) * mix(1.0, 0.6, night);
    float glint = thin * (0.25 + 0.75 * front * front * front) * shine; col = mix(col, float3(1.0), glint * mix(0.95, 0.55, night));
    float lamp = exp(-pow(max(0.0, abs(s + 4.2 * d) - 0.2 * d) / (1.5 * d), 2.0)) * pow(front, 7.0); col = mix(col, float3(1.0), lamp * 0.75 * shine * step(8.0 * d, min(box.z, box.w)));
    col += (max(wave, 0.0) * 0.20 + min(wave, 0.0) * float3(0.26, 0.13, 0.05)); alpha = clamp(alpha + rim * 0.35 * (1.0 - alpha) + glint * 0.5, 0.0, 1.0);
    float a = body * alpha; float lost = shade * (1.0 - a); return half4(float4(clamp(col, 0.0, 1.0) * a + float3(0.02, 0.10, 0.20) * lost, a + lost));
}
"""
    const val SEA = """
uniform float2 size; uniform float d; uniform float time; uniform float2 lean; uniform float shift; uniform float night; uniform float fullness; uniform float4 high; uniform float4 low; uniform float4 drop[6];
float net(float2 p, float t) {
    float2 i = p; float c = 1.0;
    for (int n = 0; n < 4; n++) { float k = t * (1.0 - 3.5 / float(n + 1)); i = p + float2(cos(k - i.x) + sin(k + i.y), sin(k - i.y) + cos(k + i.x)); c += 1.0 / length(float2(p.x / (sin(i.x + k) / 0.005), p.y / (cos(i.y + k) / 0.005))); }
    c = 1.17 - pow(c / 4.0, 1.4); return pow(abs(c), 8.0);
}
half4 main(float2 p) {
    float2 push = float2(0.0); float wave = 0.0;
    for (int i = 0; i < 6; i++) {
        if (drop[i].w > 0.0) {
            float2 v = p - drop[i].xy; float r = length(v); float far = r - drop[i].z * 330.0 * d;
            float s = drop[i].w * exp(-drop[i].z * 1.5) * exp(-far * far / (1500.0 * d * d)) * min(1.0, drop[i].z * 8.0) * sin(far / (7.0 * d)); wave += s; push += v / max(r, 1.0) * s;
        }
    }
    float2 q = p + push * 16.0 * d; float w = size.x; float2 u = q / w; u.x += shift * 0.12;
    float y = q.y / size.y; float top = 1.0 - fullness; float3 col; 
    float surf = top + 0.006 * sin(u.x * 7.0 + time * 1.1) + 0.004 * sin(u.x * 13.0 - time * 1.7) + lean.x * (u.x - 0.5) * 0.12;
    float below = (y - surf) * size.y; float inside = fullness > 0.995 ? 1.0 : clamp(below + 0.5, 0.0, 1.0);
    float deep = fullness > 0.995 ? y : clamp((y - surf) / max(1.0 - surf, 0.05), 0.0, 1.0);
    float3 sky = mix(float3(1.0), high.rgb, 0.55); sky = mix(sky, high.rgb * 0.75, night);
    float3 sea = mix(high.rgb, low.rgb, smoothstep(0.0, 1.0, deep));
    float c = net(u * 6.2 + lean * 0.25 - 250.0, time * 0.5 + 23.0); float c2 = net(u * 3.1 + 40.0 - 250.0, time * 0.33 + 61.0);
    sea += (c * 0.32 + c2 * 0.18) * mix(float3(0.9, 1.0, 1.0), float3(0.35, 0.62, 0.85), night) * (1.0 - deep * 0.55) * mix(0.55, 0.42, night);
    float3 pearl = 0.5 + 0.5 * cos(float3(0.0, 1.9, 3.6) + u.x * 3.2 + u.y * 2.6 + lean.x * 2.0 + push.x * 2.0); sea = mix(sea, pearl, mix(0.10, 0.05, night) * (1.0 - deep * 0.6));
    sea += exp(-length((u - float2(0.18 - lean.x * 0.2, 0.02)) * float2(1.0, 0.7)) * 3.0) * mix(0.22, 0.10, night);
    col = mix(sky, sea, inside); col += (1.0 - step(0.995, fullness)) * exp(-abs(below - d) / (1.6 * d)) * 0.35;
    col += (max(wave, 0.0) * 0.16 + min(wave, 0.0) * float3(0.20, 0.10, 0.04)) * mix(1.0, 0.7, night);
    return half4(float4(clamp(col, 0.0, 1.0), 1.0));
}
"""
}

/** Water that stands in something. */
class Pool(var level: Float) {
    val h = FloatArray(24).also { it.fill(level, 0, 12) }; private var last = 0L; private var awake = false; private var gust = Tilt.gust
    fun splash(at: Float, force: Float) { if (!Water.still) { Water.splash(h, at, force * Pearl.look.waves); awake = true } }
    /** Moves on to now. True while it still moves and wants to be drawn again. */
    fun step(): Boolean {
        if (Water.still) { h.fill(level, 0, 12); h.fill(0f, 12, 24); return false }
        if (gust != Tilt.gust) { gust = Tilt.gust; val f = abs(Tilt.blow) * 4.5f; val to = if (Tilt.blow > 0) 1f else 0f; splash(to, f); splash(1 - to, -f) }
        val now = SystemClock.uptimeMillis(); val dt = if (awake) ((now - last) / 1000f).coerceIn(.001f, .05f) else .016f; last = now
        awake = Water.flow(h, dt, level, if (Pearl.look.lean) Tilt.lean * Pearl.look.waves else 0f, Pearl.look.thick) > .003f; return awake
    }
}
/** Something on a rubber string. */
class Pull(at: Float, private val stiff: Float, private val damp: Float) {
    private val s = floatArrayOf(at, 0f); val at get() = s[0]; var to = at; private var last = 0L; private var awake = false
    fun jump(v: Float) { to = v; s[0] = v; s[1] = 0f }
    fun step(unit: Float = 1f): Boolean {
        if (Water.still) { jump(to); return false }
        val now = SystemClock.uptimeMillis(); val dt = if (awake) ((now - last) / 1000f).coerceIn(.001f, .05f) else .016f; last = now
        awake = Water.pull(s, to, stiff, damp, dt) > .004f * unit; if (!awake) jump(to); return awake
    }
}
/** Rings that run out from where a finger touched. */
class Drops(private val n: Int = 3, private val life: Float = 1.3f) {
    val now = FloatArray(n * 4); private var next = 0; private var last = 0L
    fun hit(x: Float, y: Float, force: Float = 1f) { if (Water.still || !Pearl.look.ripple) return; val k = next++ % n * 4; now[k] = x; now[k + 1] = y; now[k + 2] = 0f; now[k + 3] = force * (.35f + .65f * Pearl.look.waves) }
    fun step(): Boolean { val t = SystemClock.uptimeMillis(); val dt = ((t - last) / 1000f).coerceIn(0f, .05f); last = t; var on = false; for (i in 0 until n) if (now[i * 4 + 3] > 0) { now[i * 4 + 2] += dt; if (now[i * 4 + 2] > life) now[i * 4 + 3] = 0f else on = true }; return on }
}

/** The surface of every card, field and button. Touch it and it makes rings. */
class WaterDrawable(private val d: Float, private val fill: Int, private val radius: Float, private val circle: Boolean = false) : Drawable() {
    private val r = RectF(); private val drops = Drops(); private var down = false; private var x = -1f; private var y = -1f; private var pool: Pool? = null; private var known = false
    override fun isStateful() = true
    override fun setHotspot(a: Float, b: Float) { x = a; y = b }
    override fun onStateChange(s: IntArray): Boolean { val p = android.R.attr.state_pressed in s; if (p == down) return false; down = p; if (p) { if (x < 0) { x = bounds.exactCenterX(); y = bounds.exactCenterY() }; drops.hit(x, y); Water.drip() }; invalidateSelf(); return true }
    override fun draw(c: Canvas) {
        r.set(bounds); if (circle) { val k = minOf(r.width(), r.height()) / 2; r.set(r.centerX() - k, r.centerY() - k, r.centerX() + k, r.centerY() + k) }
        r.left += 2 * d; r.top += 1.5f * d; r.right -= 2 * d; r.bottom -= 2.5f * d; if (down) { val k = Pearl.look.press * d * .2f; r.inset(k, k) }
        if (!known) { known = true; if (android.os.Looper.getMainLooper().isCurrentThread) Tilt.glasses.add(this) }
        // Only while the phone is shaken: water rises in here and runs out again.
        val storm = Tilt.storm; if (storm > 0 && pool == null && callback != null) pool = Pool(0f); val w = pool; var wild = false
        if (w != null) { w.level = .55f * storm; wild = w.step() || storm > 0; if (!wild) pool = null }
        val live = drops.step() || wild; Water.draw(c, r, d, if (circle) r.width() else radius, if (down) Water.mix(fill, Pearl.alpha(Pearl.look.accent, Color.alpha(fill) / 255f), .07f) else fill, if (w != null) 0 else -1, w?.h, if (w == null) 0 else Pearl.alpha(if (Color.luminance(fill) < .45f) Water.mix(fill or 0xFF000000.toInt(), 0xFF7FD0FF.toInt(), .34f) else Water.mix(Pearl.look.accent, 0xFFC4ECFF.toInt(), .62f), (storm * 4).coerceAtMost(.85f)), drops = if (live) drops.now else null); if (live) invalidateSelf()
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
/** What lies under a page: pale water, a little deeper further down. */
class Ground : Drawable() {
    private val p = Paint(); private val l = Pearl.look
    override fun onBoundsChange(b: Rect) { p.shader = LinearGradient(0f, b.top.toFloat(), b.width() * .25f, b.bottom.toFloat(), intArrayOf(Water.mix(l.ground, if (l.dark) l.ground else Color.WHITE, .5f), l.ground, Water.mix(l.ground, l.accent, if (l.dark) .05f else .07f)), null, Shader.TileMode.CLAMP) }
    override fun draw(c: Canvas) { c.drawRect(bounds, p) }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
}

/** A round drop, for buttons that only have a picture. */
fun Context.drop(fill: Int = Pearl.alpha(Pearl.look.raised, .8f)): Drawable = if (Pearl.look.water) WaterDrawable(resources.displayMetrics.density, fill, 999f, true) else android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Pearl.look.line), null, android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.OvalShape()))
/** Puts a small picture into a bead of water, [size] dp wide. */
fun ImageView.bead(size: Int = 40, fill: Int = Pearl.look.soft) = apply { if (Pearl.look.water) { background = context.drop(fill); val k = context.dp(size * .24f); setPadding(k, k, k, k); scaleType = ImageView.ScaleType.FIT_CENTER } }
val beadSize get() = if (Pearl.look.water) 40 else 24
private val wobble = android.view.animation.Interpolator { t -> 1 - exp(-6.5f * t) * cos(13f * t) }
/** Gives way under the finger and swings back. */
fun View.jelly(by: Float = .07f) {
    if (!Pearl.look.water || Water.still) return
    fun to(s: Float, ms: Int, i: TimeInterpolator) = ObjectAnimator.ofPropertyValuesHolder(this, PropertyValuesHolder.ofFloat(View.SCALE_X, s), PropertyValuesHolder.ofFloat(View.SCALE_Y, s)).apply { duration = Pearl.ms(ms); interpolator = i }
    stateListAnimator = StateListAnimator().apply { addState(intArrayOf(android.R.attr.state_pressed), to(1 - by * (.4f + Pearl.look.press * .1f), 110, android.view.animation.DecelerateInterpolator())); addState(intArrayOf(), to(1f, 620, wobble)) }
}

/** A slider: a river with a drop on it. */
class River(c: Context, range: IntRange, v: Int, private val moved: (Int, Boolean) -> Unit) : SeekBar(c) {
    private val d = resources.displayMetrics.density; private val pool = Pool(0f); private val head = Pull(0f, 900f, 38f); private val tail = Pull(0f, 340f, 27f); private val r = RectF(); private val blob = FloatArray(4); private var fresh = true; private var was = 0
    private val low = range.first
    init {
        max = range.last - range.first; progress = v - low; splitTrack = false; background = null
        thumb = object : Drawable() { override fun draw(c: Canvas) {}; override fun setAlpha(a: Int) {}; override fun setColorFilter(f: ColorFilter?) {}; @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSPARENT; override fun getIntrinsicWidth() = (30 * d).toInt(); override fun getIntrinsicHeight() = (30 * d).toInt() }
        thumbOffset = (15 * d).toInt(); setPadding((19 * d).toInt(), 0, (19 * d).toInt(), 0)
        setOnSeekBarChangeListener(object : OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { moved(p + low, false); invalidate() }
            override fun onStartTrackingTouch(s: SeekBar) { parent?.requestDisallowInterceptTouchEvent(true); Water.drip() }
            override fun onStopTrackingTouch(s: SeekBar) { Pearl.tick(s); moved(s.progress + low, true); invalidate() }
        }); Tilt.watch(this)
    }
    override fun onDraw(c: Canvas) {
        val l = Pearl.look; val x = paddingLeft + (width - paddingLeft - paddingRight) * (if (max > 0) progress / max.toFloat() else 0f); val cy = height / 2f; val k = 13 * d
        if (fresh || was != width) { fresh = false; was = width; head.jump(x); tail.jump(x); pool.h.fill((x - 2 * d) / (width - 4 * d), 0, 12) }
        val jump = x - head.to; head.to = x; tail.to = x; r.set(2 * d, cy - k, width - 2 * d, cy + k); pool.level = ((x - r.left) / r.width()).coerceIn(0f, 1f); if (abs(jump) > d) pool.splash(.5f, jump / r.width() * 9)
        val a = head.step(d * 12); val b = tail.step(d * 12); val w = pool.step()
        Water.draw(c, r, d, k, l.line, 1, pool.h, Water.mix(l.accent, 0xFF2BA4F0.toInt(), .25f))
        val gap = abs(head.at - tail.at); val big = 15 * d; blob[0] = head.at; blob[1] = (big - gap * .10f).coerceAtLeast(big * .7f); blob[2] = tail.at; blob[3] = (big - gap * .30f).coerceAtLeast(big * .3f)
        r.set(d, cy - big, width - d, cy + big); Water.draw(c, r, d, big, 0xF7FFFFFF.toInt(), blob = blob); if (a || b || w) postInvalidateOnAnimation()
    }
}

/** A button or a tall slider made of glass, with water inside. [drag] makes it a slider. */
class Vessel(c: Context, private val icon: Int, about: String, start: Float, private val drag: ((Float, Boolean) -> Unit)? = null) : View(c) {
    private val d = resources.displayMetrics.density; val pool = Pool(start); private val drops = Drops(); private val r = RectF(); private val pic = if (icon != 0) c.getDrawable(icon)?.mutate() else null; private var y0 = 0f; private var l0 = 0f; private var moved = false
    var words = ""; var sea = Water.mix(Pearl.look.accent, 0xFF2BA4F0.toInt(), .3f); private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { contentDescription = about; isClickable = true; isFocusable = true; Tilt.watch(this, true) }
    var level: Float get() = pool.level; set(v) { if (v != pool.level) { pool.splash(.3f, (v - pool.level) * 1.4f); pool.level = v; invalidate() } }
    /** On is a full glass. */
    var on: Boolean get() = pool.level > .5f; set(v) { level = if (v) 1.08f else 0f; stateDescriptionCompat(v) }
    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (e.actionMasked == 0) { drops.hit(e.x, e.y); pool.splash((e.x / maxOf(1, width)).coerceIn(0f, 1f), -1.1f); invalidate(); if (drag == null) Water.drip() }
        if (drag == null) return super.onTouchEvent(e)
        when (e.actionMasked) {
            0 -> { y0 = e.y; l0 = level.coerceIn(0f, 1f); moved = false; parent?.requestDisallowInterceptTouchEvent(true) }
            2 -> { if (abs(e.y - y0) > 6 * d) moved = true; if (moved) { level = (l0 - (e.y - y0) / maxOf(1, height)).coerceIn(0f, 1f); drag.invoke(level, false) } }
            1, 3 -> { if (!moved && e.actionMasked == 1) { performClick(); if (!hasOnClickListeners()) level = (1 - e.y / height).coerceIn(0f, 1f) }; Pearl.tick(this); drag.invoke(level, true); invalidate() }
        }
        return true
    }
    override fun onInitializeAccessibilityNodeInfo(i: android.view.accessibility.AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(i); if (drag != null) { i.className = "android.widget.SeekBar"; i.rangeInfo = if (Build.VERSION.SDK_INT >= 30) android.view.accessibility.AccessibilityNodeInfo.RangeInfo(0, 0f, 100f, level * 100) else @Suppress("DEPRECATION") android.view.accessibility.AccessibilityNodeInfo.RangeInfo.obtain(0, 0f, 100f, level * 100); i.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD); i.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD) } }
    override fun performAccessibilityAction(a: Int, b: android.os.Bundle?): Boolean { if (drag != null && (a == 4096 || a == 8192)) { level = (level + if (a == 4096) .1f else -.1f).coerceIn(0f, 1f); drag.invoke(level, true); return true }; return super.performAccessibilityAction(a, b) }
    override fun onDraw(c: Canvas) {
        val l = Pearl.look; r.set(2 * d, 1.5f * d, width - 2 * d, height - 2.5f * d); val live = drops.step(); val w = pool.step()
        Water.draw(c, r, d, r.width(), Pearl.alpha(l.raised, .82f), 0, pool.h, sea, drops = if (live) drops.now else null)
        pic?.let { val s = (if (drag == null) minOf(width, height) * .36f else 26 * d).toInt(); val cx = width / 2; val cy = if (drag == null) height / 2 else height - (34 * d).toInt(); it.setTint(if (pool.level * height > height - cy) (if (Color.luminance(sea) > .45f) 0xFF06243A.toInt() else Color.WHITE) else l.ink); it.setBounds(cx - s / 2, cy - s / 2, cx + s / 2, cy + s / 2); it.draw(c) }
        if (words.isNotEmpty()) { p.textAlign = Paint.Align.CENTER; p.typeface = l.font; p.textSize = 15 * d; p.color = if (pool.level * height > height - 30 * d) Color.WHITE else l.ink; c.drawText(words, width / 2f, 34 * d, p) }
        if (live || w) postInvalidateOnAnimation()
    }
}
