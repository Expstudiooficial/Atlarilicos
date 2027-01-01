package com.expstudio.atlarilic.shore

import android.content.Context
import android.graphics.*
import android.view.View
import com.expstudio.atlarilic.kit.*
import java.io.File
import java.time.LocalDate
import kotlin.math.sin

/** Shore's own wallpapers. "system" shows Android's instead. */
class Wall(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private val path = Path()
    private var photo: Bitmap? = null
    /** As the wallpaper of the phone there is no window with focus, and "system" would mean itself. */
    var paper = false; val moves get() = !Water.slow && !Water.still && P.i("wall_speed") > 0 && Pearl.look.motion > 0
    var shift = 0f; set(v) { field = v; if (P.b("wall_move")) invalidate() }
    private val start = System.nanoTime(); private val drops = Drops(6, 2.6f); private var sea: Any? = null; private var rain = 0L; private var gust = Tilt.gust
    /** Only named where the version is checked: older Androids do not know this class. */
    @android.annotation.TargetApi(33) private fun lens() = sea as RuntimeShader? ?: RuntimeShader(Water.SEA).also { sea = it }
    /** A finger on the water. */
    fun touch(x: Float, y: Float, force: Float) { if (P.s("wall") == "water" && P.b("wall_touch")) { drops.hit(x, y, force); invalidate() } }
    /** The water wallpaper. True when it was drawn, so that older Androids get the tide instead. */
    private fun water(c: Canvas, w: Float, h: Float, a: Int, b: Int, t: Float): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 33 || !c.isHardwareAccelerated || Water.soft) return false; val s = lens(); val l = Pearl.look
        val now = android.os.SystemClock.uptimeMillis(); if (P.b("wall_rain") && (paper || hasWindowFocus()) && now > rain) { rain = now + 250 + (Math.random() * 900).toLong(); drops.hit((Math.random() * w).toFloat(), (Math.random() * h).toFloat(), .3f + Math.random().toFloat() * .4f) }
        if (gust != Tilt.gust) { gust = Tilt.gust; repeat(2) { drops.hit((Math.random() * w).toFloat(), (Math.random() * h).toFloat(), 1.2f) } }
        val live = drops.step(); val (p1, p2) = if (l.dark) Water.mix(a, 0xFF06182A.toInt(), .88f) to Water.mix(b, 0xFF020C16.toInt(), .86f) else a to b
        fun col(n: String, k: Int) = s.setFloatUniform(n, Color.red(k) / 255f, Color.green(k) / 255f, Color.blue(k) / 255f, 1f)
        s.setFloatUniform("size", w, h); s.setFloatUniform("d", context.dpf(1)); s.setFloatUniform("time", 12f + t % 600f); s.setFloatUniform("lean", if (l.lean) Tilt.lean else 0f, 0f); s.setFloatUniform("shift", if (P.b("wall_move")) shift else 0f); s.setFloatUniform("night", if (l.dark) 1f else 0f)
        s.setFloatUniform("fullness", if (P.b("wall_level")) (.06f + .94f * Quick.power(context) / 100f).coerceAtMost(.985f) else 1f); col("high", p1); col("low", p2); s.setFloatUniform("drop", drops.now)
        p.shader = s; c.drawRect(0f, 0f, w, h, p); p.shader = null; if (live) postInvalidateOnAnimation(); return true
    }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; Tilt.watch(this) }
    fun reload() {
        photo = null; val f = File(context.filesDir, "wall")
        if (P.s("wall") == "photo" && f.exists()) runCatching { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o); val m = resources.displayMetrics; o.inSampleSize = generateSequence(1) { it * 2 }.first { o.outWidth / (it * 2) < m.widthPixels || o.outHeight / (it * 2) < m.heightPixels }; o.inJustDecodeBounds = false; photo = BitmapFactory.decodeFile(f.path, o) }
        invalidate()
    }
    private fun hue(c: Int, by: Float): Int { val h = FloatArray(3); Color.colorToHSV(c, h); h[0] = (h[0] + by + 360) % 360; return Color.HSVToColor(h) }
    override fun onDraw(c: Canvas) {
        val l = Pearl.look; val (w, h) = width.toFloat() to height.toFloat(); var kind = P.s("wall"); if (paper && kind == "system") kind = "water"
        val day = if (P.b("wall_daily")) LocalDate.now().dayOfYear * 47f else 0f
        val a = hue(Color.parseColor(P.s("wall_color")), day); val b = hue(Color.parseColor(P.s("wall_color2")), day)
        val dx = if (P.b("wall_move")) -shift * w * 0.08f else 0f
        val t = (System.nanoTime() - start) / 1e9f * P.i("wall_speed") / 50f
        p.shader = null; p.style = Paint.Style.FILL
        if (kind == "water") { if (water(c, w, h, a, b, t)) kind = "drawn" else { kind = "tide" } }
        when (kind) {
            "system", "drawn" -> {}
            "solid" -> c.drawColor(a)
            "gradient" -> { p.shader = LinearGradient(0f, 0f, w * .3f, h, a, b, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w, h, p) }
            "photo" -> { c.drawColor(l.ground); photo?.let { val s = maxOf(w * 1.16f / it.width, h / it.height); c.save(); c.translate((w - it.width * s) / 2 + dx, (h - it.height * s) / 2); c.scale(s, s); c.drawBitmap(it, 0f, 0f, p); c.restore() } }
            "tide" -> {
                c.drawColor(a)
                for (i in 0..5) { path.rewind(); val y = h * (0.30f + i * 0.13f); path.moveTo(-w * .1f, h); var x = -w * .1f; while (x <= w * 1.1f) { path.lineTo(x, y + sin(x / w * 4.2f + i * 1.3f + t * (.25f + i * .05f)) * h * .022f); x += w / 24 }; path.lineTo(w * 1.1f, h); path.close(); p.color = Pearl.alpha(b, 0.10f + i * 0.05f); c.save(); c.translate(dx * (i + 1) * .4f, 0f); c.drawPath(path, p); c.restore() }
            }
            "stars" -> { c.drawColor(if (l.dark) l.ground else 0xFF10243A.toInt()); val r = java.util.Random(7); repeat(140) { val s = r.nextFloat(); p.color = Pearl.alpha(Color.WHITE, .25f + .6f * (.5f + .5f * sin(t + s * 40))); c.drawCircle(r.nextFloat() * w * 1.1f + dx * s * 2, r.nextFloat() * h, context.dpf(.6f + s * 1.1f), p) } }
            else -> {
                // Pearl: a white shell, lit from above, with colour only where light grazes it.
                c.drawColor(l.ground)
                for (i in 0..2) { val cx = w * floatArrayOf(.1f, .95f, .4f)[i] + dx * (i + 1); val cy = h * floatArrayOf(.12f, .48f, .98f)[i]; p.shader = RadialGradient(cx, cy, w * .85f, Pearl.alpha(l.rim[(i * 2 + 1) % 6], if (l.dark) .16f else .42f), Pearl.alpha(l.rim[(i * 2 + 1) % 6], 0f), Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w, h, p) }
                p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = context.dpf(1)
                for (i in 0..13) { p.color = Pearl.alpha(if (l.dark) Color.WHITE else l.ink, .028f); c.drawCircle(w * .5f + dx, h * 1.18f, w * (.35f + i * .16f), p) }
            }
        }
        val dim = P.i("wall_dim"); if (dim > 0) c.drawColor(Color.argb(dim * 255 / 100, 0, 0, 0))
        // Moving wallpapers redraw about 12 times a second, and only while Shore is on screen.
        if (!Water.slow && (kind == "tide" || kind == "stars" || kind == "drawn" && !Water.still) && P.i("wall_speed") > 0 && l.motion > 0 && hasWindowFocus()) postInvalidateDelayed(80)
    }
    override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f) invalidate() }
    /** Whether text on the wallpaper should be dark. */
    fun light(): Boolean = when (P.s("wall")) { "pearl" -> !Pearl.look.dark; "water" -> !(Pearl.look.dark && android.os.Build.VERSION.SDK_INT >= 33 && !Water.soft); "solid", "gradient", "tide" -> Color.luminance(Color.parseColor(P.s("wall_color"))) > .4f && P.i("wall_dim") < 35; else -> false }
}

