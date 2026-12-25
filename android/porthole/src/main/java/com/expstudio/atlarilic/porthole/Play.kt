package com.expstudio.atlarilic.porthole

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.*
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.expstudio.atlarilic.kit.*

/** One Windows program, full screen. */
class Play : Activity(), SurfaceHolder.Callback {
    private lateinit var root: FrameLayout; private lateinit var glass: SurfaceView; private lateinit var pad: Pad; private lateinit var say: TextView; private lateinit var typist: Typist; private lateinit var bar: LinearLayout; private lateinit var knob: View
    private var app: App? = null; private var surface: Surface? = null; private var shown = 0L; private var over = false; private var from = 0L
    companion object { /** Keeps running while the screen turns or another app is in front. */ var now: Session? = null }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); P.init(this); Pearl.load(this); if (P.s("turn") == "landscape") requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; if (P.b("awake")) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (android.os.Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        root = object : FrameLayout(this) { override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(c, l, t, r, b); fit(r - l, b - t) } }; root.setBackgroundColor(Color.BLACK); setContentView(root)
        glass = SurfaceView(this); glass.holder.setFormat(android.graphics.PixelFormat.RGBA_8888); glass.holder.addCallback(this); root.addView(glass, FrameLayout.LayoutParams(1, 1))
        typist = Typist(); root.addView(typist, FrameLayout.LayoutParams(1, 1)); pad = Pad(this, { now }, ::keyboard); pad.contentDescription = "Windows screen"; root.addView(pad, FrameLayout.LayoutParams(-1, -1)); pad.changed = ::tools
        say = label("Starting", 17f, Color.WHITE).apply { gravity = Gravity.CENTER; setPadding(dp(40), dp(20), dp(40), dp(20)) }; root.addView(say, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        knob = iconButton(R.drawable.ic_more, "Menu") { menu() }.apply { alpha = .6f; (this as android.widget.ImageButton).setColorFilter(Color.WHITE); background = pearl(0xaa20262e.toInt(), 24, false) }; root.addView(knob, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(6) })
        bar = LinearLayout(this).apply { gravity = Gravity.CENTER; background = pearl(Pearl.look.ground, 26); setPadding(dp(8), dp(4), dp(8), dp(4)); visibility = View.GONE }; root.addView(bar, FrameLayout.LayoutParams(-2, dp(60), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(6) })
        if (android.os.Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { back() }
        full(); show(intent.getStringExtra("app"))
    }
    override fun onNewIntent(i: android.content.Intent) { super.onNewIntent(i); setIntent(i); val id = i.getStringExtra("app"); if (id != null && id != app?.id) show(id) }
    private fun show(id: String?) {
        val a = id?.let { Shelf.get(it) } ?: return finish(); app = a; val s = now
        if (s == null || s.app.id != a.id || s.end != null) { s?.close(); now = null; begin(a) }
        pad.touch = a.o.optString("touch").ifEmpty { P.s("touch") }; pad.load(a.pad); root.requestLayout(); root.removeCallbacks(watch); root.post(watch)
    }
    private fun begin(a: App) {
        val (w, h) = P.s("screen").let { v -> if (v == "fit") { val m = resources.displayMetrics; val long = maxOf(m.widthPixels, m.heightPixels).toFloat() / minOf(m.widthPixels, m.heightPixels).coerceAtLeast(1); val wide = P.s("turn") == "landscape" || m.widthPixels > m.heightPixels; val far = (720 * long.coerceAtMost(2.4f)).toInt() / 8 * 8; if (wide) far to 720 else 720 to far } else v.split('x').let { it[0].toInt() to it[1].toInt() } }
        val s = Session(applicationContext, a, w, h); now = s; shown = 0; over = false; from = System.currentTimeMillis(); say.visibility = View.VISIBLE
        Native.run({ runCatching { s.start() } }) { r -> r.onFailure { e -> if (now !== s) return@onFailure; s.close(); now = null; if (e is Forge.Needs) { say.text = e.message; runCatching { e.show(this) }.onFailure { say.text = "Open PC Apps again to go on" } } else { android.util.Log.w("PCApps", e); ended(e.message ?: "It did not start") } } }
    }
    override fun onResume() { super.onResume(); full() }
    @Deprecated("Deprecated in Java") override fun onActivityResult(q: Int, r: Int, d: android.content.Intent?) { @Suppress("DEPRECATION") super.onActivityResult(q, r, d); if (q == Forge.ASKED) { if (r != RESULT_OK) finish() else if (now == null) app?.let { begin(it); root.post(watch) } } }
    override fun onPause() { super.onPause(); pad.release() }
    override fun onDestroy() { super.onDestroy(); root.removeCallbacks(watch); if (isFinishing) { now?.close(); now = null } }
    private fun full() { if (android.os.Build.VERSION.SDK_INT >= 30) { window.setDecorFitsSystemWindows(false); window.insetsController?.let { it.hide(WindowInsets.Type.systemBars()); it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE } } else @Suppress("DEPRECATION") { window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE } }

    /** Looks after the program twice a second: when to show it, and when it is over. */
    private val watch = object : Runnable { override fun run() {
        val s = now ?: return; val o = s.state(); if (surface != null && s.id != 0L && shown != s.id) { shown = s.id; Glass.pane(s.id, surface) }
        if (say.visibility == View.VISIBLE) { val sec = (System.currentTimeMillis() - from) / 1000; say.text = when (s.stage) { "windows" -> "Setting up Windows. Only the first start takes this long.\n$sec s"; "run" -> "Opening ${app?.name}\n$sec s"; else -> "Starting" }; if (s.stage == "run") { if (since == 0L) since = o?.optLong("frames") ?: 0; if ((o?.optLong("frames") ?: 0) > since + 1) { say.visibility = View.GONE; since = 0 } } }
        s.end?.let { ended(it); return }; root.postDelayed(this, 500)
    } }
    private var since = 0L
    private fun ended(why: String) { if (over) return; android.util.Log.i("PCApps", "ended: $why"); over = true; now?.close(); now = null; if (why.isEmpty()) { note("${app?.name} ended"); finish(); return }; say.visibility = View.GONE; sheet("${app?.name ?: "The program"} ended") { d -> text(why); button("Close") { d.dismiss() } }.setOnDismissListener { finish() } }
    private fun note(t: String) = android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_LONG).show()

    private fun fit(w: Int, h: Int) {
        val s = now; val (a, b) = if (s == null) 16 to 9 else s.w to s.h; val k = minOf(w / a.toFloat(), h / b.toFloat()); val (gw, gh) = if (P.b("fill")) w to h else (a * k).toInt() to (b * k).toInt(); val (x, y) = (w - gw) / 2 to (h - gh) / 2
        glass.measure(View.MeasureSpec.makeMeasureSpec(gw, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(gh, View.MeasureSpec.EXACTLY)); glass.layout(x, y, x + gw, y + gh); pad.at.set(x.toFloat(), y.toFloat(), (x + gw).toFloat(), (y + gh).toFloat())
    }
    override fun surfaceCreated(h: SurfaceHolder) { surface = h.surface; shown = 0; root.removeCallbacks(watch); root.post(watch) }
    override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, t: Int) {}
    override fun surfaceDestroyed(h: SurfaceHolder) { surface = null; now?.id?.takeIf { it != 0L }?.let { Glass.pane(it, null) }; shown = 0 }

    private fun back() { if (pad.editing) arrange(false) else menu() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() = back()
    private fun menu() { pad.release(); sheet(app?.name ?: "") { d ->
        row("Keyboard", icon = R.drawable.ic_edit) { d.dismiss(); pad.postDelayed(::keyboard, 250) }
        row("Arrange the buttons", "Move, resize, add and remove them", R.drawable.ic_layout) { d.dismiss(); arrange(true) }
        row("Ready-made buttons", "For the mouse, for games, or none", R.drawable.ic_pad) { d.dismiss(); val k = listOf("mouse", "game", "arrows", "none"); choose("Ready-made buttons", k.map(::nice)) { i -> pad.load(Native.arr("porthole.preset", "kind" to k[i])); keep() } }
        row("What a finger does", nice(pad.touch), R.drawable.ic_swap) { d.dismiss(); val k = listOf("direct", "touchpad"); choose("What a finger does", k.map(::nice), nice(pad.touch)) { i -> pad.touch = k[i]; app?.let { it.o.put("touch", k[i]); store(it) } } }
        row("Type what I copied", "Puts the phone's clipboard into the program", R.drawable.ic_clip) { d.dismiss(); val t = getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this@Play)?.toString(); if (t.isNullOrEmpty()) note("Nothing is copied") else Native.run({ now?.text(t.take(5000)) }) {} }
        now?.state()?.optString("clip")?.takeIf { it.isNotEmpty() && it != "null" }?.let { t -> row("Copy to the phone", t.take(60), R.drawable.ic_copy) { d.dismiss(); getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", t)); note("Copied") } }
        row("Close the program", "What is not saved in it is lost", R.drawable.ic_close, tint = Pearl.look.danger) { d.dismiss(); finish() }
    }.setOnDismissListener { full() } }

    private fun store(a: App) { if (Shelf.all().any { it.id == a.id } || a.path.endsWith(".lnk")) Shelf.save(a) }
    private fun keep() { app?.pad = pad.save() }
    private fun arrange(on: Boolean) { pad.editing = on; knob.visibility = if (on) View.GONE else View.VISIBLE; bar.visibility = if (on) View.VISIBLE else View.GONE; if (on) { tools(); note("Drag a button to move it") } else keep() }
    /** What can be done to the button that was touched last. */
    private fun tools() {
        if (!pad.editing) return; bar.removeAllViews(); val b = pad.picked; fun act(i: Int, n: String, f: () -> Unit) = bar.addView(iconButton(i, n, f), LinearLayout.LayoutParams(dp(50), dp(50)))
        act(R.drawable.ic_plus, "Add a button") { val k = Native.arr("porthole.keys").let { a -> List(a.length()) { a.getJSONArray(it).let { x -> x.getString(0) to x.getString(1) } } }; choose("Which button?", k.map { it.second }) { i -> pad.add(k[i].first) } }
        if (b != null) { act(R.drawable.ic_down, "Smaller") { pad.grow(b, 1 / 1.12f) }; act(R.drawable.ic_up, "Bigger") { pad.grow(b, 1.12f) }; act(R.drawable.ic_trash, "Remove the button") { pad.remove(b) } }
        act(R.drawable.ic_check, "Done") { arrange(false) }
    }

    // --- Typing ---
    private fun keyboard() { typist.requestFocus(); getSystemService(InputMethodManager::class.java).showSoftInput(typist, InputMethodManager.SHOW_FORCED) }
    private inner class Typist : View(this@Play) {
        init { isFocusable = true; isFocusableInTouchMode = true }
        override fun onCheckIsTextEditor() = true
        override fun onCreateInputConnection(o: EditorInfo): InputConnection {
            o.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; o.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_ACTION_NONE
            return object : BaseInputConnection(this, false) {
                override fun commitText(t: CharSequence, n: Int): Boolean { now?.text(t.toString()); return true }
                override fun deleteSurroundingText(b: Int, a: Int): Boolean { repeat(b.coerceAtMost(50)) { now?.key("back", true); now?.key("back", false) }; return true }
                override fun sendKeyEvent(e: KeyEvent): Boolean { press(e); return true }
            }
        }
    }
    /** A key goes up as the sign it went down as, even if Shift was let go in between. */
    private val signs = HashMap<Int, Int>()
    private fun press(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_MULTIPLE) return false; val down = e.action == KeyEvent.ACTION_DOWN; val sign = if (down) e.getUnicodeChar(e.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_LEFT_ON or KeyEvent.META_META_MASK).inv()).let { if (it and android.view.KeyCharacterMap.COMBINING_ACCENT != 0) 0 else it } else signs.remove(e.keyCode) ?: 0
        if (down) signs[e.keyCode] = sign; now?.key(e.keyCode, sign, down); return true
    }
    override fun dispatchKeyEvent(e: KeyEvent): Boolean = if (e.keyCode in PHONE || pad.editing) super.dispatchKeyEvent(e) else press(e)
    private val PHONE = setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_APP_SWITCH, KeyEvent.KEYCODE_MUTE)
}
