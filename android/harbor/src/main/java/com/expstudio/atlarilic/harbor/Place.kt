package com.expstudio.atlarilic.harbor

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.os.FileObserver
import android.view.*
import android.widget.*
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Where one side of a tab is, where it was, and where it came back from. */
class Place(var dir: String) { val past = ArrayDeque<String>(); val next = ArrayDeque<String>() }
class Tab(dirs: List<String>) { val places = List(2) { Place(dirs.getOrElse(it) { dirs.first() }) } }

val JSONObject.path: String get() = getString("path")
val JSONObject.name: String get() = getString("name")
val JSONObject.dir: Boolean get() = getBoolean("dir")
val JSONObject.size: Long get() = getLong("size")
val JSONObject.time: Long get() = getLong("time")
val JSONObject.kind: String get() = getString("kind")
val JSONObject.ext: String get() = name.substringAfterLast('.', "")
private val KINDS = mapOf("image" to "picture", "video" to "video", "audio" to "sound", "archive" to "archive", "app" to "app", "code" to "code", "text" to "text", "document" to "document")
/** "JPG picture", as in the column Type. */
fun type(o: JSONObject) = if (o.dir) "Folder" else listOf(o.ext.uppercase().take(6), KINDS[o.kind] ?: "file").filter { it.isNotEmpty() }.joinToString(" ").replaceFirstChar { it.uppercase() }

/** How a folder looks. Each folder can keep a look of its own. */
class Shape(val view: String, val sort: String, val desc: Boolean, val group: String) {
    companion object {
        private fun all() = P.data("looks")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()
        fun of(dir: String): Shape { val o = if (P.b("each")) all().optJSONObject(dir) else null; return Shape(o?.optString("view")?.ifEmpty { null } ?: P.s("view"), o?.optString("sort")?.ifEmpty { null } ?: P.s("sort"), o?.optBoolean("desc") ?: P.b("desc"), o?.optString("group")?.ifEmpty { null } ?: P.s("group")) }
        fun save(dir: String, s: Shape) { if (P.b("each") && dir.isNotEmpty()) { val o = all(); o.remove(dir); while (o.length() > 300) o.remove(o.keys().next()); P.save("looks", o.put(dir, JSONObject().put("view", s.view).put("sort", s.sort).put("desc", s.desc).put("group", s.group)).toString()) } else everywhere(s) }
        fun everywhere(s: Shape) { P.set("view", s.view); P.set("sort", s.sort); P.set("desc", s.desc); P.set("group", s.group) }
        fun forget() = P.save("looks", null)
    }
}

/** What can be taken back, newest last. Shared by all windows of Files. */
object Undo {
    class Step(val what: String, val moved: JSONArray, val copies: Boolean, val trash: String? = null, val volume: String = "")
    private val steps = ArrayList<Step>(); val last get() = steps.lastOrNull()
    fun add(s: Step) { steps += s; if (steps.size > 30) steps.removeAt(0) }
    fun pairs(vararg p: Pair<String, String>) = JSONArray(p.map { JSONArray(listOf(it.first, it.second)) })
    fun back(a: Main) { val s = steps.removeLastOrNull() ?: return a.note("There is nothing to undo")
        if (s.trash != null) Native.run({ Native.ask("harbor.undo", "volume" to s.volume, "id" to s.trash) }, { a.note(it); a.reload() }) { a.note("Put back"); a.reload() }
        else a.job("Undoing: ${s.what}", "harbor.back", "moved" to s.moved, "copies" to s.copies, "volume" to a.volume(s.moved.getJSONArray(0).getString(1))) { a.note("Undone: ${s.what}"); a.reload() } }
}

/** Tells a pane when something in its folder changes, whoever does it. */
class Watch(private val f: () -> Unit) {
    private var o: FileObserver? = null; private var of = ""; private val go = Runnable { f() }
    fun on(dir: String) { if (dir == of) return; off(); if (dir.isEmpty()) return; of = dir; val m = FileObserver.CREATE or FileObserver.DELETE or FileObserver.MOVED_FROM or FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE
        @Suppress("DEPRECATION") o = object : FileObserver(dir, m) { override fun onEvent(e: Int, p: String?) { if (e and m == 0) return; Native.ui.removeCallbacks(go); Native.ui.postDelayed(go, 400) } }.also { it.startWatching() } }
    fun off() { o?.stopWatching(); o = null; of = ""; Native.ui.removeCallbacks(go) }
}

