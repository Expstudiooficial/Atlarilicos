package com.expstudio.atlarilic.shore

import android.annotation.SuppressLint
import android.app.Activity
import android.content.*
import android.content.pm.ActivityInfo
import android.graphics.*
import android.hardware.input.InputManager
import android.os.*
import android.provider.Settings
import android.text.*
import android.view.*
import android.view.inputmethod.InputMethodManager
import android.widget.*
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.hypot

/** One open app on a computer screen, as Crew tells it. */
class Win(o: JSONObject) { val task = o.getInt("task"); val display = o.getInt("display"); val app: String = o.getString("app"); val pkg = app.substringBefore('/'); val seen = o.optBoolean("seen"); val mode = o.optInt("mode"); val box: Rect? = o.optJSONArray("box")?.let { Rect(it.getInt(0), it.getInt(1), it.getInt(2), it.getInt(3)) } }

/**
 * The phone as a computer. Android starts this on every screen that gets plugged in: wallpaper and icons here,
 * the taskbar and start menu above the windows. Moving, resizing and snapping the windows is Android's own.
 */
class Desk : Activity() {
    val id: Int get() = if (Build.VERSION.SDK_INT >= 30) display?.displayId ?: 0 else 0
    private lateinit var root: FrameLayout; private var bar: Taskbar? = null
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); P.init(this); Theme.apply(this); Pearl.window(this); Apps.load(this); Board.load()
        if (id == 0) { requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE; if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { leave() } }
        root = FrameLayout(this); setContentView(root); open[id] = this
        if (id != 0 && P.b("desk_tell")) runCatching { notify(this, 71, "This phone is a computer now", "Tap to use the phone as its mouse and keyboard.", R.drawable.ic_window, Pad::class.java) }
    }
    override fun onStart() { super.onStart(); draw() }
    // On the phone's own screen the taskbar goes when the home screen or a full screen app comes. On a monitor it stays.
    override fun onStop() { super.onStop(); if (id == 0) { bar?.gone(); bar = null } }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); draw() }
    override fun onDestroy() { super.onDestroy(); bar?.gone(); bar = null; if (open[id] === this) open.remove(id); if (id != 0) getSystemService(android.app.NotificationManager::class.java).cancel(71) }
    @Deprecated("Deprecated in Java") override fun onBackPressed() { if (id == 0) leave() }
    /** On a PC its program turns the phone back, and tells us when. */
    fun leave() { if (PcMode.on) PcMode.ask(false) else away() }
    fun away() { bar?.gone(); bar = null; finish(); startActivity(Intent(this, Home::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    private fun draw() {
        root.removeAllViews(); val wall = Wall(this).also { it.reload() }; root.addView(wall, -1, -1); val light = wall.light(); val low = dp(P.i("desk_bar")); val m = resources.displayMetrics
        if (P.b("desk_icons")) {
            val px = dp(52); val w = dp(104); val h = dp(108); val rows = ((m.heightPixels - low - dp(24)) / h).coerceAtLeast(1)
            val apps = (Board.pages.flatten() + Board.dock).flatMap { it.ids }.distinct().mapNotNull { Apps[it] }.ifEmpty { Apps.visible() }.take(rows * 3)
            apps.forEachIndexed { i, a -> root.addView(tile(this, a, px, if (light) 0xFF10243A.toInt() else Color.WHITE, !light) { start(this, a, id) }, FrameLayout.LayoutParams(w, h).apply { leftMargin = dp(12) + i / rows * w; topMargin = dp(12) + i % rows * h }) }
        }
        bar?.gone(); bar = null
        root.setOnApplyWindowInsetsListener { _, i -> i }
        root.post { if (id == 0 && PcMode.on) PcMode.show() else if (bar == null && !isDestroyed && root.isAttachedToWindow) bar = Taskbar(this, id).also { it.show() } }
    }
    companion object {
        val open = HashMap<Int, Desk>(); private var step = 0
        /** Opens an app in a window on that screen. */
        fun start(c: Context, a: App, id: Int) {
            val m = c.resources.displayMetrics; val low = c.dp(P.i("desk_bar")); val tall = m.heightPixels - low; val w = m.widthPixels * P.i("desk_w") / 100; val h = tall * P.i("desk_h") / 100; val k = c.dp(30) * (step++ % 5)
            val x = ((m.widthPixels - w) / 2 - c.dp(60) + k).coerceIn(0, m.widthPixels - w); val y = ((tall - h) / 2 - c.dp(40) + k).coerceIn(0, tall - h); Open.app(open[id] ?: c, a, true, Rect(x, y, x + w, y + h), screen = id)
        }
        fun tile(c: Context, a: App, px: Int, ink: Int, shade: Boolean, f: () -> Unit) = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(c.dp(6), c.dp(10), c.dp(6), 0); contentDescription = a.name; isFocusable = true
            background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Pearl.alpha(Pearl.look.accent, .25f)), null, c.pearl(Color.WHITE, 16, false))
            addView(ImageView(c).apply { setImageBitmap(Apps.icon(c, a, px)) }, px, px)
            addView(c.label(a.name, 13f, ink).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END; if (shade) setShadowLayer(c.dpf(3), 0f, c.dpf(1), 0xB0000000.toInt()) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(4) })
            setOnClickListener { Pearl.tick(it); f() }
        }
    }
}

