package com.expstudio.atlarilic.shore

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.*
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.*
import android.widget.*
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import kotlin.math.abs
import kotlin.math.hypot

class Home : Activity() {
    private lateinit var root: FrameLayout; private lateinit var wall: Wall; private lateinit var body: LinearLayout; private lateinit var pager: Pager; private lateinit var dots: Dots; private lateinit var dockBox: LinearLayout; private lateinit var bin: TextView
    private var drawer: Drawer? = null; private var folder: View? = null
    private val host by lazy { AppWidgetHost(this, 77) }; private val widgets by lazy { AppWidgetManager.getInstance(this) }
    private var ink = Color.WHITE; private var stamp = ""
    private val changed = object : android.content.pm.LauncherApps.Callback() {
        override fun onPackageRemoved(p: String, u: android.os.UserHandle) = reload()
        override fun onPackageAdded(p: String, u: android.os.UserHandle) { Apps.load(this@Home)
            if (P.b("auto_add")) Apps.byPkg(p)?.let { a -> if (Board.pages.flatten().none { a.id in it.ids }) Board.add(Item.app(a.id)) }; reload() }
        override fun onPackageChanged(p: String, u: android.os.UserHandle) { Apps.forgetIcons(); reload() }
        override fun onPackagesAvailable(p: Array<String>, u: android.os.UserHandle, r: Boolean) = reload()
        override fun onPackagesUnavailable(p: Array<String>, u: android.os.UserHandle, r: Boolean) {}
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        P.init(this); Theme.apply(this); Apps.load(this); Board.load()
        getSystemService(android.content.pm.LauncherApps::class.java).registerCallback(changed)
        root = object : FrameLayout(this) { override fun dispatchTouchEvent(e: MotionEvent): Boolean { if (drawer == null && folder == null && pane == null) { gestures(e); if (e.actionMasked == 0) wall.touch(e.x, e.y, 1f) else if (e.actionMasked == 2 && e.eventTime - ring > 130) { ring = e.eventTime; wall.touch(e.x, e.y, .35f) } }; return super.dispatchTouchEvent(e) } }
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { back() }
        build()
    }
    override fun onDestroy() { super.onDestroy(); getSystemService(android.content.pm.LauncherApps::class.java).unregisterCallback(changed) }
    override fun onStart() { super.onStart(); runCatching { host.startListening() }; shown = this }
    override fun onStop() { super.onStop(); runCatching { host.stopListening() }; if (shown === this) shown = null }
    override fun onResume() {
        // In computer mode the desktop is the home screen.
        window.decorView.post(desk)
        super.onResume(); Tilt.start(this); shake(true)
        // Pressing Home must not leave a half set up phone behind.
        if (P.data("ready") == null) { startActivity(Intent(this, Setup::class.java)); return }
        val s = P.sp.all.filterKeys { !it.startsWith("data.uses") && !it.startsWith("data.last") && !it.startsWith("data.opens") }.hashCode().toString() + Theme.night(this); if (s != stamp) { stamp = s; Apps.load(this); restyle() }
    }
    private var ring = 0L
    /** The water panel inside the home screen, where the gestures service is off. */
    private var pane: View? = null
    fun flow() { if (pane != null) return; lateinit var v: Flow; v = Flow(this) { root.removeView(v); pane = null }; pane = v; root.addView(v, FrameLayout.LayoutParams(-1, -1)) }
    private val shaken = object : android.hardware.SensorEventListener { private var hits = 0; private var t = 0L
        override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
        override fun onSensorChanged(e: android.hardware.SensorEvent) { val (x, y, z) = e.values; val n = e.timestamp / 1_000_000; if (kotlin.math.sqrt(x * x + y * y + z * z) > 24) { if (n - t > 900) hits = 0; if (n - t > 90) { t = n; if (++hits == 3) { hits = -6; Pearl.tick(root, true); Act.run(this@Home, P.s("g_shake")) } } } } }
    private fun shake(on: Boolean) { val m = getSystemService(android.hardware.SensorManager::class.java); m.unregisterListener(shaken); if (on && P.s("g_shake") != "a_none") m.getDefaultSensor(1)?.let { m.registerListener(shaken, it, 50_000) } }
    override fun onPause() { super.onPause(); Tilt.stop(this); shake(false); window.decorView.removeCallbacks(desk) }
    /** Closing windows can bring this screen back over the desktop, so it asks again until the desktop is there. */
    private val desk = object : Runnable { override fun run() { if (!PcMode.on || P.data("ready") == null) return; PcMode.front(this@Home); window.decorView.postDelayed(this, 700) } }
    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); restyle() }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); val busy = drawer != null || folder != null; close(); if (!busy) if (pager.page == start()) Act.run(this, P.s("g_home")) else goHome() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() = back()
    private fun back() { if (folder != null || drawer != null) close() else goHome() }
    private fun start() = (P.i("home_page") - 1).coerceIn(0, Board.pages.size - 1)
    fun goHome() = pager.go(start())
    fun note(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
    fun reload() { Apps.load(this); Board.tidy(); build() }
    fun restyle() { Theme.apply(this); Apps.forgetIcons(); Board.tidy(); contentResolver.notifyChange(Pearl.THEME, null); build(); Hands.now?.panel() }
    fun close() { folder?.let { root.removeView(it) }; folder = null; drawer?.let { d -> drawer = null; d.leave { root.removeView(d) }; body.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(Pearl.ms(200)).start() } }

    fun build() {
        val keep = if (::pager.isInitialized) pager.page else start(); val l = Pearl.look
        if (P.data("ready") != null && P.data("filled") == null) { P.save("filled", "1"); if (Board.empty) fill() }
        // The Store got its icon in 1.4.1. Home screens from before get it once.
        if (P.data("filled") != null && P.data("stored") == null && Apps[STORE] != null) { P.save("stored", "1"); if ((Board.pages.flatten() + Board.dock).none { STORE in it.ids }) Board.add(Item.app(STORE), start()) }
        close(); root.removeAllViews()
        @Suppress("DEPRECATION") run { window.statusBarColor = 0; window.navigationBarColor = 0; if (Build.VERSION.SDK_INT >= 29) { window.isNavigationBarContrastEnforced = false; window.isStatusBarContrastEnforced = false } }
        requestedOrientation = when (P.s("turn")) { "portrait" -> 1; "landscape" -> 0; else -> -1 }
        wall = Wall(this).also { it.reload() }; root.addView(wall, FrameLayout.LayoutParams(-1, -1))
        val dark = wall.light(); ink = if (dark) l.let { if (it.dark) 0xFF10243A.toInt() else it.ink } else Color.WHITE
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false); val f = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.run { setSystemBarsAppearance(if (dark) f else 0, f); systemBarsBehavior = 2; if (P.b("hide_status")) hide(WindowInsets.Type.statusBars()) else show(WindowInsets.Type.statusBars()); if (P.b("hide_nav")) hide(WindowInsets.Type.navigationBars()) else show(WindowInsets.Type.navigationBars()) }
        } else @Suppress("DEPRECATION") { window.decorView.systemUiVisibility = 0x700 or (if (dark) 0x2010 else 0) or (if (P.b("hide_status")) 0x1004 else 0) or if (P.b("hide_nav")) 0x1002 else 0 }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; root.addView(body, FrameLayout.LayoutParams(-1, -1))
        root.setOnApplyWindowInsetsListener { _, i -> @Suppress("DEPRECATION") body.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars()).bottom else i.systemWindowInsetBottom); insets = body.paddingTop to body.paddingBottom; i }; root.requestApplyInsets()
        val glance = if (P.b("glance")) Glance(this, ink).apply { setOnClickListener { Act.run(this@Home, P.s("g_clock")) } } else null
        glance?.let { body.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }) }
        if (P.b("dots_top")) body.addView(Dots(this, ink).also { dots = it })
        pager = Pager(this).apply { before = { Act.run(this@Home, P.s("g_first")) } }
        body.addView(pager, LinearLayout.LayoutParams(-1, 0, 1f))
        if (!P.b("dots_top")) body.addView(Dots(this, ink).also { dots = it })
        dots.n = Board.pages.size
        val px = dp(P.i("icon_size"))
        Board.pages.forEachIndexed { n, items -> val g = Grid(this, n); for (i in items) view(i, px)?.let { it.tag = i; g.addView(it) }; g.setOnDragListener(::drop); g.setOnLongClickListener { Pearl.tick(it, true); Act2.long(this); true }; g.isClickable = true; g.isSoundEffectsEnabled = false; pager.addView(g) }
        pager.moved = { dots.at = it; wall.shift = it / maxOf(1, Board.pages.size - 1) }
        pager.go(keep.coerceAtMost(Board.pages.size - 1), false)
        if (P.b("dock_search")) body.addView(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(18), 0, dp(18), 0); background = pearl(l.surface, 26); addView(iconView(R.drawable.ic_search, l.muted), dp(20), dp(20)); addView(label("Search apps, sums, the web", 15f, l.muted).apply { setPadding(dp(12), 0, 0, 0) }); contentDescription = "Search"; setOnClickListener { drawer(true) }; Tilt.watch(this) }, LinearLayout.LayoutParams(-1, dp(52)).apply { setMargins(dp(20), dp(4), dp(20), dp(8)) })
        dockBox = (if (P.b("dock_wave") && l.motion > 0) Swell(this) else LinearLayout(this)).apply { gravity = Gravity.CENTER }
        if (P.b("dock")) {
            val m = dp(P.i("dock_margin")); when (P.s("dock_style")) { "pearl" -> { dockBox.background = pearl(if (l.water) Pearl.alpha(l.surface, .62f) else l.surface, P.i("dock_radius")); Tilt.watch(dockBox) }; "line" -> dockBox.background = android.graphics.drawable.LayerDrawable(arrayOf(android.graphics.drawable.ColorDrawable(Pearl.alpha(ink, .4f)))).apply { setLayerHeight(0, dp(1)); setLayerGravity(0, Gravity.TOP) } }
            val taken = Board.dock.flatMap { it.ids }; val extra = if (P.b("dock_guess")) Apps.often(20).filter { it.id !in taken }.take(P.i("dock_slots") - Board.dock.size).map { Item.app(it.id).also { i -> i.o.put("guess", true) } } else emptyList()
            for (i in Board.dock + extra) view(i, dp(P.i("dock_icon")), P.b("dock_label"), if (P.s("dock_style") == "pearl") l.ink else ink)?.let { it.tag = i; if (i.o.has("guess")) it.alpha = .75f; dockBox.addView(it, LinearLayout.LayoutParams(0, -1, 1f)) }
            dockBox.setOnDragListener(::drop)
            body.addView(dockBox, LinearLayout.LayoutParams(-1, dp(P.i("dock_icon") + if (P.b("dock_label")) 44 else 26)).apply { setMargins(m, dp(2), m, m.coerceAtLeast(dp(6))) })
        }
        bin = label("Drop here to remove", 15f, l.danger, true).apply { gravity = Gravity.CENTER; background = pearl(l.surface, 26); visibility = View.GONE; setOnDragListener(::drop) }
        root.addView(bin, FrameLayout.LayoutParams(-1, dp(56), Gravity.TOP).apply { setMargins(dp(20), dp(44), dp(20), 0) })
    }
    private var insets = 0 to 0
    private fun view(i: Item, px: Int, cap: Boolean = P.b("label"), col: Int = ink): View? {
        if (i.type == "widget") { val id = i.o.getInt("wid"); val info = widgets.getAppWidgetInfo(id) ?: return null; return host.createView(applicationContext, id, info).apply { setPadding(dp(6), dp(6), dp(6), dp(6)); val hold = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() { override fun onLongPress(e: MotionEvent) { Act2.widget(this@Home, i) } }); setOnLongClickListener { Act2.widget(this@Home, i); true }; setOnTouchListener { _, e -> hold.onTouchEvent(e); false } } }
        if (i.type == "note") return label(i.name, 14.5f).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(18), dp(10), dp(18), dp(10)); background = android.graphics.drawable.InsetDrawable(pearl(if (Pearl.look.water) Pearl.alpha(Pearl.look.surface, .78f) else Pearl.look.surface, 26), dp(4)); ellipsize = android.text.TextUtils.TruncateAt.END; maxLines = i.h * 4; contentDescription = "Note: ${i.name}"
            setOnClickListener { Pearl.tick(it); sticky(i) }; setOnLongClickListener { Pearl.tick(it, true); if (P.b("lock_board")) Act2.item(this@Home, i) else grab(it, i); true }; jelly(.04f); Tilt.watch(this) }
        return Cell(this, i, px, col, cap, P.i("label_lines")).apply {
            setOnClickListener { Pearl.tick(it); tap(i) }
            setOnLongClickListener { Pearl.tick(it, true); if (P.b("lock_board") || i.o.has("guess")) Act2.item(this@Home, i) else grab(it, i); true }
        }
    }
    /** Writes a note, or changes one. Without words it goes. */
    fun sticky(i: Item?) = sheet(if (i == null) "New note" else "Note") { d -> val t = field("What should it say?", i?.name ?: "", lines = 3)
        button("Save") { d.dismiss(); val w = t.text.toString().trim(); if (w.isEmpty()) { if (i != null) Board.remove(i) } else if (i == null) Board.add(Item.of("note", w, emptyList()).apply { o.put("w", 2).put("h", 1) }, at) else { i.o.put("name", w); Board.save() }; build() }
        if (i != null) button("Remove", false, R.drawable.ic_trash) { d.dismiss(); Board.remove(i); build() } }
    private fun tap(i: Item) { val a = i.ids.mapNotNull { Apps[it] }; when { i.type == "group" -> Open.group(this, a); i.type == "folder" && P.b("folder_first") -> a.firstOrNull()?.let { Open.app(this, it) }; i.type == "folder" -> openFolder(i); else -> a.firstOrNull()?.let { Open.app(this, it) } } }

    // --- moving things ---
    private var from = 0f to 0f; private var edge: Runnable? = null
    fun grab(v: View, i: Item) { v.startDragAndDrop(ClipData.newPlainText("", ""), View.DragShadowBuilder(v), i, 0); from = -1f to -1f }
    private fun drop(v: View, e: DragEvent): Boolean {
        val i = e.localState as? Item ?: return false
        when (e.action) {
            DragEvent.ACTION_DRAG_STARTED -> { if (i.x >= 0) bin.visibility = View.VISIBLE }
            DragEvent.ACTION_DRAG_LOCATION -> {
                if (from.first < 0) from = e.x to e.y
                val dir = if (v is Grid && e.x > v.width - dp(26)) 1 else if (v is Grid && e.x < dp(26)) -1 else 0
                if (dir == 0) { edge?.let { pager.removeCallbacks(it) }; edge = null } else if (edge == null) edge = Runnable { edge = null; if (dir > 0 && pager.page == Board.pages.size - 1 && Board.pages.last().isNotEmpty()) { Board.pages.add(ArrayList()); pager.addView(Grid(this, Board.pages.size - 1).apply { setOnDragListener(::drop) }); dots.n++ }; pager.go(pager.page + dir) }.also { pager.postDelayed(it, 550) }
            }
            DragEvent.ACTION_DRAG_EXITED -> { edge?.let { pager.removeCallbacks(it) }; edge = null }
            DragEvent.ACTION_DROP -> {
                edge?.let { pager.removeCallbacks(it) }; edge = null
                if (v === bin) { Board.remove(i); if (i.type == "widget") host.deleteAppWidgetId(i.o.getInt("wid")); build(); return true }
                if (v is Grid) {
                    val (x, y) = v.cell(e.x, e.y); val page = Board.pages[v.n]; val on = page.firstOrNull { it !== i && x in it.x until it.x + it.w && y in it.y until it.y + it.h }
                    if (i in page && on == null && x in i.x until i.x + i.w && y in i.y until i.y + i.h && hypot(e.x - from.first, e.y - from.second) < dp(24)) { Act2.item(this, i); return true }
                    if (on != null && !i.big && !on.big) { join(on, i); build(); return true }
                    val nx = x.coerceAtMost(P.i("cols") - i.w); val ny = y.coerceAtMost(P.i("rows") - i.h)
                    if (Board.free(page, nx, ny, i.w, i.h, i)) { Board.pages.forEach { it.remove(i) }; Board.dock.remove(i); i.x = nx; i.y = ny; page.add(i); Board.save(); build() }
                } else if (v === dockBox && !i.big) {
                    val at = (e.x / maxOf(1, v.width) * maxOf(1, dockBox.childCount)).toInt(); val was = Board.dock.indexOf(i)
                    if (was >= 0 && was == at) { Act2.item(this, i); return true }
                    if (was < 0 && Board.dock.size >= P.i("dock_slots")) { note("The dock is full"); return true }
                    Board.pages.forEach { it.remove(i) }; Board.dock.remove(i); Board.dock.add(at.coerceIn(0, Board.dock.size), i); Board.save(); build()
                }
            }
            DragEvent.ACTION_DRAG_ENDED -> bin.post { bin.visibility = View.GONE }
        }
        return true
    }
    private fun join(on: Item, i: Item) {
        Board.pages.forEach { it.remove(i) }; Board.dock.remove(i)
        val ids = (on.ids + i.ids).distinct()
        if (on.type == "app") { on.o.put("t", "folder"); on.o.put("name", if (P.b("folder_name")) guessName(ids) else "Folder") }
        on.o.put("ids", JSONArray(ids)); Board.save()
    }
    fun guessName(ids: List<String>): String = ids.mapNotNull { Apps[it] }.groupBy { Groups.of(this, it) }.maxByOrNull { it.value.size }?.key ?: "Folder"

    // --- gestures ---
    private var gx = 0f; private var gy = 0f; private var fingers = 0; private var span = 0f; private var fired = false; private var lastTap = 0L; private val slop by lazy { dp(56) }
    private fun gestures(e: MotionEvent) {
        fun span() = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { gx = e.x; gy = e.y; fingers = 1; fired = false }
            MotionEvent.ACTION_POINTER_DOWN -> { fingers = e.pointerCount; gx = e.x; gy = e.y; if (fingers == 2) span = span() }
            MotionEvent.ACTION_MOVE -> if (!fired) {
                val dx = e.x - gx; val dy = e.y - gy
                if (fingers == 2 && e.pointerCount == 2) { val d = span() - span; if (abs(d) > slop * 1.6f) return fire(if (d < 0) "g_pinch" else "g_spread") }
                if (abs(dy) > slop && abs(dy) > abs(dx) * 1.5f) fire(when { fingers >= 2 && dy < 0 -> "g_up2"; fingers >= 2 -> "g_down2"; dy < 0 && gy > root.height - dockBox.height - body.paddingBottom -> "g_dock_up"; dy < 0 -> "g_up"; else -> "g_down" })
            }
            MotionEvent.ACTION_UP -> if (!fired && fingers == 1 && hypot(e.x - gx, e.y - gy) < dp(12) && e.eventTime - e.downTime < 220) { if (e.eventTime - lastTap < 280) { lastTap = 0; fire("g_double") } else lastTap = e.eventTime }
        }
    }
    private fun fire(k: String) { fired = true; val a = P.s(k); if (a != "a_none") { val c = MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 0f, 0f, 0); body.dispatchTouchEvent(c); c.recycle(); Pearl.tick(root); Act.run(this, a) } }

    fun drawer(type: Boolean) { if (drawer != null) return; folder?.let { root.removeView(it); folder = null }; drawer = Drawer(this, type).also { root.addView(it, FrameLayout.LayoutParams(-1, -1)); it.requestApplyInsets(); it.enter() }; body.animate().alpha(0f).scaleX(.96f).scaleY(.96f).setDuration(Pearl.ms(180)).start() }

    private fun openFolder(i: Item) {
        val l = Pearl.look; val cols = P.i("folder_cols"); val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = pearl(l.surface, 32); setPadding(dp(14), dp(16), dp(14), dp(16)); isClickable = true; Tilt.watch(this) }
        box.addView(EditText(this).apply { setText(i.name); setTextColor(l.ink); textSize = 20f; background = null; gravity = Gravity.CENTER; isSingleLine = true; typeface = l.font; contentDescription = "Folder name"; addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(s: android.text.Editable) { i.o.put("name", s.toString()); Board.save() }; override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} }) })
        val g = GridLayout(this).apply { columnCount = cols }; val w = (resources.displayMetrics.widthPixels - dp(84)) / cols
        for (id in i.ids) { val a = Apps[id] ?: continue; g.addView(Cell(this, Item.app(id), dp(P.i("icon_size")), l.ink, true).apply { setOnClickListener { if (P.b("folder_close")) close(); Open.app(this@Home, a) }; setOnLongClickListener { val n = Item.app(id); n.x = -1; val left = i.ids - id; if (left.size == 1) { i.o.put("t", "app"); i.o.remove("name") }; i.o.put("ids", JSONArray(left)); Board.save(); grab(it, n); it.post { folder?.visibility = View.GONE }; true } }, w, dp(P.i("icon_size") + 34)) }
        box.addView(ScrollView(this).apply { addView(g); isVerticalScrollBarEnabled = false })
        val shade = FrameLayout(this).apply { setBackgroundColor(0x59000000); setOnClickListener { close(); build() }; addView(box, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { setMargins(dp(24), dp(80), dp(24), dp(80)) }) }
        root.addView(shade, FrameLayout.LayoutParams(-1, -1)); folder = shade
        if (l.motion > 0) { shade.alpha = 0f; shade.animate().alpha(1f).setDuration(Pearl.ms(160)).start(); if (P.s("folder_open") == "spring") { box.scaleX = .8f; box.scaleY = .8f; box.animate().scaleX(1f).scaleY(1f).setDuration(Pearl.ms(280)).setInterpolator(Pearl.spring()).start() } }
    }
    /** First arrangement: the dock and first page get the apps people reach for. */
    private fun fill() {
        val want = listOf("atlarilic.calls", "atlarilic.texts", "aluminium", "atlarilic.shutter", "harbor", "helm", "reef/.starter", "macros", "pycmd", "expstudio.maker", "fathom", "forge", "reef/.main", "tide", "beacon", "gallery", "music", "atlarilic.planner", "clock", "atlarilic.people")
        val pick = want.mapNotNull { w -> Apps.visible().firstOrNull { w in it.id.lowercase() } }.distinct()
        pick.take(P.i("dock_slots").coerceAtMost(4)).forEach { Board.dock.add(Item.app(it.id)) }
        val page = Board.pages[start()]; pick.drop(4).take(P.i("cols") * 2).forEachIndexed { n, a -> val i = Item.app(a.id); i.x = n % P.i("cols"); i.y = P.i("rows") - 2 + n / P.i("cols"); if (Board.free(page, i.x, i.y, 1, 1)) page.add(i) }
        // What was chosen on first start: websites, and apps that are already here.
        for (w in Sites.mine()) Board.add(Item.app("web:" + w.url), start())
        Board.save()
    }

    // --- widgets ---
    private var pending = -1
    fun addWidget() { pending = host.allocateAppWidgetId(); @Suppress("DEPRECATION") startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_PICK).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pending).putParcelableArrayListExtra(AppWidgetManager.EXTRA_CUSTOM_INFO, ArrayList()).putParcelableArrayListExtra(AppWidgetManager.EXTRA_CUSTOM_EXTRAS, ArrayList()), 1) }
    @Deprecated("Deprecated in Java") override fun onActivityResult(q: Int, r: Int, d: Intent?) {
        if (q != 1 && q != 2) return
        val id = d?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, pending) ?: pending
        if (r != RESULT_OK) { host.deleteAppWidgetId(id); return }
        val info = widgets.getAppWidgetInfo(id) ?: return
        if (q == 1 && info.configure != null) { runCatching { host.startAppWidgetConfigureActivityForResult(this, id, 0, 2, null) }.onSuccess { return } }
        val g = pager.getChildAt(pager.page) as Grid
        Board.add(Item(org.json.JSONObject().put("t", "widget").put("wid", id).put("w", ((info.minWidth + g.cw - 1) / maxOf(1, g.cw)).coerceIn(1, P.i("cols"))).put("h", ((info.minHeight + g.ch - 1) / maxOf(1, g.ch)).coerceIn(1, P.i("rows")))), pager.page); build()
    }
    val at get() = if (::pager.isInitialized) pager.page else 0
    companion object { var shown: Home? = null }
}
/** App groups by what they are for. */
object Groups {
    fun of(c: Context, a: App): String = if (a.info == null) "Websites" else when (a.info.applicationInfo.category) { 0 -> "Games"; 1 -> "Music"; 2 -> "Video"; 3 -> "Photos"; 4 -> "Social"; 5 -> "News"; 6 -> "Maps"; 7 -> "Work"; 8 -> "Access"; else -> if (a.pkg.startsWith("com.expstudio.")) "Atlarilic" else if (a.info.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0) "Phone" else "Other" }
}