/** One line of a small menu. Null between two lines draws a line. */
class Line(val text: String, val icon: Int = 0, val keys: String = "", val on: Boolean = true, val f: () -> Unit)
/** A small menu where the pointer or the button is, the way computers do it. */
fun Activity.pop(x: Int, y: Int, lines: List<Line?>) {
    val l = Pearl.look; val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)) }; lateinit var w: PopupWindow
    for ((n, i) in lines.withIndex()) { if (i == null) { if (n > 0 && n < lines.size - 1 && lines[n - 1] != null) box.addView(View(this).apply { setBackgroundColor(l.line) }, LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(dp(8), dp(4), dp(8), dp(4)) }); continue }
        box.addView(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(42); setPadding(dp(10), 0, dp(12), 0); isFocusable = true; alpha = if (i.on) 1f else .4f; background = RippleDrawable(ColorStateList.valueOf(l.line), null, pearl(-1, 12, false)); contentDescription = i.text
            addView(if (i.icon != 0) iconView(i.icon, l.accent) else View(context), dp(20), dp(20)); addView(label(i.text, 15f, l.ink).apply { setPadding(dp(12), 0, dp(12), 0); isSingleLine = true }, LinearLayout.LayoutParams(0, -2, 1f)); if (i.keys.isNotEmpty()) addView(label(i.keys, 12.5f, l.muted))
            if (i.on) setOnClickListener { w.dismiss(); i.f() } }, -1, -2) }
    val wide = minOf(dp(270), window.decorView.width - dp(16)); val scroll = ScrollView(this).apply { addView(box); isVerticalScrollBarEnabled = false; background = pearl(l.surface, 20) }
    scroll.measure(View.MeasureSpec.makeMeasureSpec(wide, View.MeasureSpec.EXACTLY), 0); val top = window.decorView; val high = minOf(scroll.measuredHeight, top.height - dp(48))
    w = PopupWindow(scroll, wide, high, true).apply { elevation = dpf(12); setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0)); isOutsideTouchable = true }
    runCatching { w.showAtLocation(top, Gravity.NO_GRAVITY, x.coerceIn(dp(8), maxOf(dp(8), top.width - wide - dp(8))), (if (y + high > top.height - dp(8)) y - high else y).coerceIn(dp(24), maxOf(dp(24), top.height - high - dp(8)))) }
}
fun Activity.pop(v: View, lines: List<Line?>) { val at = IntArray(2); v.getLocationInWindow(at); pop(at[0], at[1] + v.height + dp(4), lines) }
/** Where on this window the pointer is. */
fun Activity.at(e: MotionEvent): Pair<Int, Int> { val o = IntArray(2); window.decorView.getLocationOnScreen(o); return e.rawX.toInt() - o[0] to e.rawY.toInt() - o[1] }

