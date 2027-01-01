package com.expstudio.atlarilic.aluminium

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PictureInPictureParams
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.util.Rational
import android.view.*
import android.webkit.*
import android.widget.*
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/** The browser window: tabs, the address bar and whatever lies over the page. What can be done with a page is in Page.kt. */
open class Main : Activity() {
    class Gone(val url: String, val title: String, val state: ByteArray?, val group: String)
    val tabs = ArrayList<Tab>(); var now: Tab? = null; var beside: Tab? = null; val gone = ArrayDeque<Gone>()
    lateinit var root: FrameLayout; lateinit var stage: LinearLayout; lateinit var under: LinearLayout
    private var box: LinearLayout? = null; private var bar: View? = null; private var strip: LinearLayout? = null; private var addr: TextView? = null; private var lock: ImageView? = null; private var again: ImageButton? = null; private var number: TextView? = null; private var star: ImageButton? = null; private var line: Line? = null; private var ear: View? = null
    var over: View? = null; private var overEnd: (() -> Unit)? = null; private var film: View? = null; private var filmEnd: WebChromeClient.CustomViewCallback? = null
    private val waits = HashMap<Int, (Int, Intent?) -> Unit>(); private val grants = HashMap<Int, (Boolean) -> Unit>(); private var code = 10
    private var made = ""; private var shownKey = ""; private var busy = false; var ctrl = false; private var theme = 0