/** The same water as the wallpaper of any Android, also behind its lock screen. */
class Paper : android.service.wallpaper.WallpaperService() {
    override fun onCreateEngine(): Engine { P.init(this); Theme.apply(this); Water.look(this); return Sea() }
    inner class Sea : Engine() {
        private val wall = Wall(this@Paper).apply { paper = true; reload() }; private val tick = Runnable { draw() }; private var busy = 0L
        private fun draw() {
            Native.ui.removeCallbacks(tick); if (!isVisible) return; val h = surfaceHolder
            val c = runCatching { h.lockHardwareCanvas() }.getOrNull() ?: return
            try { if (wall.width != c.width || wall.height != c.height) wall.layout(0, 0, c.width, c.height); wall.draw(c) } finally { runCatching { h.unlockCanvasAndPost(c) } }
            // Calm water moves about twelve times a second, and faster for a moment after a touch.
            val quick = android.os.SystemClock.uptimeMillis() < busy; if (quick || wall.moves) Native.ui.postDelayed(tick, if (quick) 24 else 80)
        }
        override fun onCreate(h: android.view.SurfaceHolder) { super.onCreate(h); setTouchEventsEnabled(true) }
        override fun onVisibilityChanged(v: Boolean) { if (v) { Theme.apply(this@Paper); Water.look(this@Paper); Tilt.start(this@Paper); wall.reload(); draw() } else { Tilt.stop(this@Paper); Native.ui.removeCallbacks(tick) } }
        override fun onSurfaceRedrawNeeded(h: android.view.SurfaceHolder) = draw()
        override fun onTouchEvent(e: android.view.MotionEvent) { if (e.actionMasked == 0) { wall.touch(e.x, e.y, 1f); busy = android.os.SystemClock.uptimeMillis() + 2500; draw() } }
        override fun onDestroy() { super.onDestroy(); Native.ui.removeCallbacks(tick) }
    }
}