/** Start button, apps, clock. It lies above every window, so it belongs to the gesture service, which may do that. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Taskbar(private val host: Context, private val id: Int) {
    private val hands = Hands.now
    private val c: Context = hands?.let { h -> h.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(id)?.let { h.createDisplayContext(it) } } ?: host
    private val wm = c.getSystemService(WindowManager::class.java)
    private val kind = if (hands != null) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY else WindowManager.LayoutParams.TYPE_APPLICATION_PANEL
    private val l = Pearl.look; 
    /** Android draws a plain bar of its own on big screens. This one lies over it, so it must not be lower. */
    private fun theirs() = if (Build.VERSION.SDK_INT < 30) 0 else runCatching { wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom }.getOrDefault(0)
    private val high = maxOf(c.dp(P.i("desk_bar")), theirs().coerceAtMost(c.dp(90))); private var menu: View? = null; private var wins: List<Win> = emptyList(); private var shown = false; private var hidden = false; private var peek = 0L
    private val apps = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
    private val power = c.label("", 13f, l.muted)
    private val bar = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL; background = c.pearl(l.surface, 0); setPadding(c.dp(10), 0, c.dp(14), 0); contentDescription = "Taskbar"
        addView(c.iconButton(R.drawable.ic_grid, "Start") { start() }.apply { setColorFilter(l.accent) }, high - c.dp(8), high - c.dp(8))
        addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(apps) }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = c.dp(8) })
        addView(power, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = c.dp(14) })
        addView(TextClock(c).apply { format12Hour = "h:mm a\nEEE d MMM"; format24Hour = "HH:mm\nEEE d MMM"; setTextColor(l.ink); textSize = 13f * l.textScale; typeface = l.font; gravity = Gravity.END }, -2, -2)
    }
    private fun lp(w: Int, h: Int, g: Int, y: Int, focus: Boolean) = WindowManager.LayoutParams(w, h, kind, (if (focus) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
        gravity = g; this.y = y; title = "Atlarilic taskbar"; if (hands == null) token = (host as? Activity)?.window?.decorView?.windowToken; if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0 }
    private val tick = object : Runnable { override fun run() { if (!shown) return; look(); bar.postDelayed(this, 1500) } }
    fun show() {
        if (runCatching { wm.addView(bar, lp(-1, high, Gravity.BOTTOM, 0, false)) }.isFailure) return
        shown = true; fill(); tick.run()
        bar.setOnTouchListener { _, e -> if (hidden && e.actionMasked == MotionEvent.ACTION_DOWN) { up(); true } else false }; bar.setOnHoverListener { _, _ -> if (hidden) up(); false }
    }
    fun gone() { close(); if (shown) { shown = false; runCatching { wm.removeViewImmediate(bar) } } }
    private fun up() { peek = SystemClock.uptimeMillis() + 4000; hide(false) }
    /** Under a film or a game only a thin line stays. The pointer or a finger at the edge brings the bar back. */
    private fun hide(yes: Boolean) { if (hidden == yes) return; hidden = yes; bar.alpha = if (yes) .02f else 1f; for (i in 0 until bar.childCount) bar.getChildAt(i).visibility = if (yes) View.INVISIBLE else View.VISIBLE; runCatching { wm.updateViewLayout(bar, lp(-1, if (yes) c.dp(5) else high, Gravity.BOTTOM, 0, false)) } }

    private fun look() {
        val m = c.getSystemService(BatteryManager::class.java); power.text = m.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 1..100 }?.let { "$it%" } ?: ""
        Native.run({ (Grip.ask("tasks") as JSONArray).objects().map(::Win).filter { it.display == id && !it.app.startsWith("${c.packageName}/.Desk") && !it.app.contains(".Home") && !it.pkg.startsWith("com.android.launcher") } }) { w ->
            val change = w.map { it.task } != wins.map { it.task } || w.map { it.seen } != wins.map { it.seen }; wins = w; if (change) fill()
            val tall = c.resources.displayMetrics.heightPixels; val top = w.firstOrNull { it.seen }; 
            // Where Android keeps room for a bar, it gives it up only for films and games.
            val whole = if (theirs() > 0 && Build.VERSION.SDK_INT >= 30) runCatching { !wm.currentWindowMetrics.windowInsets.isVisible(WindowInsets.Type.navigationBars()) }.getOrDefault(false) else top?.mode == 1
            hide(P.b("desk_hide") && menu == null && whole && SystemClock.uptimeMillis() > peek)
            // A window as high as the screen ends where the bar begins.
            for (x in w) { val b = x.box ?: continue; if (x.seen && x.mode == 5 && b.top <= c.dp(8) && b.bottom > tall - high + c.dp(2)) Native.run({ Grip.ask("place", "task" to x.task, "l" to b.left, "t" to b.top, "r" to b.right, "b" to tall - high) }) {} }
        }
    }
    private fun fill() {
        apps.removeAllViews(); val pinned = Board.dock.flatMap { it.ids }.mapNotNull { Apps[it] }; val px = high - c.dp(20)
        val rest = wins.sortedBy { it.task }.filter { w -> pinned.none { it.pkg == w.pkg } }.mapNotNull { w -> Apps.byPkg(w.pkg) }.distinctBy { it.id }
        for (a in pinned + rest) { val mine = wins.filter { it.pkg == a.pkg }
            apps.addView(FrameLayout(c).apply {
                contentDescription = a.name + if (mine.isEmpty()) "" else ", open"; if (Build.VERSION.SDK_INT >= 26) tooltipText = a.name
                addView(ImageView(c).apply { setImageBitmap(Apps.icon(c, a, px)) }, FrameLayout.LayoutParams(px, px, Gravity.CENTER))
                if (mine.isNotEmpty()) addView(View(c).apply { background = c.pearl(if (mine.any { it.seen }) l.accent else l.line, 2, false) }, FrameLayout.LayoutParams(c.dp(if (mine.first().seen) 20 else 8), c.dp(3), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = c.dp(3) })
                setOnClickListener { Pearl.tick(it); close(); val w = mine.firstOrNull(); if (w == null) Desk.start(c, a, id) else ask("front", w) }
                setOnLongClickListener { more(a, mine); true }; setOnContextClickListener { more(a, mine); true }
            }, high - c.dp(4), high) }
    }
    private fun ask(what: String, w: Win) = Native.run({ Grip.ask(what, "task" to w.task) }, { Toast.makeText(c, it, Toast.LENGTH_SHORT).show() }) { look() }
    private fun more(a: App, mine: List<Win>) = panel(c.dp(250), Gravity.BOTTOM or Gravity.LEFT, false) { row(a.name, "Open another window", R.drawable.ic_window) { close(); Desk.start(c, a, id) }; if (mine.isNotEmpty()) row("Close", if (mine.size > 1) count(mine.size, "window") else "", R.drawable.ic_close, tint = l.danger) { close(); mine.forEach { ask("end", it) } } }

    private fun close() { menu?.let { runCatching { wm.removeViewImmediate(it) } }; menu = null }
    private fun panel(w: Int, g: Int, focus: Boolean, h: Int = -2, build: Col.() -> Unit) {
        close(); val col = Col(c).apply { background = c.pearl(l.ground, 26); setPadding(c.dp(16), c.dp(14), c.dp(16), c.dp(14)); build() }
        val v = object : FrameLayout(c) {
            override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) post { close() }; return true }
            override fun dispatchKeyEvent(e: KeyEvent): Boolean { if (e.keyCode == KeyEvent.KEYCODE_ESCAPE || e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) close(); return true }; return super.dispatchKeyEvent(e) }
        }.apply { addView(col, -1, -1) }
        if (runCatching { wm.addView(v, lp(w, h, g, high + c.dp(8), focus).apply { x = c.dp(8); softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING }) }.isSuccess) menu = v
        if (l.motion > 0) { col.translationY = c.dpf(24); col.alpha = 0f; col.animate().translationY(0f).alpha(1f).setDuration(Pearl.ms(160)).start() }
    }
    private fun start() {
        if (menu != null) return close()
        Apps.load(c); val m = c.resources.displayMetrics; val w = minOf(c.dp(640), m.widthPixels - c.dp(16)); val h = minOf(c.dp(620), m.heightPixels - high - c.dp(24)); val cols = (w - c.dp(32)) / c.dp(100); val px = c.dp(48)
        panel(w, Gravity.BOTTOM or Gravity.LEFT, true, h) {
            var found = Apps.visible(); val grid = GridView(c).apply { numColumns = cols; verticalSpacing = c.dp(6); selector = android.graphics.drawable.ColorDrawable(0); isVerticalScrollBarEnabled = false }
            val ad = object : BaseAdapter() { override fun getCount() = found.size; override fun getItem(i: Int) = found[i]; override fun getItemId(i: Int) = i.toLong(); override fun getView(i: Int, v: View?, p: ViewGroup): View = Desk.tile(c, found[i], px, l.ink, false) { close(); Desk.start(c, found[i], id) }.apply { layoutParams = AbsListView.LayoutParams(-1, c.dp(104)) } }
            grid.adapter = ad; val q = field("Search apps") { found.firstOrNull()?.let { a -> close(); Desk.start(c, a, id) } }
            q.addTextChangedListener(After { t -> found = if (t.isBlank()) Apps.visible() else Apps.search(t.trim()).first; ad.notifyDataSetChanged() })
            addView(grid, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = c.dp(6); bottomMargin = c.dp(6) })
            addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL
                addView(c.iconButton(R.drawable.ic_sliders, "Control") { close(); Apps.list.firstOrNull { it.id.endsWith(".Helm") }?.let { Desk.start(c, it, id) } }, c.dp(44), c.dp(44))
                if (id != 0) addView(c.iconButton(R.drawable.ic_app, "Use the phone as mouse and keyboard") { close(); runCatching { c.startActivity(Intent(c, Pad::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), android.app.ActivityOptions.makeBasic().setLaunchDisplayId(0).toBundle()) } }, c.dp(44), c.dp(44))
                addView(View(c), LinearLayout.LayoutParams(0, 1, 1f))
                if (id == 0) addView(c.iconButton(R.drawable.ic_back, "Back to the phone") { close(); (host as? Desk)?.leave() }, c.dp(44), c.dp(44))
                addView(c.iconButton(R.drawable.ic_power, "Lock") { close(); Hands.now?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) }, c.dp(44), c.dp(44))
            }, LinearLayout.LayoutParams(-1, -2))
            q.requestFocus()
        }
    }
}