    /** Only the first window remembers its tabs. */
    open val keeps get() = true
    /** One website without tabs. */
    open val alone get() = false
    val wide get() = resources.configuration.screenWidthDp >= 700
    private val top get() = wide || P.s("bar") == "top"
    fun night() = when (P.s("dark")) { "on" -> true; "off" -> false; else -> Pearl.look.dark }
    fun look(): Context = ContextThemeWrapper(this, if (night()) R.style.Night else R.style.Screen)
    fun online() = getSystemService(android.net.ConnectivityManager::class.java).activeNetwork != null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); P.init(this); Pearl.load(this); Pearl.window(this); theme = resources.configuration.uiMode
        root = object : FrameLayout(this) { override fun dispatchTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_DOWN) ctrl = e.metaState and KeyEvent.META_CTRL_ON != 0 || e.buttonState and MotionEvent.BUTTON_TERTIARY != 0; return super.dispatchTouchEvent(e) } }
        stage = LinearLayout(this); under = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; setContentView(root)
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { back() }
        if (keeps && P.b("restore") && b?.getBoolean("fresh") != true) load()
        if (!take(intent) && tabs.isEmpty()) add(Tab(this), true); main(intent)
        if (now == null) now = tabs.lastOrNull(); build()
        if (keeps) { Fresh.plan(this); Shield.apply { if (P.b("lists_auto")) Lists.plan(this@Main) } }
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); take(i); main(i) }
    /** Control sends people here to make this the browser. */
    private fun main(i: Intent) { if (i.getBooleanExtra("main", false) && !isMain()) { i.removeExtra("main"); window.decorView.postDelayed({ if (!isDestroyed) act("b_main") }, 400) } }
    /** What another app wants opened. Only web addresses and words are taken. */
    open fun take(i: Intent?): Boolean {
        val u = when (i?.action) { Intent.ACTION_VIEW -> i.dataString?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }; Intent.ACTION_WEB_SEARCH -> i.getStringExtra(SearchManager.QUERY)?.let(::meant)
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.let { t -> Regex("https?://\\S+").find(t)?.value ?: meant(t.take(400)) }; GO -> i.getStringExtra("u")?.takeIf { it.startsWith("http") || it.startsWith("file://${filesDir.path}/pages/") }; else -> null } ?: return false
        i?.action = null; val t = now; if (t != null && t.empty) { t.load(t.tidy(u)); changed(t, true) } else { val n = Tab(this, u); n.url = n.tidy(u); add(n, true) }; closeOver(); return true
    }
    fun meant(t: String) = Native.ask("aluminium.go", "typed" to t, "engine" to P.s("engine"), "own" to P.s("engine_own")) as String

    // Tabs
    fun add(t: Tab, front: Boolean) { val at = t.from?.let { tabs.indexOf(it) + 1 }?.takeIf { it > 0 } ?: tabs.size; tabs.add(at.coerceAtMost(tabs.size), t); if (front) front(t) else { changed(t, true) } }
    fun open(u: String, front: Boolean = true, from: Tab? = now, group: String = from?.group ?: "") { val t = Tab(this, u); t.url = t.tidy(u); t.from = from; t.group = group; add(t, front); if (!front) { t.wake(); quiet("Opened behind this page", "Look") { front(t) } } }
    fun front(t: Tab) { val o = now; if (o != null && o !== t) snap(o); if (t === beside) beside = o?.takeIf { it !== t } ; now = t; t.used = System.currentTimeMillis(); unlisten(); tidy(); changed(t, true); store() }
    fun close(t: Tab, tell: Boolean = true) {
        val i = tabs.indexOf(t); if (i < 0) return; if (t.url.isNotEmpty() && !Start.hidden) { gone.addLast(Gone(t.url, t.title, t.pack(), t.group)); if (gone.size > 25) gone.removeFirst() }
        tabs.removeAt(i); t.web?.let { (it.parent as? ViewGroup)?.removeView(it); it.stopLoading(); it.destroy() }; t.web = null; if (beside === t) beside = null
        if (now === t) { now = t.from?.takeIf { it in tabs } ?: tabs.getOrNull(i.coerceAtMost(tabs.size - 1)); if (now != null && now === beside) beside = null }
        if (tabs.isEmpty()) { if (alone || !keeps || Start.hidden) { finishAndRemoveTask(); return }; add(Tab(this), true) }
        shownKey = ""; now?.let { it.used = System.currentTimeMillis(); changed(it, true) }; store(); if (tell && t.url.isNotEmpty() && !Start.hidden) quiet("Closed ${t.name}", "Undo") { reopen() }
    }
    fun reopen() { val g = gone.removeLastOrNull() ?: return quiet("No closed tabs"); val t = Tab(this, g.url, g.title); t.state = g.state; t.group = g.group; add(t, true) }
    /** Only a few pages stay ready in memory, the rest sleep. */
    private fun tidy() { tabs.filter { it.web != null && it !== now && it !== beside }.sortedByDescending { it.used }.drop(P.i("awake") - 1).forEach { snap(it); it.sleep() } }
    /** Makes a small picture of a page for the tab overview. */
    fun snap(t: Tab) { val w = t.web ?: return; if (w.width < 10 || w.height < 10 || w.parent == null || t.wrong != null) return; runCatching { val k = 420f / w.width; t.thumb = Bitmap.createBitmap(420, (w.height * k).toInt().coerceIn(1, 700), Bitmap.Config.RGB_565).also { b -> val c = Canvas(b); c.drawColor(-1); c.scale(k, k); c.translate(-w.scrollX.toFloat(), -w.scrollY.toFloat()); w.draw(c) } } }
    fun store() {
        if (!keeps || Start.hidden) return; val d = File(filesDir, "tabs").apply { mkdirs() }; val l = tabs.filter { it.url.isNotEmpty() }
        P.save("tabs", JSONArray(l.map { JSONObject().put("i", it.id).put("u", it.url).put("t", it.title).put("g", it.group).put("p", it.pinned).put("d", it.desktop).put("n", it === now) }).toString())
        val live = l.map { it.id to it.pack() }; Native.run({ live.forEach { (i, s) -> if (s != null) File(d, i).writeBytes(s) }; val ids = live.map { it.first }.toSet(); d.listFiles()?.forEach { if (it.name !in ids) it.delete() } }) {}
    }
    private fun load() = runCatching { val d = File(filesDir, "tabs"); JSONArray(P.data("tabs") ?: "[]").objects().forEach { o -> val t = Tab(this, o.getString("u"), o.optString("t"), o.getString("i")); t.group = o.optString("g"); t.pinned = o.optBoolean("p"); t.desktop = o.optBoolean("d"); t.state = File(d, t.id).takeIf { it.exists() && it.name == t.id }?.readBytes(); t.icon = Icons.get(t.url); tabs.add(t); if (o.optBoolean("n")) now = t } }
    fun turn(by: Int) { if (tabs.size > 1) front(tabs[(tabs.indexOf(now) + by + tabs.size) % tabs.size]) }

    // What a page tells its window
    private val painter = Runnable { busy = false; paint() }
    fun changed(t: Tab, soon: Boolean = false) { if (soon) { Native.ui.removeCallbacks(painter); busy = false; if (box != null) paint() } else if (!busy) { busy = true; Native.ui.postDelayed(painter, 60) } }
    fun bit(t: Tab) { if (t === now) { line?.at = t.progress; if (t.progress >= 100 || t.progress < 15) changed(t) } }
    fun count(t: Tab) { if (t === now) changed(t) }
    open fun ended(t: Tab) { if (t === now && !busy) store() }
    fun touched(t: Tab) { if (t !== now && t === beside) { beside = now; now = t; val a = stage.getChildAt(0); val b = stage.getChildAt(1); shownKey = key(); if (a != null && b != null) ring(); changed(t) }; hideKeys() }
    fun pull(v: Float) { line?.pull = v }
    private var moved = 0
    fun scrolled(t: Tab, y: Int, d: Int) { if (t !== now || top || !P.b("hide_bar") || over != null || alone) return; moved = if (d > 0 == moved > 0) moved + d else d; val b = bar ?: return; if (moved > dp(60) && b.visibility == View.VISIBLE && under.childCount == 0 && (t.web?.contentHeight ?: 0) * resources.displayMetrics.density > stage.height * 1.5f) b.visibility = View.GONE else if ((moved < -dp(24) || y <= 0) && b.visibility != View.VISIBLE) b.visibility = View.VISIBLE }
    /** A line of text at the bottom that goes by itself. */
    fun quiet(t: String, act: String = "", f: (() -> Unit)? = null) { strip("quiet", 5000) { addView(label(t, 14.5f).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END; setPadding(dp(6), 0, dp(6), 0) }, LinearLayout.LayoutParams(0, -2, 1f)); if (f != null) addView(link(act) { unstrip("quiet"); f() }) } }
    fun link(t: String, f: () -> Unit) = label(t, 15f, Pearl.look.accent, true).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); isFocusable = true; background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Pearl.look.line), null, pearl(-1, 14, false)); setOnClickListener { Pearl.tick(it); f() } }
    /** A row between the page and the address bar: find, read aloud, video, offers. */
    fun strip(id: String, ms: Long = 0, f: LinearLayout.() -> Unit): LinearLayout { unstrip(id); bar?.visibility = View.VISIBLE; val v = LinearLayout(this).apply { tag = id; gravity = Gravity.CENTER_VERTICAL; background = pearl(Pearl.look.raised, 20); setPadding(dp(10), dp(4), dp(6), dp(4)); minimumHeight = dp(52); f() }; under.addView(v, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(8), dp(4), dp(8), dp(4)) }); if (ms > 0) v.postDelayed({ (v.parent as? ViewGroup)?.removeView(v) }, ms); return v }
    fun unstrip(id: String) { under.findViewWithTag<View>(id)?.let { under.removeView(it) } }

    // Drawing the window
    private fun key() = "${now?.id}|${now?.let(::kind)}|${beside?.id}|${beside?.let(::kind)}|$wide"
    private fun kind(t: Tab) = if (t.wrong != null) "wrong${t.wrong.hashCode()}" else if (t.empty) "start" else "web"
    fun build() {
        over?.let { root.removeView(it) }; (stage.parent as? ViewGroup)?.removeView(stage); (under.parent as? ViewGroup)?.removeView(under); root.removeAllViews(); shownKey = ""; root.setBackgroundColor(if (Start.hidden) DARK else Pearl.look.ground)
        val b = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; box = b; val tab = when (P.s("strip")) { "always" -> true; "never" -> false; else -> wide } && !alone; strip = null
        if (tab) { val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }; strip = row; b.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row); setPadding(dp(8), dp(6), dp(8), 0) }, -1, dp(46)) }
        bar = if (alone) slim() else bar(); val l = Line(this); line = l
        if (top || alone) { b.addView(bar); if (P.b("marks_bar") && !alone) b.addView(marks()); b.addView(l, -1, dp(3)); b.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f)); b.addView(under) } else { if (P.b("marks_bar")) b.addView(marks()); b.addView(stage, LinearLayout.LayoutParams(-1, 0, 1f)); b.addView(l, -1, dp(3)); b.addView(under); b.addView(bar) }
        root.addView(b, -1, -1); over?.let { root.addView(it, -1, -1) }; film?.let { root.addView(it, -1, -1) }
        root.setOnApplyWindowInsetsListener { _, i -> if (Build.VERSION.SDK_INT >= 30) { val s = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout()); b.setPadding(s.left, s.top, s.right, s.bottom); over?.setPadding(s.left, s.top, s.right, s.bottom) } else @Suppress("DEPRECATION") { b.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom); over?.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom) }; i }
        root.requestApplyInsets(); made = stamp(); paint()
    }
    private fun stamp() = P.all.filter { it.app == "aluminium" && it.type != "act" }.joinToString { P.s(it.key) } + Pearl.look.dark + Pearl.look.accent + Pearl.look.textScale + (P.data("tiles") ?: "")
    private val ink get() = if (Start.hidden) -1 else Pearl.look.ink
    private val fill get() = if (Start.hidden) 0xFF2A3440.toInt() else Pearl.look.surface
    private fun btn(i: Int, t: String, f: () -> Unit) = iconButton(i, t, f).apply { setColorFilter(ink); if (Start.hidden) background = drop(0x22FFFFFF) }
    @SuppressLint("ClickableViewAccessibility") private fun bar(): View {
        val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(6), dp(4), dp(6)) }; val s = LinearLayout.LayoutParams(dp(44), dp(46))
        if (wide) { r.addView(btn(R.drawable.ic_back, "Back") { back(true) }, s); r.addView(btn(R.drawable.ic_forward, "Forward") { now?.web?.goForward() }, s) }
        val pill = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = pearl(fill, 24); isFocusable = true }
        lock = iconView(R.drawable.ic_shield, ink).apply { setPadding(dp(13), dp(13), dp(9), dp(13)); contentDescription = "About this site"; setOnClickListener { Pearl.tick(it); now?.let { t -> if (t.empty) type() else about(t) } } }; pill.addView(lock, dp(42), dp(46))
        addr = label("", 15.5f, ink).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL }; pill.addView(addr, LinearLayout.LayoutParams(0, -1, 1f))
        again = btn(R.drawable.ic_refresh, "Load again") { now?.web?.let { w -> if ((now?.progress ?: 100) < 100) w.stopLoading() else reload() } }; pill.addView(again, dp(42), dp(46))
        if (wide) { star = btn(R.drawable.ic_star, "Star") { act("p_star") }; pill.addView(star, dp(42), dp(46)) } else star = null
        var x0 = 0f; var y0 = 0f; var done = false; val swipe = View.OnTouchListener { v, e -> when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { x0 = e.rawX; y0 = e.rawY; done = false }
            MotionEvent.ACTION_MOVE -> if (!done && P.b("swipe_bar") && tabs.isNotEmpty()) { val dx = e.rawX - x0; val dy = e.rawY - y0; if (abs(dx) > dp(70) && abs(dx) > abs(dy) * 2) { done = true; Pearl.tick(v); turn(if (dx < 0) 1 else -1) } else if (abs(dy) > dp(60) && dy < 0 == !top) { done = true; Pearl.tick(v); overview() }; if (done) { v.isPressed = false; v.cancelLongPress() } }
            MotionEvent.ACTION_UP -> if (done) return@OnTouchListener true }; false }
        pill.setOnClickListener { if (!done) type(now?.url) }; pill.setOnLongClickListener { if (!done) { Pearl.tick(it, true); pillMenu() }; true }; pill.setOnTouchListener(swipe); r.addView(pill, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(2) })
        number = label("1", 13f, ink, true).apply { gravity = Gravity.CENTER; background = Square(ink, dpf(1.9), dpf(7)); contentDescription = "Tabs" }; val hold = FrameLayout(this).apply { isFocusable = true; contentDescription = "Tabs"; background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Pearl.look.line), null, android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.OvalShape())); addView(number, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER)); setOnClickListener { Pearl.tick(it); overview() }; setOnLongClickListener { Pearl.tick(it, true); add(Tab(this@Main), true); true } }; r.addView(hold, s)
        r.addView(btn(R.drawable.ic_more, "Menu") { menu() }, s); return r
    }
    /** The bar of a website that was made into an app. */
    private fun slim(): View { val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), 0, dp(4), 0) }; r.addView(btn(R.drawable.ic_back, "Back") { back() }, dp(40), dp(40)); addr = label("", 15f, ink, true).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END }; r.addView(addr, LinearLayout.LayoutParams(0, -2, 1f)); again = btn(R.drawable.ic_refresh, "Load again") { reload() }; r.addView(again, dp(40), dp(40)); r.addView(btn(R.drawable.ic_more, "Menu") { menu() }, dp(40), dp(40)); lock = null; number = null; star = null; return r }
    private fun marks(): View { val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0) }; Native.run({ Native.arr("aluminium.marks").objects() }) { l -> l.take(40).forEach { m -> val u = m.getString("url"); r.addView(chip(m.getString("title"), Icons.get(u)) { go(u) }, LinearLayout.LayoutParams(-2, dp(34)).apply { marginEnd = dp(6) }) } }; return HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(r, -2, dp(40)) } }
    fun chip(t: String, i: Bitmap?, on: Boolean = false, f: () -> Unit) = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = pearl(if (on) Pearl.look.raised else fill, 16, on); setPadding(dp(11), 0, dp(12), 0); isFocusable = true; if (i != null) addView(ImageView(context).apply { setImageBitmap(i) }, LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(7) }); addView(label(t, 13.5f, if (on) Pearl.look.ink else ink).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(160) }); setOnClickListener { Pearl.tick(it); f() } }

    private fun paint() {
        if (isDestroyed) return; val t = now ?: return; val k = key(); if (k != shownKey) { shownKey = k; fillStage() }
        addr?.text = if (alone) t.name else if (t.reading) "Reading view" else if (t.url.isEmpty()) (if (Start.hidden) "Search privately" else "Search or type an address") else if (P.b("full_url") || wide && t.url.length < 90) t.url.removePrefix("https://").removeSuffix("/") else short(t.url); addr?.alpha = if (t.url.isEmpty()) .7f else 1f
        lock?.apply { setImageResource(if (t.empty) R.drawable.ic_search else if (t.url.startsWith("http:")) R.drawable.ic_warn else if (t.shielded) R.drawable.ic_shield else R.drawable.ic_lock); setColorFilter(if (t.url.startsWith("http:")) Pearl.look.warn else if (t.blocked > 0 && !Start.hidden) Pearl.look.accent else ink) }
        again?.apply { setImageResource(if (t.progress < 100) R.drawable.ic_close else R.drawable.ic_refresh); contentDescription = if (t.progress < 100) "Stop" else "Load again"; visibility = if (t.empty) View.GONE else View.VISIBLE }
        number?.text = if (tabs.size > 99) ":)" else "${tabs.size}"; line?.at = if (t.empty) 100 else t.progress; if (Build.VERSION.SDK_INT >= 28 && !Start.hidden) @Suppress("DEPRECATION") setTaskDescription(android.app.ActivityManager.TaskDescription(if (alone) t.name else "Aluminium", if (alone) t.icon else null))
        star?.let { s -> val u = t.url; Native.run({ Native.ask("aluminium.starred", "url" to u) as Boolean }) { if (u == now?.url) s.setColorFilter(if (it) Pearl.look.accent else ink) } }
        strip?.let { s -> s.removeAllViews(); for (x in tabs) { val on = x === t; s.addView(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = pearl(if (on) Pearl.look.raised else fill, 14, on); alpha = if (x.web == null && !on) .65f else 1f; setPadding(dp(11), 0, 0, 0); isFocusable = true; contentDescription = x.name; if (Build.VERSION.SDK_INT >= 26) tooltipText = x.name
            x.icon?.let { addView(ImageView(context).apply { setImageBitmap(it) }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(7) }) }; if (!x.pinned) { addView(label(x.name, 13.5f, if (on) Pearl.look.ink else ink).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(dp(if (tabs.size > 6) 90 else 150), -2)); addView(iconButton(R.drawable.ic_close, "Close") { close(x) }.apply { setPadding(dp(9), dp(9), dp(9), dp(9)); scaleType = ImageView.ScaleType.CENTER_INSIDE; setColorFilter(if (on) Pearl.look.ink else ink) }, dp(34), dp(34)) } else setPadding(dp(11), 0, dp(4), 0)
            setOnClickListener { front(x) }; setOnLongClickListener { tabMenu(x); true }; setOnContextClickListener { tabMenu(x); true } }, LinearLayout.LayoutParams(-2, dp(38)).apply { marginEnd = dp(4) }) }; s.addView(btn(R.drawable.ic_plus, "New tab") { add(Tab(this), true) }, dp(38), dp(38)) }
    }
    private fun fillStage() {
        stage.removeAllViews(); stage.orientation = if (resources.configuration.screenWidthDp > resources.configuration.screenHeightDp) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        for (t in listOfNotNull(now, beside)) { val f = FrameLayout(this); if (t.wrong != null) f.addView(wrong(t), -1, -1) else if (t.empty) f.addView(startPage(t), -1, -1) else { val w = t.wake(); (w.parent as? ViewGroup)?.removeView(w); f.addView(w, -1, -1); w.onResume(); w.resumeTimers() }
            f.setOnTouchListener { _, _ -> false }; stage.addView(f, if (stage.orientation == LinearLayout.HORIZONTAL) LinearLayout.LayoutParams(0, -1, 1f).apply { if (beside != null) setMargins(dp(3), 0, dp(3), 0) } else LinearLayout.LayoutParams(-1, 0, 1f).apply { if (beside != null) setMargins(0, dp(3), 0, dp(3)) }) }
        ring()
    }
    private fun ring() { for (i in 0 until stage.childCount) { val f = stage.getChildAt(i); val on = beside != null && f is ViewGroup && f.childCount > 0 && f.getChildAt(0) === now?.web; f.foreground = if (on) android.graphics.drawable.GradientDrawable().apply { setStroke(dp(2), Pearl.look.accent); setColor(0) } else null } }
    private fun wrong(t: Tab): View = scroll { val w = t.wrong!!; put(iconView(R.drawable.ic_warn, Pearl.look.warn), 40, dp(56)); put(label(w.title, 23f, bold = true), 4).gravity = Gravity.CENTER; put(label(w.text, 16f, Pearl.look.muted), 4).gravity = Gravity.CENTER
        if (w.ssl == null) button("Try again") { t.load(w.again); changed(t, true) } else button("Go back") { if (t.web?.canGoBack() == true) { t.wrong = null; t.web?.goBack() } else close(t) }
        w.plain?.let { button("Open without security", false) { confirm("Open without security?", "Everybody on this network can read what you see and type there. Never enter a password or card number.", "Open it") { Tab.PLAIN.add(host(it)); t.load(it); changed(t, true) } } }
        w.ssl?.let { button("Open it anyway", false) { confirm("Really open it?", "Someone may be pretending to be this site. Only go on if it is your own device at home, like a router.", "Open it anyway") { Tab.TRUSTED.add(host(it.url)); t.load(it.url); changed(t, true) } } }
        if (!online()) button("Pages kept for offline", false) { shelf("kept") } }
    fun scroll(f: Col.() -> Unit): View = ScrollView(this).apply { setBackgroundColor(if (Start.hidden) DARK else Pearl.look.ground); isVerticalScrollBarEnabled = false; isFillViewport = true; addView(FrameLayout(context).apply { addView(Col(context).apply { gravity = Gravity.CENTER_HORIZONTAL; f() }, FrameLayout.LayoutParams(minOf(resources.displayMetrics.widthPixels, dp(760)), -2, Gravity.CENTER_HORIZONTAL)) }) }

    /** Lays something over the whole window. Back takes it away. */
    fun cover(v: View, end: (() -> Unit)? = null) { closeOver(); over = v; overEnd = end; v.isClickable = true; root.addView(v, -1, -1); root.requestApplyInsets(); if (Pearl.look.motion > 0) { v.alpha = 0f; v.animate().alpha(1f).setDuration(Pearl.ms(140)).start() } }
    fun closeOver() { val v = over ?: return; over = null; root.removeView(v); hideKeys(); overEnd?.let { overEnd = null; it() } }
    fun hideKeys() = getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(root.windowToken, 0)
    fun go(u: String, new: Boolean = false) { closeOver(); val t = now; if (new || t == null) open(u) else { t.load(t.tidy(u)); changed(t, true) } }
    fun reload() { val t = now ?: return; val w = t.wrong; if (t.reading) t.load(t.url) else if (w != null) t.load(w.again) else t.web?.reload() ?: t.wake(); changed(t, true) }

    @Deprecated("Deprecated in Java") override fun onBackPressed() = back()
    fun back(page: Boolean = false) {
        if (film != null) return unfull(); if (over != null) return closeOver(); val t = now; if (under.childCount > 0 && listOf("find", "zap").any { under.findViewWithTag<View>(it) != null }) { unfind(); unzap(); return }
        if (t == null) return finish(); if (t.reading) { t.load(t.url); return changed(t, true) }; if (t.wrong != null && t.web?.canGoBack() != true) { t.wrong = null; t.url = ""; t.title = ""; t.sleep(); t.state = null; return changed(t, true) }
        if (t.web?.canGoBack() == true) { t.wrong = null; t.web?.goBack(); return changed(t) }; if (page) return
        if (beside != null) { beside = null; return changed(t, true) }; if (t.from != null && t.from in tabs || t.popup) return close(t, false); if (alone) return finish(); moveTaskToBack(true)
    }

    // Keys of a real keyboard, as on a computer
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(e); val c = e.isCtrlPressed; val s = e.isShiftPressed; val t = now
        val done = when {
            e.keyCode == KeyEvent.KEYCODE_F5 || c && e.keyCode == KeyEvent.KEYCODE_R -> { if (s) t?.web?.clearCache(true); reload(); true }
            e.keyCode == KeyEvent.KEYCODE_F12 || c && s && e.keyCode == KeyEvent.KEYCODE_I -> { act("p_tools"); true }
            e.keyCode == KeyEvent.KEYCODE_F6 || c && e.keyCode == KeyEvent.KEYCODE_L -> { type(t?.url); true }
            e.keyCode == KeyEvent.KEYCODE_ESCAPE -> if (film != null || over != null || under.childCount > 0) { back(); true } else { t?.web?.stopLoading(); false }
            e.isAltPressed && e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> { back(true); true }; e.isAltPressed && e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> { t?.web?.goForward(); true }
            c && e.keyCode == KeyEvent.KEYCODE_TAB -> { turn(if (s) -1 else 1); true }
            c && !alone -> when (e.keyCode) { KeyEvent.KEYCODE_T -> { if (s) reopen() else { add(Tab(this), true); type() }; true }; KeyEvent.KEYCODE_W -> { t?.let { close(it) }; true }; KeyEvent.KEYCODE_N -> { act(if (s) "t_private" else "t_window"); true }; KeyEvent.KEYCODE_F -> { act("p_find"); true }; KeyEvent.KEYCODE_D -> { act("p_star"); true }; KeyEvent.KEYCODE_H -> { act("b_history"); true }; KeyEvent.KEYCODE_J -> { act("b_down"); true }; KeyEvent.KEYCODE_P -> { act("p_print"); true }; KeyEvent.KEYCODE_S -> { act("p_keep"); true }
                KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_NUMPAD_ADD -> { zoom(10); true }; KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> { zoom(-10); true }; KeyEvent.KEYCODE_0 -> { zoom(0); true }; in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_8 -> { tabs.getOrNull(e.keyCode - KeyEvent.KEYCODE_1)?.let(::front); true }; KeyEvent.KEYCODE_9 -> { front(tabs.last()); true }; else -> false }
            else -> false }
        return done || super.dispatchKeyEvent(e)
    }

    // Films over the whole screen, and floating ones
    fun full(v: View, c: WebChromeClient.CustomViewCallback) { if (film != null) return c.onCustomViewHidden(); film = v; filmEnd = c; v.setBackgroundColor(Color.BLACK); root.addView(v, -1, -1); bars(false); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); now?.js(js(this, "video").replace("@W@", "\"state\"").replace("@X@", "0")) { r -> runCatching { JSONObject(r) }.getOrNull()?.let { if (it.optInt("w") > it.optInt("h")) requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE } } }
    fun unfull() { val v = film ?: return; film = null; root.removeView(v); filmEnd?.onCustomViewHidden(); filmEnd = null; bars(true); window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    private fun bars(show: Boolean) { if (Build.VERSION.SDK_INT >= 30) window.insetsController?.let { if (show) it.show(WindowInsets.Type.systemBars()) else { it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; it.hide(WindowInsets.Type.systemBars()) } } else @Suppress("DEPRECATION") { val f = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY; window.decorView.systemUiVisibility = window.decorView.systemUiVisibility.let { if (show) it and f.inv() else it or f } } }
    var floating = false
    fun popOut() { now?.js(js(this, "video").replace("@W@", "\"state\"").replace("@X@", "0")) { r -> val o = runCatching { JSONObject(r) }.getOrNull(); val w = o?.optInt("w") ?: 0; val h = o?.optInt("h") ?: 0; if (w < 1 || h < 1) return@js quiet("There is no video on this page"); if (film == null) video("alone", "1"); floating = true; box?.let { b -> for (i in 0 until b.childCount) if (b.getChildAt(i) !== stage) b.getChildAt(i).visibility = View.GONE }
        val k = (w.toFloat() / h).coerceIn(.42f, 2.38f); if (runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational((k * 1000).toInt(), 1000)).build()) }.getOrDefault(false) == false) { floating = false; video("alone", "0"); build(); quiet("Floating videos are switched off for Aluminium in Android's settings") } } }
    fun video(what: String, x: String = "0", f: ((String) -> Unit)? = null) { now?.js(js(this, "video").replace("@W@", quote(what)).replace("@X@", x), f) }
    override fun onPictureInPictureModeChanged(on: Boolean, c: Configuration) { super.onPictureInPictureModeChanged(on, c); if (!on && floating) { floating = false; if (film == null) video("alone", "0"); build() } }
    override fun onUserLeaveHint() { super.onUserLeaveHint(); if (film != null && P.b("popout") && !floating) { floating = true; val v = film!!; val k = (v.width.toFloat() / v.height.coerceAtLeast(1)).coerceIn(.42f, 2.38f); if (!runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational((k * 1000).toInt(), 1000)).build()) }.getOrDefault(false)) floating = false } }

    // Coming and going
    override fun onPause() { super.onPause(); Tilt.stop(this); store(); CookieManager.getInstance().flush(); keep("blocked", "${Shield.total}"); if (P.b("background") && !floating) now?.let { t -> t.web?.stay = true; t.js(js(this, "video").replace("@W@", "\"state\"").replace("@X@", "0")) { r -> val on = runCatching { JSONObject(r).optBoolean("playing") }.getOrDefault(false); if (on || ear != null) Play.start(this, t.name) else { t.web?.stay = false; if (!shown) t.web?.onPause() } } } }
    private var shown = false
    override fun onStart() { super.onStart(); shown = true; front = this }
    override fun onStop() { super.onStop(); shown = false; now?.web?.let { if (!it.stay && !floating) it.onPause() } }
    override fun onResume() { super.onResume(); Play.stop(this); listOfNotNull(now, beside).forEach { it.web?.let { w -> w.stay = false; w.onResume(); w.resumeTimers() } }; Pearl.load(this); Tilt.start(this); if (made.isNotEmpty() && made != stamp()) renew() }
    override fun onDestroy() { super.onDestroy(); if (front === this) front = null; hush(); tabs.forEach { t -> t.web?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }; t.web = null }; if (keeps && isFinishing && P.b("clear_exit")) Clear.run(this, setOf("cookies", "cache", "history", "tabs"), 0) {} }
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); if (floating) return; if (c.uiMode != theme) { theme = c.uiMode; Pearl.load(this); renew() } else build() }
    override fun onTrimMemory(l: Int) { super.onTrimMemory(l); if (l >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) tabs.filter { it !== now && it !== beside && it.web != null }.forEach { it.sleep() } }
    /** Options or colours changed: every page is drawn anew with them. */
    fun renew() { Pearl.window(this); Shield.load(this); tabs.forEach { if (it.web != null) it.sleep() }; build() }

    fun result(i: Intent, f: (Int, Intent?) -> Unit) { val n = ++code; waits[n] = f; runCatching { @Suppress("DEPRECATION") startActivityForResult(i, n) }.onFailure { waits.remove(n); f(0, null) } }
    @Deprecated("Deprecated in Java") override fun onActivityResult(q: Int, r: Int, d: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(q, r, d); waits.remove(q)?.invoke(r, d) }
    fun need(p: Array<String>, f: (Boolean) -> Unit) { if (p.all { checkSelfPermission(it) == 0 }) return f(true); val n = ++code; grants[n] = f; requestPermissions(p, n) }
    override fun onRequestPermissionsResult(q: Int, p: Array<String>, g: IntArray) { super.onRequestPermissionsResult(q, p, g); grants.remove(q)?.invoke(g.isNotEmpty() && g.any { it == 0 }) }
    fun listening(v: View?) { ear = v }
    private fun unlisten() { if (ear != null) { hush(); ear = null } }
    companion object { const val GO = "com.expstudio.atlarilic.aluminium.GO"; const val DARK = 0xFF161D25.toInt(); var front: Main? = null
        fun open(c: Context, u: String) = c.startActivity(Intent(c, if (Start.hidden) Private::class.java else Main::class.java).setAction(GO).putExtra("u", u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
/** The thin line that shows how far a page is. */
class Line(c: Context) : View(c) { private val p = Paint(); var at = 100; set(v) { field = v; invalidate() }; var pull = 0f; set(v) { field = v; invalidate() }
    override fun onDraw(c: Canvas) { p.color = Pearl.look.accent; val k = if (pull > 0) pull else if (at in 1..99) at / 100f else return; val w = width * k; if (pull > 0) c.drawRect((width - w) / 2, 0f, (width + w) / 2, height.toFloat(), p) else c.drawRect(0f, 0f, w, height.toFloat(), p) } }
class Square(private val ink: Int, private val w: Float, private val r: Float) : android.graphics.drawable.Drawable() { private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = w; color = ink }
    override fun draw(c: Canvas) { val b = RectF(bounds); b.inset(w, w); c.drawRoundRect(b, r, r, p) }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT }
