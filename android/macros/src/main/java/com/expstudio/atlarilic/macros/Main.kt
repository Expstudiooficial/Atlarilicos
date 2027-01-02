package com.expstudio.atlarilic.macros

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import android.view.*
import android.widget.FrameLayout
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject

/** Records what you do, plays it back, and can do both where you do not see it. */
class Main : Screen() {
    private var alive: Boolean? = null; private var screens: List<JSONObject> = emptyList()
    override fun home() = Page("Macros") {
        if (alive == false) { ring("Off", "the system helper is missing", 0f, Pearl.look.warn); text("Macros can only tap other apps on Atlarilic OS 1.2 or newer. Restart the phone if you just updated.") }
        if (Deck.runs.isNotEmpty()) { head("Running now"); for (r in Deck.runs.values.toList()) row(r.name, "Round ${r.round}" + (if (r.display != 0) "  ·  on a hidden screen" else "") + "  ·  tap to stop", R.drawable.ic_stop, tint = Pearl.look.danger) { Deck.stop(r) { refresh() } }; if (Deck.runs.size > 1) button("Stop everything", false) { Deck.stopAll { refresh() } } }
        button("Record a macro", icon = R.drawable.ic_play) { record(null) }
        button("Build one by hand", false, R.drawable.ic_plus) { val m = Macro.of("New macro", "", emptyList()); edit(m) }
        val mine = Shelf.all(); if (mine.isNotEmpty()) { head("Yours"); for (m in mine) row(m.name, m.about(context), if (m.back) R.drawable.ic_window else R.drawable.ic_play, end = context.iconButton(R.drawable.ic_play, "Play ${m.name}") { play(m) }, hold = { play(m) }) { detail(m.id) } }
        head("Ready to use"); for (r in Presets.all) row(r.name, r.about, r.icon) { preset(r) }
        head("Hidden screens"); text("An app on a hidden screen keeps running as if you were looking at it. A video goes on, a game does not pause.")
        for (s in screens) { val t = s.getJSONArray("tasks").objects().firstOrNull()?.getString("app"); row(s.getString("name"), if (t == null) "Nothing open" else "Running  ·  tap to look", R.drawable.ic_window) { look(s) } }
        button("Put an app on a hidden screen", false, R.drawable.ic_plus) { app("Which app?") { a -> if (a.isNotEmpty()) hide(a) } }
        head("More"); row("Load a macro", "Paste one that somebody shared", R.drawable.ic_copy) { ask("Load a macro", "Paste the text here", ok = "Load") { t -> runCatching { Macro.parse(t) }.onSuccess { Shelf.put(it); refresh(); note("Loaded ${it.name}. Look at its steps before you play it") }.onFailure { note(it.message ?: "That is not a macro") } } }
        settings(this)
        text("Some games and apps do not allow macros and may ban an account for using them. Check their rules first.")
    }
    override fun onCreate(b: android.os.Bundle?) { super.onCreate(b); if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 2); intent?.let(::come) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); come(i) }
    /** The home screen sends apps here to be hidden. */
    private fun come(i: Intent) { val a = i.getStringExtra("hide") ?: return; i.removeExtra("hide"); hide(a) }
    private var seen = ""
    override fun onResume() { super.onResume(); Deck.told = { val now = Deck.runs.values.joinToString { "${it.job}.${it.round}" }; if (now != seen && stack.size == 1) { seen = now; look() } }; look() }
    override fun onPause() { super.onPause(); Deck.told = null }
    private fun look() = Native.run({ Grip.arr("screens").objects() }, { alive = false; screens = emptyList(); if (stack.size == 1) refresh() }) { alive = true; screens = it; if (stack.size == 1) refresh() }

    private fun app(title: String, done: (String) -> Unit) = sheet(title) { d -> val hits = Col(context); val all = Launch.all(this@Main); val q = field("Search apps"); put(hits) { setPadding(0, 0, 0, 0) }
        fun fill(t: String) { hits.removeAllViews(); if (t.isEmpty()) hits.row("Any app", "Plays on whatever is open", R.drawable.ic_grid) { d.dismiss(); done("") }; all.filter { it.second.contains(t, true) }.take(40).forEach { (a, n) -> hits.row(n, icon = R.drawable.ic_app) { d.dismiss(); done(a) } } }
        q.addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(s: android.text.Editable) = fill(s.toString()); override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} }); fill("") }
    private fun over(f: () -> Unit) { if (Deck.can(this)) f() else confirm("Let Macros float over apps", "The Stop button has to stay on top while you use another app.", "Open settings") { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName"))) } }
    private fun play(m: Macro) { if (m.steps.length() == 0) return note("This macro has no steps yet"); note(if (m.back) "Opening the hidden screen" else "Starting"); if (!m.back && m.app.isEmpty()) moveTaskToBack(true); Deck.play(applicationContext, m, ::note) { look() } }
    private fun front(app: String) { if (app.isEmpty()) moveTaskToBack(true) else Native.run({ Grip.ask("open", "app" to app, "display" to 0) }, ::note) {} }
    private fun again() { startActivity(Intent(this, Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    private fun record(into: Macro?) = over { app(if (into == null) "Record in which app?" else "Record in which app?") { a -> front(a); Deck.record(applicationContext) { ev -> again(); if (ev.length() == 0) return@record note("Nothing was recorded")
        val s = JSONObject().put("do", "touches").put("events", ev); if (into != null) { into.steps = JSONArray(into.list + s); Shelf.put(into); refresh() } else { val m = Macro.of(if (a.isEmpty()) "Recording" else "${Launch.name(this, a)} recording", a, listOf(s)); Shelf.put(m); look(); detail(m.id) } } } }
    private fun preset(r: Ready) { fun add(m: Macro) { Shelf.put(m); refresh(); detail(m.id) }
        val m = r.make(this); if (r.spot == null) return add(m); over { sheet(r.name) { d -> text("Pick the place on the screen now, or keep the usual one and change it later."); button("Pick the place") { d.dismiss(); front(m.app); Deck.pick(applicationContext, r.spot, 1) { p -> m.list.filter { it.getString("do") == "tap" }.forEach { it.put("x", p[0].first).put("y", p[0].second) }
                    // Remember what was tapped, so the macro still finds it when the app moves it.
                    Native.run({ runCatching { Grip.ask("mark", "x" to p[0].first, "y" to p[0].second) as? JSONObject }.getOrNull() }) { k -> if (k != null) { m.list.filter { it.getString("do") == "tap" }.forEach { it.put("mark", k) }; m.steps = JSONArray(m.list) }; again(); add(m) } } }; button("Use the usual place", false) { d.dismiss(); add(m) } } } }

    // --- one macro ---
    private fun detail(id: String) { val n = Shelf.all().firstOrNull { it.id == id }?.name ?: return; open(n) { val m = Shelf.all().firstOrNull { it.id == id } ?: return@open; fun save() { Shelf.put(m); refresh() }
        text(m.about(context)); val r = Deck.runs.values.firstOrNull { it.name == m.name }
        if (r != null) button("Stop", icon = R.drawable.ic_stop) { Deck.stop(r) { refresh() } } else button(if (m.back) "Play in the background" else "Play", icon = R.drawable.ic_play) { play(m) }
        head("How it plays")
        row("Repeat", Macro.rounds(m.loops), R.drawable.ic_refresh) { choose("Repeat", listOf("Until I stop it", "Once", "10 times", "100 times", "Another number")) { i -> if (i == 4) number("How many times?", m.loops) { m.loops = it.toInt().coerceIn(1, 100_000); save() } else { m.loops = listOf(0, 1, 10, 100)[i]; save() } } }
        row("Wait between rounds", Macro.every(m.gap), R.drawable.ic_clock) { val o = listOf(50L, 100L, 500L, 1000L, 5000L, 15_000L, 30_000L, 60_000L, 300_000L, 600_000L, 1_200_000L); choose("Wait between rounds", o.map(Macro::every) + "Another time") { i -> if (i == o.size) number("Seconds", (m.gap / 1000).toInt()) { m.gap = (it * 1000).toLong(); save() } else { m.gap = o[i]; save() } } }
        row("Speed", if (m.speed == 100) "Normal" else "${m.speed}% of normal", R.drawable.ic_sort) { val o = listOf(25, 50, 75, 100, 150, 200, 300, 500, 1000); choose("Speed", o.map { if (it == 100) "Normal" else "%s times".format((it / 100.0).toString().removeSuffix(".0")) } + "Another speed") { i -> if (i == o.size) number("Percent, from 10 to 2000", m.speed) { m.speed = it.toInt(); save() } else { m.speed = o[i]; save() } } }
        row("Stop by itself", if (m.until == 0) "Never" else "After ${Macro.every(m.until * 60_000L)}", R.drawable.ic_stop) { val o = listOf(0, 5, 15, 30, 60, 120, 240, 480); choose("Stop by itself", o.map { if (it == 0) "Never" else "After ${Macro.every(it * 60_000L)}" }) { m.until = o[it]; save() } }
        switch("Play in the background", "On a hidden screen, while you use the phone for something else", m.back) { m.back = it; save() }
        row("App", if (m.app.isEmpty()) "Whatever is open" else Launch.name(context, m.app), R.drawable.ic_app) { app("Which app?") { m.app = it; save() } }
        head("Steps"); val l = m.list; l.forEachIndexed { i, s -> val (a, b) = Macro.say(s); row("${i + 1}. $a", b, when (s.getString("do")) { "wait" -> R.drawable.ic_clock; "key" -> R.drawable.ic_code; "text" -> R.drawable.ic_edit; "touches" -> R.drawable.ic_play; else -> R.drawable.ic_app }) { step(m, i) } }
        button("Add a step", false, R.drawable.ic_plus) { add(m) }
        head("Macro"); row("Rename", icon = R.drawable.ic_edit) { ask("Name", "Name", m.name) { if (it.isNotBlank()) { m.name = it.trim(); Shelf.put(m); back(); detail(m.id) } } }
        row("Make a copy", icon = R.drawable.ic_copy) { val c = Macro(JSONObject(m.o.toString()).put("id", java.util.UUID.randomUUID().toString())).apply { name += " copy" }; Shelf.put(c); back(); detail(c.id) }
        row("Share", "As text that Load a macro understands", R.drawable.ic_share) { val o = JSONObject(m.o.toString()).apply { remove("id") }; startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, o.toString()), "Share ${m.name}")) }
        row("Delete", icon = R.drawable.ic_trash, tint = Pearl.look.danger) { confirm("Delete ${m.name}?", "This cannot be undone.", "Delete") { Deck.runs.values.filter { it.name == m.name }.forEach { Deck.stop(it) {} }; Shelf.drop(m); back() } }
    } }
    private fun number(t: String, now: Int, f: (Double) -> Unit) = ask(t, "Number", "$now") { v -> v.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 }?.let(f) ?: note("Type a number") }
    private fun edit(m: Macro) { Shelf.put(m); detail(m.id); add(m) }
    private fun put(m: Macro, s: JSONObject, at: Int = m.steps.length(), swap: Boolean = false) { val l = m.list.toMutableList(); if (swap) l[at] = s else l.add(at, s); m.steps = JSONArray(l); Shelf.put(m); refresh() }
    private fun spots(m: Macro, t: String, n: Int, f: (List<Pair<Double, Double>>) -> Unit) = over { front(m.app); Native.ui.postDelayed({ Deck.pick(applicationContext, t, n) { again(); f(it) } }, if (m.app.isEmpty()) 400 else 2500) }
    private fun add(m: Macro, at: Int = m.steps.length(), swap: Boolean = false) = sheet(if (swap) "Change this step to" else "Add a step") { d ->
        row("Tap a place", icon = R.drawable.ic_app) { d.dismiss(); spots(m, "Tap the place", 1) { put(m, Macro.tap(it[0].first, it[0].second), at, swap) } }
        row("Hold a place", icon = R.drawable.ic_lock) { d.dismiss(); number("Hold for how many seconds?", 1) { s -> spots(m, "Tap the place to hold", 1) { put(m, Macro.tap(it[0].first, it[0].second, (s * 1000).toLong()), at, swap) } } }
        row("Swipe", icon = R.drawable.ic_share) { d.dismiss(); spots(m, "Tap where the swipe starts", 2) { put(m, Macro.swipe(it[0].first, it[0].second, it[1].first, it[1].second), at, swap) } }
        row("Press a key", "Jump, walk, Enter, Back", R.drawable.ic_code) { d.dismiss(); val k = Macro.KEYS.entries.toList(); choose("Which key?", k.map { it.key }) { i -> number("Hold it for how many milliseconds?", 60) { put(m, Macro.key(k[i].value, it.toLong().coerceIn(10, 600_000)), at, swap) } } }
        row("Type text", icon = R.drawable.ic_edit) { d.dismiss(); ask("Type text", "What to type") { if (it.isNotEmpty()) put(m, JSONObject().put("do", "text").put("text", it), at, swap) } }
        row("Wait", icon = R.drawable.ic_clock) { d.dismiss(); number("Seconds", 1) { put(m, Macro.rest((it * 1000).toLong()), at, swap) } }
        if (!swap) row("Record", "Do it once and it becomes a step", R.drawable.ic_play) { d.dismiss(); record(m) }
    }
    private fun step(m: Macro, i: Int) = sheet(Macro.say(m.list[i]).first) { d -> fun move(to: Int) { val l = m.list.toMutableList(); l.add(to, l.removeAt(i)); m.steps = JSONArray(l); Shelf.put(m); d.dismiss(); refresh() }
        row("Change it", icon = R.drawable.ic_edit) { d.dismiss(); add(m, i, true) }; row("Add a step before it", icon = R.drawable.ic_plus) { d.dismiss(); add(m, i) }; row("Do it twice", "Puts a copy after it", R.drawable.ic_copy) { d.dismiss(); put(m, JSONObject(m.list[i].toString()), i + 1) }
        if (i > 0) row("Move up", icon = R.drawable.ic_sort) { move(i - 1) }; if (i < m.steps.length() - 1) row("Move down", icon = R.drawable.ic_sort) { move(i + 1) }
        row("Remove", icon = R.drawable.ic_trash, tint = Pearl.look.danger) { val l = m.list.toMutableList(); l.removeAt(i); m.steps = JSONArray(l); Shelf.put(m); d.dismiss(); refresh() } }

    // --- hidden screens ---
    private fun hide(a: String) { note("Opening ${Launch.name(this, a)} on a hidden screen"); Native.run({ Screens.new(this, a) }, ::note) { d -> Native.run({ Grip.arr("screens").objects() }, ::note) { l -> screens = l; refresh(); l.firstOrNull { it.getInt("display") == d }?.let(::look) } } }
    @SuppressLint("ClickableViewAccessibility")
    private fun look(s: JSONObject) { val d = s.getInt("display"); open(s.getString("name")) {
        text("Touch the picture to use the app. It keeps running when you leave this page.")
        val z = s.optJSONArray("size"); val w = z?.getInt(0) ?: 1080; val h = z?.getInt(1) ?: 2400
        val sv = SurfaceView(context).apply { holder.setFixedSize(w, h); holder.addCallback(object : SurfaceHolder.Callback { override fun surfaceCreated(x: SurfaceHolder) { Native.run({ Grip.ask("screen.show", "display" to d, surface = x.surface) }, ::note) {} }; override fun surfaceChanged(x: SurfaceHolder, f: Int, a: Int, b: Int) {}; override fun surfaceDestroyed(x: SurfaceHolder) { Native.run({ Grip.ask("screen.show", "display" to d) }) {} } })
            setOnTouchListener { v, e -> val a = e.actionMasked; if (a <= 3) { if (a == 0) v.parent.requestDisallowInterceptTouchEvent(true); val (x, y) = (e.x / v.width).coerceIn(0f, 1f) to (e.y / v.height).coerceIn(0f, 1f); fingers.execute { runCatching { Grip.ask("finger", "a" to a, "x" to x.toDouble(), "y" to y.toDouble(), "display" to d) } } }; true } }
        val wide = resources.displayMetrics.widthPixels - dp(32); val tall = minOf(wide * h / w, resources.displayMetrics.heightPixels * 6 / 10); put(FrameLayout(context), 8, tall) { addView(sv, FrameLayout.LayoutParams(tall * w / h, tall, Gravity.CENTER)) }
        button("Bring it to the front") { Native.run({ s.getJSONArray("tasks").objects().firstOrNull()?.let { Grip.ask("move", "task" to it.getInt("task"), "display" to 0); Grip.ask("open", "app" to it.getString("app").let { a -> Launch.of(this@Main, a.substringBefore('/')) ?: a }, "display" to 0) }; Grip.ask("screen.close", "display" to d) }, ::note) { back(); look() } }
        val m = Shelf.all().filter { it.app.isEmpty() || s.getJSONArray("tasks").objects().any { t -> t.getString("app").substringBefore('/') == it.app.substringBefore('/') } }
        if (m.isNotEmpty()) button("Play a macro here", false, R.drawable.ic_play) { choose("Which macro?", m.map { it.name }) { i -> val app = s.getJSONArray("tasks").objects().firstOrNull()?.getString("app") ?: m[i].app; Deck.play(applicationContext, Macro(JSONObject(m[i].o.toString())).apply { back = true; this.app = app }, ::note) { note("${m[i].name} is running here") } } }
        row("Back", "Presses Back inside this screen", R.drawable.ic_back) { Native.run({ Grip.ask("key", "code" to 4, "display" to d) }, ::note) {} }
        row("Close this screen", "The app stops", R.drawable.ic_close, tint = Pearl.look.danger) { Native.run({ s.getJSONArray("tasks").objects().forEach { runCatching { Grip.ask("stop", "app" to it.getString("app").substringBefore('/')) } }; Grip.ask("screen.close", "display" to d) }, ::note) { back(); look() } }
    } }
    private val fingers = java.util.concurrent.Executors.newSingleThreadExecutor()
    override fun onDestroy() { super.onDestroy(); fingers.shutdown() }
}
