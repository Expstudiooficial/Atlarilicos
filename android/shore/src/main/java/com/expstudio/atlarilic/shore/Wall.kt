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
    var shift = 0f; set(v) { field = v; if (P.b("wall_move")) invalidate() }
    private val start = System.nanoTime()
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    fun reload() {
        photo = null; val f = File(context.filesDir, "wall")
        if (P.s("wall") == "photo" && f.exists()) runCatching { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o); val m = resources.displayMetrics; o.inSampleSize = generateSequence(1) { it * 2 }.first { o.outWidth / (it * 2) < m.widthPixels || o.outHeight / (it * 2) < m.heightPixels }; o.inJustDecodeBounds = false; photo = BitmapFactory.decodeFile(f.path, o) }
        invalidate()
    }
    private fun hue(c: Int, by: Float): Int { val h = FloatArray(3); Color.colorToHSV(c, h); h[0] = (h[0] + by + 360) % 360; return Color.HSVToColor(h) }
    override fun onDraw(c: Canvas) {
        val l = Pearl.look; val (w, h) = width.toFloat() to height.toFloat(); val kind = P.s("wall")
        val day = if (P.b("wall_daily")) LocalDate.now().dayOfYear * 47f else 0f
        val a = hue(Color.parseColor(P.s("wall_color")), day); val b = hue(Color.parseColor(P.s("wall_color2")), day)
        val dx = if (P.b("wall_move")) -shift * w * 0.08f else 0f
        val t = (System.nanoTime() - start) / 1e9f * P.i("wall_speed") / 50f
        p.shader = null; p.style = Paint.Style.FILL
        when (kind) {
            "system" -> {}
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
        if ((kind == "tide" || kind == "stars") && P.i("wall_speed") > 0 && l.motion > 0 && hasWindowFocus()) postInvalidateDelayed(80)
    }
    override fun onWindowFocusChanged(f: Boolean) { super.onWindowFocusChanged(f); if (f) invalidate() }
    /** Whether text on the wallpaper should be dark. */
    fun light(): Boolean = when (P.s("wall")) { "pearl" -> !Pearl.look.dark; "solid", "gradient", "tide" -> Color.luminance(Color.parseColor(P.s("wall_color"))) > .4f && P.i("wall_dim") < 35; else -> false }
}