/** Long-press menus. */
private const val MACROS = "com.expstudio.atlarilic.macros"
object Act2 {
    fun long(h: Home) { val a = P.s("g_long"); if (a != "a_menu") return Act.run(h, a); h.sheet("Home screen") { d ->
        row("Add a widget", icon = R.drawable.ic_window) { d.dismiss(); h.addWidget() }
        row("Make an app group", "Opens several apps together", R.drawable.ic_split) { d.dismiss(); pick(h, "Apps to open together", emptySet()) { ids -> if (ids.size > 1) { Board.add(Item.of("group", ids.mapNotNull { Apps[it]?.name }.take(2).joinToString(" + "), ids.toList())); h.build() } } }
        row("Write a note", "It sticks to the home screen", R.drawable.ic_edit) { d.dismiss(); h.sticky(null) }
        row("Undo the last change", icon = R.drawable.ic_undo) { d.dismiss(); Act.run(h, "a_undo") }
        row("Add a page", icon = R.drawable.ic_plus) { d.dismiss(); Board.pages.add(ArrayList()); Board.save(); h.build() }
        row("Change the look", icon = R.drawable.ic_image) { d.dismiss(); h.choose("Looks", Looks.all.map { it.name }, P.data("look")) { Looks.use(Looks.all[it]); h.restyle() } }
        row("Surprise me", "A random look", R.drawable.ic_star) { d.dismiss(); Act.run(h, "a_surprise") }
        row("Control", "Every option", R.drawable.ic_sliders) { d.dismiss(); Act.run(h, "a_helm") }
    } }
    fun widget(h: Home, i: Item): Unit { h.sheet(if (i.type == "note") "Note" else "Widget") { d ->
        fun size(w: Int, hh: Int) { val p = Board.pages.first { i in it }; if (Board.free(p, i.x, i.y, w, hh, i)) { i.o.put("w", w); i.o.put("h", hh); Board.save(); d.dismiss(); h.build() } else h.note("There is no room for that") }
        row("Wider") { size(i.w + 1, i.h) }; if (i.w > 1) row("Narrower") { size(i.w - 1, i.h) }; row("Taller") { size(i.w, i.h + 1) }; if (i.h > 1) row("Shorter") { size(i.w, i.h - 1) }
        row("Remove", icon = R.drawable.ic_trash, tint = Pearl.look.danger) { d.dismiss(); Board.remove(i); h.build() }
    } }
    fun item(h: Home, i: Item) {
        if (i.type == "note") return widget(h, i)
        if (i.type != "app") { h.sheet(i.name.ifEmpty { "Folder" }) { d ->
            row("Rename", icon = R.drawable.ic_edit) { d.dismiss(); h.ask("Name", "Name", i.name) { i.o.put("name", it); Board.save(); h.build() } }
            row("Open all together", icon = R.drawable.ic_split) { d.dismiss(); Open.group(h, i.ids.mapNotNull { Apps[it] }.take(4)) }
            row("Choose apps", icon = R.drawable.ic_grid) { d.dismiss(); pick(h, "Apps", i.ids.toSet()) { if (it.isEmpty()) Board.remove(i) else i.o.put("ids", JSONArray(it.toList())); Board.save(); h.reload() } }
            row("Remove", icon = R.drawable.ic_trash, tint = Pearl.look.danger) { d.dismiss(); Board.remove(i); h.build() }
        }; return }
        Apps[i.ids.first()]?.let { app(h, it, i) }
    }
    fun app(h: Home, a: App, i: Item?) = h.sheet(a.name) { d ->
        if (!a.loose) runCatching { val la = h.getSystemService(android.content.pm.LauncherApps::class.java); if (la.hasShortcutHostPermission()) la.getShortcuts(android.content.pm.LauncherApps.ShortcutQuery().setPackage(a.pkg).setQueryFlags(9), android.os.Process.myUserHandle())?.take(4)?.forEach { s -> row((s.longLabel ?: s.shortLabel ?: "").toString(), icon = R.drawable.ic_play) { d.dismiss(); la.startShortcut(s, null, null) } } }
        for (f in P.all.filter { it.app == P.app && it.group == "App menu" }) {
            if (i == null && f.key in listOf("x_remove", "x_folder") || i != null && f.key == "x_add" || f.key == "x_uninstall" && a.system && !mayGo(a.pkg) || f.key == "x_back" && Apps.byPkg(MACROS) == null || a.loose && f.key in listOf("x_back", "x_info")) continue
            val on = when (f.key) { "x_lock" -> a.locked; "x_hide" -> a.hidden; else -> false }
            row(if (on) f.options else f.title, when (f.key) { "x_limit" -> Apps.over(a.id, "limit")?.let { "$it times a day" } ?: ""; "x_note" -> Apps.over(a.id, "note") ?: ""; else -> "" }) { d.dismiss(); menu(h, a, i, f.key) }
        }
    }
    private fun menu(h: Home, a: App, i: Item?, k: String) {
        fun set(key: String, v: String?) { Apps.setOver(a.id, key, v); h.reload() }
        when (k) {
            "x_float" -> Open.app(h, a, true)
            "x_back" -> h.startActivity(Intent().setClassName(MACROS, "$MACROS.Main").putExtra("hide", a.info?.componentName?.flattenToString()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "x_split" -> { val o = Apps.recent(6).firstOrNull { it.id != a.id }; Open.app(h, a, false); o?.let { Native.ui.postDelayed({ Open.app(h, it, false, adjacent = true) }, 700) } }
            "x_add" -> { Board.add(Item.app(a.id)); h.build() }
            "x_remove" -> { i?.let(Board::remove); h.build() }
            "x_folder" -> h.ask("New folder", "Folder name", h.guessName(listOf(a.id))) { n -> i?.o?.put("t", "folder")?.put("name", n); Board.save(); h.build() }
            "x_rename" -> h.ask("Name for ${a.real}", "Leave empty for the original", a.name) { set("name", if (it == a.real) null else it) }
            "x_skin" -> h.choose("Icon style", listOf("Same as the rest") + P.def("icon_skin").choices.map(::nice)) { set("skin", if (it == 0) null else P.def("icon_skin").choices[it - 1]) }
            "x_color" -> h.sheet("Icon background") { d -> row("Pick a colour") { d.dismiss(); h.pickColor("Icon background", Apps.over(a.id, "color") ?: "#FFFFFF") { set("color", it) } }; row("Back to normal") { d.dismiss(); set("color", null) } }
            "x_hide" -> set("hide", if (a.hidden) null else "1")
            "x_lock" -> if (P.s("pin").isEmpty()) h.ask("Choose a PIN first", "PIN", secret = true) { if (it.length >= 4) { P.set("pin", it); set("lock", "1") } else h.note("Use at least 4 digits") } else if (a.locked) h.ask("Enter your PIN", "PIN", ok = "Unlock", secret = true) { if (it == P.s("pin")) set("lock", null) else h.note("Wrong PIN") } else set("lock", "1")
            "x_limit" -> h.choose("Opens per day", listOf("No limit", "3", "5", "10", "20", "40")) { set("limit", if (it == 0) null else listOf("", "3", "5", "10", "20", "40")[it]) }
            "x_note" -> h.ask("Note for ${a.name}", "Words that also find this app", Apps.over(a.id, "note") ?: "") { set("note", it) }
            "x_info" -> h.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.pkg}")))
            "x_share" -> runCatching { h.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${a.real} (${a.web?.url ?: a.pkg})"), "Share")) }
            "x_uninstall" -> if (a.web != null) { Sites.remove(h, a.web.url); h.reload() } else if (a.cut != null) { Apps.uncut(h, a); h.reload() } else if (a.system) h.confirm("Remove ${a.name}?", "Its projects and files inside the app go with it. You can bring the app back in Control.", "Remove") { Native.run({ Grip.ask("app.remove", "app" to a.pkg) }, { android.widget.Toast.makeText(h, it, android.widget.Toast.LENGTH_LONG).show() }) { Apps.load(h) } } else h.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.pkg}")))
        }
    }
    fun pick(h: Activity, title: String, now: Set<String>, done: (Set<String>) -> Unit) = h.sheet(title) { d ->
        val s = LinkedHashSet(now); val b = button("Done") { d.dismiss(); done(s) }
        for (a in Apps.list) switch(a.name, "", a.id in s) { if (it) s.add(a.id) else s.remove(a.id); (b.getChildAt(0) as TextView).text = "Done (${s.size})" }
    }
}