/** The list on the left: places people go to often, and every folder as a tree. */
class Side(private val a: Main, private val done: () -> Unit = {}) : ScrollView(a) {
    companion object { private val open = HashSet<String>(); private val kids = HashMap<String, List<JSONObject>>() }
    private val l = Pearl.look; private val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(8), a.dp(8), a.dp(4), a.dp(24)) }
    init { isVerticalScrollBarEnabled = false; addView(box); draw() }
    fun fresh() { kids.clear(); draw() }
    fun draw() {
        val y = scrollY; box.removeAllViews(); val here = a.pane()?.dir ?: ""
        line("Start", R.drawable.ic_window, "", here, 0)
        head("Quick access"); val home = a.home
        for ((n, t, i) in listOf(Triple("Download", "Downloads", R.drawable.ic_download), Triple("Documents", "Documents", R.drawable.ic_file), Triple("DCIM", "Camera", R.drawable.ic_image), Triple("Pictures", "Pictures", R.drawable.ic_image), Triple("Music", "Music", R.drawable.ic_audio), Triple("Movies", "Videos", R.drawable.ic_video))) if (File(home, n).isDirectory) line(t, i, "$home/$n", here, 0)
        for (s in a.stars()) if (File(s).isDirectory) line(File(s).name, R.drawable.ic_star, s, here, 0) else if (File(s).isFile && !a.picking) line(File(s).name, R.drawable.ic_star, s, here, 0) { a.pane()?.act("f_open", listOf(s)) }
        head("This phone"); drive("Phone storage", home, here); a.cards().forEach { drive("Card ${it.name}", it.path, here) }
        if (!a.picking) { head("More"); line("Trash", R.drawable.ic_trash, null, here, 0) { a.pane()?.folder("d_trash") }; line("Keyboard shortcuts", R.drawable.ic_info, null, here, 0) { a.pane()?.folder("d_keys") }; line("Options", R.drawable.ic_sliders, null, here, 0) { a.startActivity(android.content.Intent(a, Options::class.java)) } }
        post { scrollTo(0, y) }
    }
    private fun head(t: String) = box.addView(a.label(t, 12.5f, l.muted, true).apply { setPadding(a.dp(10), a.dp(14), 0, a.dp(4)) })
    private fun drive(t: String, p: String, here: String) { line(t, R.drawable.ic_drive, p, here, 0, tree = true); val f = File(p); if (f.totalSpace > 0) { box.addView(Bar(a, floatArrayOf(1f - f.usableSpace.toFloat() / f.totalSpace), intArrayOf(if (f.usableSpace < f.totalSpace / 20) l.danger else l.accent)), LinearLayout.LayoutParams(-1, a.dp(5)).apply { setMargins(a.dp(40), a.dp(2), a.dp(14), 0) }); box.addView(a.label("${size(f.usableSpace)} free of ${size(f.totalSpace)}", 11.5f, l.muted).apply { setPadding(a.dp(40), a.dp(2), 0, a.dp(4)) }) }; branch(p, here, 1) }
    private fun branch(p: String, here: String, deep: Int) { if (p !in open) return; val k = kids[p]
        if (k == null) { Native.run({ Native.arr("harbor.folders", "path" to p, "hidden" to P.b("hidden")).objects() }, { kids[p] = emptyList() }) { kids[p] = it; draw() }; return }
        for (f in k) { line(f.name, R.drawable.ic_folder, f.path, here, deep, tree = f.getBoolean("more")); branch(f.path, here, deep + 1) } }
    private fun line(t: String, icon: Int, p: String?, here: String, deep: Int, tree: Boolean = false, f: (() -> Unit)? = null) {
        val on = p != null && p == here && f == null
        val v = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = a.dp(38); isFocusable = true; background = if (on) a.pearl(l.soft, 12, false) else RippleDrawable(ColorStateList.valueOf(l.line), null, a.pearl(-1, 12, false)); setPadding(a.dp(2 + 14 * deep), 0, a.dp(8), 0); contentDescription = t }
        v.addView(if (tree) ImageView(a).apply { setImageResource(R.drawable.ic_forward); setColorFilter(l.muted); setPadding(a.dp(7), a.dp(9), a.dp(3), a.dp(9)); rotation = if (p in open) 90f else 0f; contentDescription = if (p in open) "Fold $t" else "Unfold $t"; setOnClickListener { if (!open.remove(p)) open.add(p!!); draw() } } else View(a), a.dp(26), a.dp(34))
        v.addView(a.iconView(icon, l.accent), a.dp(19), a.dp(19)); v.addView(a.label(t, 14.5f, l.ink, on).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(a.dp(10), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
        v.setOnClickListener { Pearl.tick(it); if (f != null) f() else a.pane()?.go(p!!); done() }
        if (p != null) { val more = { listOfNotNull(Line("Open in a new tab", R.drawable.ic_plus) { a.open(p); done() }, if (p in a.stars()) Line("Remove the star", R.drawable.ic_star) { a.star(p) } else null) }; if (p.isNotEmpty() && f == null) { v.setOnLongClickListener { a.pop(it, more()); true }; v.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN && e.buttonState and MotionEvent.BUTTON_SECONDARY != 0) { val (x, y) = a.at(e); a.pop(x, y, more()); true } else if (e.actionMasked == MotionEvent.ACTION_DOWN && e.buttonState and MotionEvent.BUTTON_TERTIARY != 0) { a.open(p); true } else false }; v.setOnDragListener { x, e -> if (e.action == DragEvent.ACTION_DRAG_ENTERED) x.background = a.pearl(l.soft, 12, false) else if (e.action in setOf(DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED)) x.background = if (on) a.pearl(l.soft, 12, false) else null; a.drop(e, p) } } }
        box.addView(v, LinearLayout.LayoutParams(-1, -2))
    }
}
