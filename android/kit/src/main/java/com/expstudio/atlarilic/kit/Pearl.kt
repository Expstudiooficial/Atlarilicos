package com.expstudio.atlarilic.kit

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.Drawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsetsController
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.atan2

/** The Pearl look: solid surfaces with a thin mother-of-pearl edge that moves as the phone tilts. */
class Look(
    val ground: Int, val surface: Int, val raised: Int, val pressed: Int, val line: Int, val ink: Int, val muted: Int, val accent: Int, val onAccent: Int, val soft: Int,
    val danger: Int, val good: Int, val warn: Int, val rim: IntArray, val dark: Boolean,
    val radius: Int, val shimmer: Int, val rimWidth: Int, val press: Int, val textScale: Float, val font: Typeface, val motion: Float, val bounce: Float, val haptics: String, val tilt: Boolean,
)

object Pearl {
    val THEME: Uri = Uri.parse("content://com.expstudio.atlarilic.shore.theme/now")
    var look: Look = build(emptyMap(), false); private set

    /** Shore owns the theme. Other apps read it from there and fall back to the standard look. */
    fun load(c: Context) {
        val m = HashMap<String, String>()
        runCatching { c.contentResolver.query(THEME, null, null, null, null)?.use { q -> while (q.moveToNext()) m[q.getString(0)] = q.getString(1) } }
        apply(m, c)
    }
    fun apply(m: Map<String, String>, c: Context) {
        val night = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        look = build(m, when (m["theme"]) { "light" -> false; "dark" -> true; "auto" -> night; else -> m["night"] == "true" })
    }
    private fun build(m: Map<String, String>, dark: Boolean): Look {
        fun n(k: String, d: Int) = m[k]?.toIntOrNull() ?: d
        val p = Native.obj("shore.palette", "accent" to (m["accent"] ?: "#0B6E78"), "dark" to dark, "tint" to n("tint", 0) / 100.0, "boost" to n("contrast", 0) / 100.0)
        fun c(k: String) = Color.parseColor(p.getString(k))
        val base = when (m["font"]) { "serif" -> "serif"; "mono" -> "monospace"; "rounded" -> "sans-serif-rounded"; "condensed" -> "sans-serif-condensed"; else -> "sans-serif" }
        val face = Typeface.create(base, if (m["bold"] == "true") Typeface.BOLD else Typeface.NORMAL)
        return Look(c("ground"), c("surface"), c("raised"), c("pressed"), c("line"), c("ink"), c("muted"), c("accent"), c("on_accent"), c("soft"), c("danger"), c("good"), c("warn"),
            p.getJSONArray("rim").strings().map(Color::parseColor).let { it + it[0] }.toIntArray(), dark,
            n("radius", 22), n("shimmer", 60), n("shimmer_width", 2), n("press", 6), n("text_scale", 100) / 100f, face, n("motion", 100) / 100f, n("bounce", 40) / 100f, m["haptics"] ?: "light", m["tilt"] != "false")
    }
    /** How long an animation should take. Zero when motion is off. */
    fun ms(base: Int): Long = if (look.motion <= 0f) 0 else (base / look.motion).toLong()
    fun spring() = android.view.animation.OvershootInterpolator(look.bounce * 3f)
    fun tick(v: View, strong: Boolean = false) {
        if (look.haptics == "off") return
        v.performHapticFeedback(if (strong || look.haptics == "strong") HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.CLOCK_TICK)
    }
    fun alpha(c: Int, a: Float) = Color.argb((Color.alpha(c) * a).toInt(), Color.red(c), Color.green(c), Color.blue(c))
    /** Edge to edge, with status bar icons that suit the background. */
    fun window(a: Activity) {
        val w = a.window
        w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(look.ground))
        w.decorView.setBackgroundColor(look.ground)
        @Suppress("DEPRECATION") run { w.statusBarColor = 0; w.navigationBarColor = 0 }
        if (android.os.Build.VERSION.SDK_INT >= 29) { w.isNavigationBarContrastEnforced = false; w.isStatusBarContrastEnforced = false }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false)
            val f = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            w.insetsController?.setSystemBarsAppearance(if (look.dark) 0 else f, f)
        } else @Suppress("DEPRECATION") {
            w.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                if (look.dark) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }
}

