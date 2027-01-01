package com.expstudio.atlarilic.fathom

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.provider.Settings
import android.view.*
import android.widget.*
import com.expstudio.atlarilic.kit.*

/** Atla's face: a drop of water that moves with what it hears and while it thinks. */
class Orb(c: Context, private val small: Boolean = false) : View(c) {
    private val pool = Pool(.5f); private val drops = Drops(); private val r = RectF(); private var beat = 0L; private val swell = Pull(0f, 120f, 9f)
    var busy = false; set(v) { field = v; invalidate() }
    init { Tilt.watch(this, true); contentDescription = "Atla" }
    /** 0 is silence, 1 is loud. */
    fun hear(v: Float) { swell.to = v.coerceIn(0f, 1f); if (v > .15f) pool.splash((Math.random()).toFloat(), v * 1.3f); invalidate() }
    fun poke() { drops.hit(width / 2f, height / 2f); pool.splash(.5f, -1.8f); invalidate() }
    override fun onDraw(c: Canvas) {
        val l = Pearl.look; val d = context.dpf(1); val now = android.os.SystemClock.uptimeMillis(); val t = now % 1_000_000 / 1000f; if (busy && now - beat > 420) { beat = now; pool.splash((.5f + .45f * kotlin.math.sin(t * 2.1f)), if (small) .7f else 1f) }
        val s = swell.step(); val k = minOf(width, height) / 2f - d * if (small) 2 else 9; val g = k * (1 + .08f * swell.at); pool.level = .5f + .3f * swell.at
        r.set(width / 2f - g, height / 2f - g, width / 2f + g, height / 2f + g); val a = drops.step(); val b = pool.step()
        Water.draw(c, r, d, g, l.surface, 0, pool.h, Water.mix(l.accent, 0xFF7FD0FF.toInt(), if (busy) .5f + .3f * kotlin.math.sin(t * 2.4f) else .45f), drops = if (a) drops.now else null); if (a || b || s || busy) postInvalidateOnAnimation()
    }
}