/** The arrow of the touchpad. Android draws one only for a real mouse. */
object Arrow {
    private var v: View? = null; private var wm: WindowManager? = null; private var on = -1
    private class Shape(c: Context) : View(c) { private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path().apply { val u = c.dpf(1); moveTo(0f, 0f); lineTo(0f, 19 * u); lineTo(5 * u, 15 * u); lineTo(8.5f * u, 22 * u); lineTo(12 * u, 20.4f * u); lineTo(8.6f * u, 13.6f * u); lineTo(15 * u, 13.4f * u); close(); offset(u, u) }
        override fun onDraw(k: Canvas) { p.style = Paint.Style.FILL; p.color = Color.WHITE; k.drawPath(path, p); p.style = Paint.Style.STROKE; p.strokeWidth = context.dpf(1.4f); p.color = Color.BLACK; p.strokeJoin = Paint.Join.ROUND; k.drawPath(path, p) } }
    fun put(id: Int, x: Int, y: Int) {
        val h = Hands.now ?: return; if (on != id) hide()
        val lp = WindowManager.LayoutParams(h.dp(20), h.dp(26), WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.LEFT; this.x = x; this.y = y; title = "Pointer"; if (Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0 }
        if (v == null) { val d = h.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(id) ?: return; val c = h.createDisplayContext(d); wm = c.getSystemService(WindowManager::class.java); val s = Shape(c); if (runCatching { wm!!.addView(s, lp) }.isSuccess) { v = s; on = id } } else runCatching { wm!!.updateViewLayout(v, lp) }
    }
    fun hide() { v?.let { runCatching { wm?.removeViewImmediate(it) } }; v = null; on = -1 }
}

/** The phone as mouse and keyboard for the big screen. */
class Pad : Activity() {
    private val id: Int get() = Desk.open.keys.filter { it != 0 }.maxOrNull() ?: -1
    private var x = .5f; private var y = .5f; private val work = HandlerThread("pad").apply { start() }; private val lane by lazy { Handler(work.looper) }
    private fun size(): Point { val p = Point(); @Suppress("DEPRECATION") getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(id)?.getRealSize(p); return p }
    private fun send(what: String, v: Float = 0f, h: Float = 0f) { val d = id; if (d < 0) return; val (a, b) = x to y; if (what == "move" || what == "drag") lane.removeCallbacksAndMessages("move")
        val go = { runCatching { Grip.ask("mouse", "display" to d, "do" to what, "x" to a, "y" to b, "v" to v, "h" to h) }.onFailure { e -> runOnUiThread { say.text = e.message } }; Unit }; if (what == "move" || what == "drag") lane.postAtTime(go, "move", SystemClock.uptimeMillis()) else lane.post(go) }
    private lateinit var say: TextView
    private fun go(dx: Float, dy: Float, drag: Boolean) { val z = size(); if (z.x == 0) return; val fast = P.i("desk_speed") / 100f * (1 + hypot(dx, dy) / dpf(22)); x = (x + dx * fast / z.x).coerceIn(0f, .999f); y = (y + dy * fast / z.y).coerceIn(0f, .999f); Arrow.put(id, (x * z.x).toInt(), (y * z.y).toInt()); send(if (drag) "drag" else "move") }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); P.init(this); Theme.apply(this); Pearl.window(this); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val l = Pearl.look; val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(l.ground) }
        say = label("", 14f, l.muted).apply { gravity = Gravity.CENTER; setPadding(dp(16), dp(10), dp(16), dp(10)) }
        val pad = Surface(this).apply { background = pearl(l.surface, 28); contentDescription = "Touchpad" }
        val type = Typer(this)
        box.addView(say, -1, -2); box.addView(pad, LinearLayout.LayoutParams(-1, 0, 1f).apply { setMargins(dp(14), 0, dp(14), dp(10)) })
        box.addView(LinearLayout(this).apply { setPadding(dp(14), 0, dp(14), dp(12))
            fun b(i: Int, t: String, f: () -> Unit) = addView(iconButton(i, t, f).apply { background = pearl(l.surface, 18) }, LinearLayout.LayoutParams(0, dp(56), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
            b(R.drawable.ic_back, "Back") { key(KeyEvent.KEYCODE_BACK) }; b(R.drawable.ic_edit, "Keyboard") { type.requestFocus(); getSystemService(InputMethodManager::class.java).showSoftInput(type, 0) }; b(R.drawable.ic_more, "Right click") { send("right") }; b(R.drawable.ic_close, "Close") { finish() } }, -1, -2)
        box.addView(type, 1, 1)
        box.setOnApplyWindowInsetsListener { v, i -> if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout()).let { v.setPadding(it.left, it.top, it.right, it.bottom) }; i }
        setContentView(box)
    }
    override fun onResume() { super.onResume(); say.text = if (id < 0) "No big screen is connected." else "Slide to move, tap to click. Two fingers scroll. Tap twice and hold to drag."; if (id >= 0) { val z = size(); Arrow.put(id, (x * z.x).toInt(), (y * z.y).toInt()) } }
    override fun onPause() { super.onPause(); Arrow.hide() }
    override fun onDestroy() { super.onDestroy(); work.quitSafely() }
    private fun key(c: Int) { val d = id; if (d >= 0) lane.post { runCatching { Grip.ask("key", "display" to d, "code" to c) } } }

    private inner class Surface(c: Context) : View(c) {
        private var lx = 0f; private var ly = 0f; private var way = 0f; private var at = 0L; private var most = 0; private var lastTap = 0L; private var drag = false; private val slop = ViewConfiguration.get(c).scaledTouchSlop
        @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean {
            fun mid(f: (Int) -> Float) = (0 until e.pointerCount).map(f).average().toFloat()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lx = e.x; ly = e.y; way = 0f; at = e.eventTime; most = 1; drag = e.eventTime - lastTap < 280; if (drag) send("down") }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> { most = maxOf(most, e.pointerCount); lx = Float.NaN }
                MotionEvent.ACTION_MOVE -> { val nx = mid(e::getX); val ny = mid(e::getY); if (!lx.isNaN()) { val dx = nx - lx; val dy = ny - ly; way += hypot(dx, dy)
                    if (e.pointerCount > 1) { if (way > slop) send("scroll", dy / dpf(26), -dx / dpf(26)) } else if (most == 1 && (way > slop / 2 || drag)) go(dx, dy, drag) }; lx = nx; ly = ny }
                MotionEvent.ACTION_UP -> { val quick = way < slop && e.eventTime - at < 260
                    if (drag) { send("up"); lastTap = 0; if (quick) { send("click") } } else if (quick) { send(if (most > 1) "right" else "click"); lastTap = if (most > 1) 0 else e.eventTime; if (Pearl.look.motion > 0) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }; drag = false }
                MotionEvent.ACTION_CANCEL -> { if (drag) send("up"); drag = false }
            }
            return true
        }
    }
    /** Takes what the phone's keyboard writes and passes it on, letter by letter. */
    private inner class Typer(c: Context) : EditText(c) {
        private var busy = false
        init { alpha = 0f; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI or android.view.inputmethod.EditorInfo.IME_ACTION_GO; setText(" "); setSelection(1); setOnEditorActionListener { _, _, _ -> key(KeyEvent.KEYCODE_ENTER); true }
            addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable) { if (busy) return; val t = s.toString(); val d = this@Pad.id; if (t.isEmpty()) key(KeyEvent.KEYCODE_DEL) else if (t.length > 1 && d >= 0) { val n = t.removePrefix(" "); lane.post { runCatching { Grip.ask("text", "display" to d, "text" to n) } } }; busy = true; s.replace(0, s.length, " "); busy = false; setSelection(length()) } }) }
    }
}