/** Turns the edge shimmer as the phone tilts. Runs only while a screen is showing. */
object Tilt : SensorEventListener {
    var angle = 30f; private set
    private val views = WeakHashMap<View, Boolean>()
    private var users = 0
    fun watch(v: View) { views[v] = true }
    fun start(c: Context) { if (!Pearl.look.tilt || Pearl.look.shimmer == 0 || users++ > 0) return; val m = c.getSystemService(SensorManager::class.java); m.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { m.registerListener(this, it, 66_000) } }
    fun stop(c: Context) { if (users > 0 && --users == 0) c.getSystemService(SensorManager::class.java).unregisterListener(this) }
    override fun onSensorChanged(e: SensorEvent) {
        val a = Math.toDegrees(atan2(e.values[0].toDouble(), abs(e.values[1]).toDouble() + 2.0)).toFloat() * 2 + 30
        // Ignore hand tremor: redrawing costs battery.
        if (abs(a - angle) < 4) return
        angle += (a - angle) * 0.5f
        views.keys.forEach { if (it.isShown) it.invalidate() }
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}

/** One Pearl surface. */
class PearlDrawable(private val density: Float, private val fill: Int, private val radius: Float, private val rim: Boolean = true, private val shape: Path? = null) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF(); private val m = Matrix(); private val path = Path()
    private var sweep: SweepGradient? = null
    private var down = false
    override fun isStateful() = true
    override fun onStateChange(s: IntArray): Boolean { val d = android.R.attr.state_pressed in s; if (d == down) return false; down = d; invalidateSelf(); return true }
    override fun onBoundsChange(b: Rect) { sweep = SweepGradient(b.exactCenterX(), b.exactCenterY(), Pearl.look.rim, null) }
    override fun draw(c: Canvas) {
        val l = Pearl.look
        val w = if (rim) l.rimWidth * density * 0.75f else 0f
        r.set(bounds); r.inset(w / 2 + density, w / 2 + density)
        if (down) r.inset(l.press * density * 0.35f, l.press * density * 0.35f)
        val rad = radius.coerceAtMost(minOf(r.width(), r.height()) / 2)
        path.rewind()
        if (shape != null) { m.setRectToRect(RectF(0f, 0f, 1f, 1f), r, Matrix.ScaleToFit.FILL); shape.transform(m, path) } else path.addRoundRect(r, rad, rad, Path.Direction.CW)
        p.style = Paint.Style.FILL; p.shader = null
        // A hairline of shade below, so white sits on white.
        if (!down) { p.color = Pearl.alpha(Color.BLACK, if (l.dark) 0.35f else 0.07f); c.save(); c.translate(0f, density * 1.2f); c.drawPath(path, p); c.restore() }
        p.color = if (down) l.pressed else fill; c.drawPath(path, p)
        if (rim && l.shimmer > 0) {
            m.setRotate(Tilt.angle, bounds.exactCenterX(), bounds.exactCenterY()); sweep?.setLocalMatrix(m)
            p.style = Paint.Style.STROKE; p.strokeWidth = w; p.shader = sweep; p.alpha = l.shimmer * 255 / 100
            c.drawPath(path, p); p.alpha = 255
        }
    }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
fun shapePath(name: String, corner: Float): Path {
    val a = Native.arr("shore.shape", "name" to name, "corner" to corner)
    return Path().apply { for (i in 0 until a.length() step 2) { val (x, y) = a.getDouble(i).toFloat() to a.getDouble(i + 1).toFloat(); if (i == 0) moveTo(x, y) else lineTo(x, y) }; close() }
}