/** What floats over other apps: the drop that shows what Atla does, and cards with questions and answers. */
@SuppressLint("ClickableViewAccessibility")
class Skin(private val at: Atla) {
    private val host: Context get() = Eyes.now ?: at; private val wm get() = host.getSystemService(WindowManager::class.java)
    private val kind get() = if (Eyes.now != null) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    private var pill: View? = null; private var words: TextView? = null; private var where: WindowManager.LayoutParams? = null; private var from: WindowManager? = null; private var box: View? = null; private var boxFrom: WindowManager? = null
    val card get() = box != null
    private fun can() = Eyes.now != null || Settings.canDrawOverlays(at)
    private fun lp(w: Int, h: Int, flags: Int) = WindowManager.LayoutParams(w, h, kind, flags or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT)
    /** Null takes it away. */
    fun pill(t: String?) {
        if (t == null || !can()) { pill?.let { p -> runCatching { from?.removeView(p) } }; pill = null; return }
        if (pill == null) { val v = LinearLayout(at).apply { gravity = Gravity.CENTER_VERTICAL; background = at.pearl(Pearl.look.raised, 27); setPadding(at.dp(7), at.dp(4), at.dp(4), at.dp(6)) }
            v.addView(Orb(at, true).apply { busy = true }, at.dp(38), at.dp(38)); words = at.label(t, 14f, Pearl.look.ink, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = at.dp(190); setPadding(at.dp(9), 0, at.dp(8), 0) }; v.addView(words)
            v.addView(at.iconView(R.drawable.ic_stop, Pearl.look.danger).apply { contentDescription = "Stop Atla"; background = at.drop(Pearl.look.soft); at.dp(11).let { setPadding(it, it, it, it) }; setOnClickListener { Pearl.tick(it, true); at.halt("Stopped.") } }, at.dp(42), at.dp(42))
            val p = lp(-2, -2, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = at.dp(38) }; var sx = 0f; var sy = 0f; var ox = 0; var oy = 0
            v.setOnTouchListener { _, e -> when (e.actionMasked) { 0 -> { sx = e.rawX; sy = e.rawY; ox = p.x; oy = p.y }; 2 -> { p.x = ox + (e.rawX - sx).toInt(); p.y = oy + (e.rawY - sy).toInt(); runCatching { from?.updateViewLayout(v, p) } } }; true }
            from = wm; if (runCatching { wm.addView(v, p) }.isSuccess) { pill = v; where = p; rise(v, -24f) } }
        words?.text = t
    }
    /** Our own drop must not catch a touch that is meant for the app under it. */
    fun under(x: Double, y: Double, f: () -> Unit) {
        val v = pill; val p = where; val z = at.glass(); val b = Rect(); val o = IntArray(2); val hit = v != null && p != null && run { v.getLocationOnScreen(o); b.set(o[0], o[1], o[0] + v.width, o[1] + v.height); b.contains((x * z.x).toInt(), (y * z.y).toInt()) }
        if (!hit) return f(); fun set(on: Boolean) { val w = java.util.concurrent.CountDownLatch(1); Native.ui.post { p!!.flags = if (on) p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv(); runCatching { from?.updateViewLayout(v, p) }; w.countDown() }; w.await(1, java.util.concurrent.TimeUnit.SECONDS); Thread.sleep(80) }
        set(true); try { f() } finally { set(false) }
    }
    private fun rise(v: View, y: Float) { if (Pearl.look.motion > 0) { v.translationY = at.dpf(y); v.alpha = 0f; v.animate().translationY(0f).alpha(1f).setDuration(Pearl.ms(260)).setInterpolator(android.view.animation.OvershootInterpolator(1.1f)).start() } }
    fun hide() { box?.let { b -> runCatching { boxFrom?.removeView(b) } }; box = null }
    fun clear() { hide(); pill(null) }
    private fun card(typing: Boolean, f: Col.() -> Unit) {
        hide(); if (!can()) { at.startActivity(Intent(at, Pop::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return }
        val c = Col(at).apply { background = at.pearl(Pearl.look.ground, 32); setPadding(at.dp(18), at.dp(16), at.dp(18), at.dp(16)); filterTouchesWhenObscured = true; f() }
        val p = lp(-1, -2, if (typing) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE).apply { gravity = Gravity.BOTTOM; y = if (typing) 0 else at.dp(34); softInputMode = 16; if (typing) flags = flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS.inv() }
        val v = FrameLayout(at).apply { setPadding(at.dp(10), 0, at.dp(10), at.dp(8)); addView(c) }; boxFrom = wm; if (runCatching { wm.addView(v, p) }.isSuccess) { box = v; rise(v, 60f) }
    }
    private fun Col.pair(a: View, b: View) = put(LinearLayout(context), 4) { for (v in listOf(a, b)) { (v.parent as ViewGroup).removeView(v); addView(v, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = at.dp(4); marginEnd = at.dp(4) }) } }
    fun question(kind: String, t: String, why: String, choices: List<String>) = card(kind == "ask") {
        put(at.label(t, 18f, Pearl.look.ink, true)) { maxLines = 8; setPadding(at.dp(6), 0, at.dp(6), 0) }; if (why.isNotEmpty()) text(why, Pearl.look.danger)
        when (kind) {
            "ask" -> { for (x in choices) button(x, false) { at.reply(true, x) }; lateinit var e: EditText; e = field("Your answer") { if (it.isNotBlank()) at.reply(true, it) }; pair(button("Skip", false) { at.reply(false, "") }, button("Answer") { e.text.toString().let { if (it.isNotBlank()) at.reply(true, it) } }) }
            "confirm" -> pair(button("No", false) { at.reply(false, "") }, button("Do it") { at.reply(true, "") })
            "hand" -> pair(button("Cancel", false) { at.reply(false, "") }, button("Continue") { at.reply(true, "") })
            else -> pair(button("Stop", false) { at.reply(false, "") }, button("Keep going") { at.reply(true, "") })
        }
    }
    fun answer(t: String) = card(false) {
        put(LinearLayout(context), 2) { gravity = Gravity.TOP; addView(Orb(at, true), at.dp(40), at.dp(40)); addView(ScrollView(at).apply { addView(at.label(t, 16f)); setPadding(at.dp(12), at.dp(8), at.dp(4), 0); isVerticalScrollBarEnabled = false }, LinearLayout.LayoutParams(0, if (t.length > 500) at.dp(260) else -2, 1f)) }
        pair(button("Close", false) { hide(); at.idle() }, button("Reply") { hide(); at.startActivity(Intent(at, Pop::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); at.idle() })
    }
}