/** Mouse on the phone itself: with the option on, the phone gets the taskbar as long as one is plugged in. */
class Mouse(private val s: Hands) : InputManager.InputDeviceListener {
    private val im = s.getSystemService(InputManager::class.java); private var bar: Taskbar? = null
    fun listen() { im.registerInputDeviceListener(this, Native.ui); look() }
    fun stop() { im.unregisterInputDeviceListener(this); bar?.gone(); bar = null }
    fun look() { val yes = P.b("desk_phone") && here(); if (yes == (bar != null)) return; bar?.gone(); bar = if (yes) { Board.load(); Taskbar(s, 0).also { it.show() } } else null }
    override fun onInputDeviceAdded(i: Int) = look(); override fun onInputDeviceRemoved(i: Int) = look(); override fun onInputDeviceChanged(i: Int) = look()
    companion object { fun here() = InputDevice.getDeviceIds().any { i -> InputDevice.getDevice(i)?.let { d -> !d.isVirtual && (Build.VERSION.SDK_INT < 29 || d.isExternal) && d.supportsSource(InputDevice.SOURCE_MOUSE) } == true } }
}

/** Computer mode of the program on a PC: its button and F11 turn the phone on its side and into a desktop, and back. */
object PcMode {
    @Volatile var on = false; private set; @Volatile private var running = false
    /** In computer mode the taskbar stays while windows come and go. It covers the one that Android draws for big screens. */
    private var bar: Taskbar? = null
    fun show() { if (on && bar == null && Hands.now != null) bar = Taskbar(Hands.now!!, 0).also { it.show() } }
    fun listen(c: Context) {
        if (!Updates.onPc || running) return; running = true
        kotlin.concurrent.thread(isDaemon = true, name = "pc") { var n = 0L; while (Hands.now != null) runCatching { val o = Updates.pc("wait $n", 60_000); n = o.getLong("n"); val yes = o.getBoolean("on"); if (yes != on) turn(c, yes, o.optDouble("shape", 0.0)) }.onFailure { SystemClock.sleep(if (it is EngineError) 60_000 else 3000) }; running = false }
    }
    /** The program lays the phone on its right side. Android follows only while turning by itself is on, so here it is told. */
    private fun turn(c: Context, yes: Boolean, shape: Double) {
        on = yes; val r = c.contentResolver; if (yes && P.data("pcmode") == null) P.save("pcmode", "${Settings.System.getInt(r, Settings.System.ACCELEROMETER_ROTATION, 1)} ${Settings.System.getInt(r, Settings.System.USER_ROTATION, 0)}")
        val wide = if (yes) monitor(c, shape) else null; runCatching { if (yes) { Grip.ask("density", "dpi" to 240); Grip.ask("hold", "turn" to 3); if (wide != null) Grip.ask("size", "w" to wide.first, "h" to wide.second) } else undo() }.onFailure { android.util.Log.w("Atlarilic", "Computer mode: ${it.message}") }
        Native.ui.postDelayed({ bar?.gone(); bar = null; if (yes) { show(); front(c) } else Desk.open[0]?.away(); Hands.now?.panel() }, 500)
        // The desktop has the monitor's shape now. The program pushes the empty edges off the monitor, and if it cannot, the desktop gets the whole phone.
        if (wide != null) { SystemClock.sleep(1500); if (!runCatching { Updates.pc("fits $shape", 20_000).optBoolean("fits") }.getOrDefault(false)) runCatching { Grip.ask("size", "w" to 0, "h" to 0) } }
    }
    /** The phone's size, standing, with which it has the shape of the monitor when it lies. */
    private fun monitor(c: Context, shape: Double): Pair<Int, Int>? { val m = c.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(0).mode; val s = minOf(m.physicalWidth, m.physicalHeight); val l = maxOf(m.physicalWidth, m.physicalHeight)
        if (shape < 1.2 || shape > 4 || kotlin.math.abs(shape * s / l - 1) < .02) return null; return if (shape * s < l) s to ((shape * s / 2).toInt() * 2) else ((l / shape / 2).toInt() * 2) to l }
    private fun undo() { Grip.ask("size", "w" to 0, "h" to 0); Grip.ask("density", "dpi" to 0); val was = P.data("pcmode")?.split(' ')?.mapNotNull { it.toIntOrNull() }.orEmpty(); if (was.size == 2) Grip.ask("hold", "turn" to if (was[0] == 1) -1 else was[1]); P.save("pcmode", null) }
    fun front(c: Context) = runCatching { c.startActivity(Intent(c, Desk::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
    fun ask(yes: Boolean) = Native.run({ Updates.pc(if (yes) "desk on" else "desk off", 20_000) }, { Desk.open[0]?.away() }) {}
    /** The phone was switched off as a computer and wakes as a phone. */
    fun mend() { if (P.data("pcmode") != null && !on) Native.run({ undo() }) {} }
}

/** The page about it in Control. */
internal fun Helm.computer() = open("Phone as a computer") {
    val big = Desk.open.keys.filter { it != 0 }
    text(if (big.isEmpty()) "Plug in a monitor or a TV with a USB-C to HDMI cable. It gets a desktop with windows, a taskbar and a start menu, and the phone stays a phone. Not every phone can send a picture through its cable." else "A big screen is connected.")
    if (big.isNotEmpty()) button("Use this phone as mouse and keyboard", icon = R.drawable.ic_app) { startActivity(Intent(this@computer, Pad::class.java)) }
    row("Try it on this screen", "Turns the phone on its side. The start menu brings you back", R.drawable.ic_window) { if (Updates.onPc) PcMode.ask(true) else startActivity(Intent(this@computer, Desk::class.java)) }
    val cast = Intent(Settings.ACTION_CAST_SETTINGS); if (cast.resolveActivity(packageManager) != null) row("A TV without a cable", "Shows the phone's screen on a TV that can receive it", R.drawable.ic_send) { runCatching { startActivity(cast) }.onFailure { note("This phone does not have that page") } }
    head("Options"); P.all.filter { it.app == "shore" && it.group == "Phone as a computer" }.forEach { f -> settingRow(this, f) { Hands.now?.mouse?.look(); refresh() } }
}
