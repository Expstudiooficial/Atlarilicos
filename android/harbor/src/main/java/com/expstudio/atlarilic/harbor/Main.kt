package com.expstudio.atlarilic.harbor

import android.app.Activity
import android.content.*
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.*
import android.provider.OpenableColumns
import android.util.LruCache
import android.view.*
import android.widget.*
import com.expstudio.atlarilic.kit.*
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Files being copied or moved, shared by every Harbor window. */
object Clip { var paths: List<String> = emptyList(); var move = false }
/** Files dragged between Harbor windows and panes. */
class Drag(val paths: List<String>, val from: String)

internal val ICON = mapOf("image" to R.drawable.ic_image, "video" to R.drawable.ic_video, "audio" to R.drawable.ic_audio, "archive" to R.drawable.ic_archive, "app" to R.drawable.ic_app, "code" to R.drawable.ic_code, "text" to R.drawable.ic_file, "document" to R.drawable.ic_file, "folder" to R.drawable.ic_folder)

/** Another app asked for a file: the same explorer, but a tap gives the file to that app. */
class Pick : Main() { override val picking = true }
open class Main : Activity() {
    open val picking = false; lateinit var shelf: Shelf; fun pane() = panes.getOrNull(at)
    private lateinit var root: LinearLayout; private val panes = ArrayList<Pane>(); private var at = 0
    val home: String = Environment.getExternalStorageDirectory().path
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); P.init(this); Pearl.load(this); Pearl.window(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; setContentView(root)
        root.setOnApplyWindowInsetsListener { _, i -> if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout()).let { root.setPadding(it.left, it.top, it.right, it.bottom) } else @Suppress("DEPRECATION") root.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom); i }
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { back() }
        layout(b?.getStringArrayList("dirs"))
        if (canFiles(this)) Native.run({ Native.ask("harbor.purge", "volume" to home, "days" to P.i("trash_days")) }) {}
        receive(intent)
    }
    private var asked = false
    override fun onResume() { super.onResume(); Tilt.start(this); if (asked != canFiles(this)) { asked = canFiles(this); layout(null) } else { panes.forEach { it.load() }; if (::shelf.isInitialized) shelf.draw() } }
    override fun onPause() { super.onPause(); Tilt.stop(this) }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putStringArrayList("dirs", ArrayList(panes.map { it.dir })) }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); layout(panes.map { it.dir }) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); i.getStringExtra("dir")?.let { panes.firstOrNull()?.go(it) }; receive(i) }
    fun layout(dirs: List<String>?) {
        root.removeAllViews(); panes.clear()
        if (!canFiles(this)) { root.addView(ScrollView(this).apply { addView(Col(this@Main).apply { needFiles(this@Main, "Files needs access to your storage to show and move them. Nothing leaves the phone.") }) }, -1, -1); return }
        val two = P.s("panes") == "two" || P.s("panes") == "auto" && resources.configuration.screenWidthDp >= 600
        val start = intent.getStringExtra("dir") ?: P.data("dir")?.takeIf { P.b("remember") && File(it).isDirectory } ?: ""; val row = LinearLayout(this); root.addView(row, LinearLayout.LayoutParams(-1, 0, 1f)); shelf = Shelf(this); if (!picking) root.addView(shelf, -1, -2)
        for (n in 0..if (two) 1 else 0) { val p = Pane(this, n, dirs?.getOrNull(n) ?: if (n == 0) start else home); panes.add(p); row.addView(p, LinearLayout.LayoutParams(0, -1, 1f)); p.load() }
        root.requestApplyInsets()
    }
    /** Gives the chosen files to the app that asked. */
    fun hand(ps: List<String>) {
        val u = ps.filter { File(it).isFile }.map { Files.uri(it) }; if (u.isEmpty()) return note("Choose a file, not a folder")
        setResult(RESULT_OK, Intent().apply { if (u.size == 1) setDataAndType(u[0], Files.mime(ps[0])); clipData = ClipData("Files", arrayOf("*/*"), ClipData.Item(u[0])).apply { u.drop(1).forEach { addItem(ClipData.Item(it)) } }; addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }); finish()
    }
    /** What the asking app can open. Folders always show. */
    fun fits(name: String): Boolean {
        if (!picking) return true; val want = intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList() ?: listOf(intent.type ?: "*/*"); val m = Files.mime(name)
        return want.any { it == "*/*" || it == m || it.endsWith("/*") && m.startsWith(it.dropLast(1)) }
    }
    val many get() = !picking || intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
    fun touch(p: Pane) { at = panes.indexOf(p).coerceAtLeast(0) }
    fun reload() = panes.forEach { it.load() }
    @Deprecated("Deprecated in Java") override fun onBackPressed() = back()
    private fun back() { val p = panes.getOrNull(at) ?: return finish(); if (!p.back()) finish() }
    fun note(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    /** Runs a Rust job and shows how far it is. */
    fun job(title: String, method: String, vararg a: Pair<String, Any?>, done: (JSONObject) -> Unit = { reload() }) {
        val id = runCatching { Native.ask(method, *a) }.getOrElse { note(it.message ?: "It did not work"); return }
        lateinit var ring: Ring; var gone = false
        val d = sheet(title) { d -> ring = ring("", "", 0f); button("Stop", false) { Native.ask("harbor.job", "id" to id, "stop" to true) }; button("Hide", false) { d.dismiss() } }
        d.setOnDismissListener { gone = true }
        fun step() { val j = runCatching { Native.obj("harbor.job", "id" to id) }.getOrNull() ?: return
            val (n, t) = j.getLong("done") to j.getLong("total"); if (!gone) ring.set(if (t > 0) "${n * 100 / t}%" else size(n), if (t > 0) "${size(n)} of ${size(t)}" else "", if (t > 0) n.toFloat() / t else 0f)
            if (j.getBoolean("finished")) { if (!gone) d.dismiss(); val e = j.getJSONArray("errors").strings(); if (e.isNotEmpty()) sheet("Some things did not work") { e.take(20).forEach { text(it) } }; if (!isFinishing) done(j) } else Native.ui.postDelayed(::step, 120) }
        step()
    }
    fun put(paths: List<String>, to: String, move: Boolean) {
        val inside = paths.filter { to == it || to.startsWith("$it/") }; if (inside.isNotEmpty()) return note("A folder cannot go inside itself")
        val taken = paths.any { File(to, File(it).name).exists() }
        fun go(c: String) = job(if (move) "Moving ${count(paths.size, "item")}" else "Copying ${count(paths.size, "item")}", "harbor.transfer", "paths" to paths, "to" to to, "move" to move, "clash" to c)
        if (taken && P.s("clash") == "ask") sheet("Some names are already taken") { d -> for ((k, t) in listOf("rename" to "Keep both", "replace" to "Replace the old ones", "skip" to "Skip these")) button(t, k == "rename") { d.dismiss(); go(k) } } else go(if (P.s("clash") == "ask") "rename" else P.s("clash"))
    }
    /** Files arriving from another app, dropped in or shared. */
    fun bring(uris: List<Uri>, to: String, then: ((List<String>) -> Unit)? = null) = Native.run({ val out = ArrayList<String>(); File(to).mkdirs()
        for (u in uris) { val name = contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: u.lastPathSegment ?: "file"
            var f = File(to, name.substringAfterLast('/').trim('.').ifEmpty { "file" }); var k = 1; while (f.exists()) f = File(to, "${name.substringBeforeLast('.')} (${k++})" + name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" })
            contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { i.copyTo(it, 1 shl 18) } }; out += f.path }; out }, { note("That could not be saved: $it"); reload() }) { if (then != null) then(it) else note("Saved ${count(it.size, "file")}"); reload() }
    /** Something dropped by another app or another window of this one. */
    fun take(e: DragEvent, to: String, then: ((List<String>) -> Unit)? = null): Boolean {
        val x = e.clipData ?: return false; val uris = (0 until x.itemCount).mapNotNull { x.getItemAt(it).uri }
        // Another window of Files: its paths are only trusted because both windows run as the same app with the same rights.
        val paths = uris.filter { it.authority == "com.expstudio.atlarilic.harbor.files" }.mapNotNull { it.path }
        if (paths.isNotEmpty() && paths.size == uris.size) { if (then != null) then(paths) else if (File(paths[0]).parent != to) put(paths, to, P.b("drag_move")); return true }
        val text = if (uris.isEmpty()) (0 until x.itemCount).mapNotNull { x.getItemAt(it).text }.joinToString("\n") else ""
        if (text.isNotEmpty()) { Native.run({ File(to).mkdirs(); val f = Native.ask("harbor.touch", "path" to "$to/Dropped text.txt") as String; Native.ask("harbor.write", "path" to f, "text" to text); f }, ::note) { if (then != null) then(listOf(it)); reload() }; return true }
        if (uris.isEmpty()) return false; requestDragAndDropPermissions(e); bring(uris, to, then); return true
    }
    /** Picks files up. They can be dropped in this window, another one, or another app. */
    fun lift(v: View, ps: List<String>, from: String) {
        val files = ps.filter { File(it).isFile }.take(200); val l = Pearl.look; val clip = if (files.isEmpty()) ClipData.newPlainText("", ps.joinToString("\n")) else ClipData(ClipDescription("Files", files.map { Files.mime(it) }.distinct().toTypedArray()), ClipData.Item(Files.uri(files[0]))).apply { files.drop(1).forEach { addItem(ClipData.Item(Files.uri(it))) } }
        v.startDragAndDrop(clip, object : View.DragShadowBuilder() { val t = label(if (ps.size == 1) File(ps[0]).name else count(ps.size, "item"), 15f, l.onAccent, true).apply { background = pearl(l.accent, 22, false); setPadding(dp(18), dp(12), dp(18), dp(12)); maxWidth = dp(240); measure(0, 0); layout(0, 0, measuredWidth, measuredHeight) }
            override fun onProvideShadowMetrics(s: android.graphics.Point, t2: android.graphics.Point) { s.set(t.measuredWidth, t.measuredHeight); t2.set(t.measuredWidth / 2, t.measuredHeight + dp(18)) }; override fun onDrawShadow(c: android.graphics.Canvas) = t.draw(c) }, Drag(ps, from), View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ)
    }
    private fun receive(i: Intent) {
        @Suppress("DEPRECATION") val u = when (i.action) { Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)); Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) ?: emptyList(); else -> return }
        i.action = Intent.ACTION_MAIN; val p = panes.firstOrNull() ?: return; val to = p.dir.ifEmpty { "$home/Download" }; if (u.isNotEmpty()) sheet("Save ${count(u.size, "file")}") { d -> text("Into ${to.removePrefix(home).ifEmpty { "Phone" }}"); button("Save here") { d.dismiss(); bring(u, to) }; button("Put on the shelf", false) { d.dismiss(); bring(u, "$home/Download/Shelf") { shelf.add(it) } } }
    }
}

/** One folder on screen. Two of them sit side by side on wide screens. */
class Pane(private val a: Main, private val n: Int, var dir: String) : LinearLayout(a) {
    private val l = Pearl.look; private val list = ListView(a); private val head = LinearLayout(a); private val foot = LinearLayout(a); private var items: List<JSONObject> = emptyList(); private val sel = LinkedHashSet<String>(); private var found: String? = null; private var wrong: String? = null; private var dash: ScrollView? = null; private var gen = 0; private var ready = false; private var at = 0
    companion object { /** What the last count found, so the first page is there at once. */ var seen: JSONObject? = null }
    private val cols get() = if (P.s("view") == "grid") P.i("grid_cols") else 1
    private val ad: BaseAdapter = object : BaseAdapter() {
        override fun getCount() = (items.size + cols - 1) / cols; override fun getItem(i: Int) = i; override fun getItemId(i: Int) = i.toLong(); override fun isEnabled(i: Int) = false
        override fun getView(i: Int, v: View?, p: ViewGroup): View = if (cols == 1) row(items[i]) else LinearLayout(a).apply { for (k in 0 until cols) addView(items.getOrNull(i * cols + k)?.let(::tile) ?: View(a), LayoutParams(0, a.dp(118), 1f).apply { setMargins(a.dp(4), a.dp(4), a.dp(4), a.dp(4)) }) }
    }
    init {
        orientation = VERTICAL; setPadding(a.dp(12), 0, a.dp(12), 0)
        head.orientation = VERTICAL; addView(head)
        list.apply { divider = null; selector = android.graphics.drawable.ColorDrawable(0); isVerticalScrollBarEnabled = false; adapter = ad; emptyView = null }
        addView(list, LayoutParams(-1, 0, 1f)); foot.gravity = Gravity.CENTER_VERTICAL; addView(foot)
        setOnDragListener { _, e -> drop(e, dir) }
    }
    fun go(d: String) { sel.clear(); found = null; wrong = null; ready = false; items = emptyList(); dir = d; draw(); if (n == 0) P.save("dir", d); load(); list.setSelection(0) }
    fun back(): Boolean { if (sel.isNotEmpty()) { sel.clear(); draw(); return true }; if (found != null) { go(dir); return true }; if (dir.isEmpty()) return false; go(if (dir == a.home || dir == "/" || Regex("/storage/[^/]+").matches(dir)) "" else File(dir).parent ?: ""); return true }
    fun load() {
        if (found != null) return; if (head.childCount == 0) draw(); val g = ++gen
        if (dir.isEmpty()) { Native.run({ Native.obj("harbor.overview", "path" to a.home) }, { if (g == gen) { wrong = it; draw() } }) { seen = it; if (g == gen && sel.isEmpty()) draw() }; return }
        val v = mapOf("sort" to P.s("sort"), "desc" to P.b("desc"), "hidden" to P.b("hidden"), "mixed" to P.b("mixed")); val d = dir
        Native.run({ Native.arr("harbor.list", "path" to d, "view" to v).objects().filter { it.getBoolean("dir") || a.fits(it.getString("name")) } }, { if (g == gen) { ready = true; items = emptyList(); wrong = it; draw() } }) { if (g == gen) { ready = true; wrong = null; items = it; sel.retainAll(it.map { x -> x.getString("path") }.toSet()); draw() } }
    }
    /** A list that is not one folder: a kind of file, search results, the biggest files. */
    private fun show(title: String, l: List<JSONObject>) { found = title; wrong = null; ready = true; sel.clear(); items = l.filter { a.fits(it.getString("name")) }; draw(); list.setSelection(0) }
    private fun find(title: String, q: Map<String, Any?>, sort: (JSONObject) -> Long = { -it.getLong("time") }) = a.job(title, "harbor.search", "path" to dir.ifEmpty { a.home }, "query" to q) { j -> show(title, j.getJSONArray("found").objects().sortedBy(sort)) }

    /** The first page: what is on the phone, what is new and where things are. */
    private fun home(): Col = Col(a).apply {
        setPadding(0, 0, 0, a.dp(20)); val o = seen
        if (wrong != null) { text("The storage could not be read: $wrong", l.danger); button("Try again", icon = R.drawable.ic_refresh) { wrong = null; draw(); load() } }
        val (free, total) = if (o != null) o.getLong("free") to o.getLong("total") else File(a.home).let { it.usableSpace to it.totalSpace }
        if (total > 0) { bar(1f - free.toFloat() / total, if (free < total / 20) l.danger else l.accent); text("${size(free)} free of ${size(total)}" + if (a.picking) "\nTap a file to give it to the app that asked." else "") }
        fun tiles(x: List<View>) { val c = if (a.resources.configuration.screenWidthDp >= 600 && !P.s("panes").let { it != "one" }) 6 else 4; x.chunked(c).forEach { r -> put(LinearLayout(a).apply { for (k in 0 until c) addView(r.getOrNull(k) ?: View(a), LayoutParams(0, a.dp(92), 1f).apply { setMargins(a.dp(3), a.dp(3), a.dp(3), a.dp(3)) }) }, 0) } }
        fun tile(t: String, sub: String, i: Int, f: () -> Unit) = LinearLayout(a).apply { orientation = VERTICAL; gravity = Gravity.CENTER; background = a.pearl(l.surface, 22); isFocusable = true; addView(ImageView(a).apply { setImageResource(i); setColorFilter(l.accent) }, a.dp(28), a.dp(28)); addView(a.label(t, 12.5f, l.ink, true).apply { gravity = Gravity.CENTER; isSingleLine = true; setPadding(0, a.dp(4), 0, 0) }); addView(a.label(sub, 11.5f, l.muted).apply { gravity = Gravity.CENTER; isSingleLine = true }); setOnClickListener { Pearl.tick(it); f() } }
        fun many(k: String) = o?.getJSONObject("kinds")?.optJSONArray(k)?.let { "%,d".format(it.getLong(0)) } ?: if (o == null) "…" else "0"
        tiles(listOf(Triple("Pictures", "image", R.drawable.ic_image), Triple("Videos", "video", R.drawable.ic_video), Triple("Music", "audio", R.drawable.ic_audio), Triple("Documents", "document", R.drawable.ic_file), Triple("Archives", "archive", R.drawable.ic_archive), Triple("App files", "app", R.drawable.ic_app), Triple("Code", "code", R.drawable.ic_code)).map { (t, k, i) -> tile(t, many(k), i) { find(t, mapOf("kind" to k, "limit" to 20000)) } } +
            tile("Downloads", "", R.drawable.ic_download) { go(a.home + "/Download") }.apply { setOnDragListener { _, e -> drop(e, a.home + "/Download") } })
        val new = o?.getJSONArray("recent")?.objects()?.filter { a.fits(it.getString("name")) }.orEmpty()
        if (new.isNotEmpty()) { head("New"); val r = LinearLayout(a); for (x in new.take(24)) r.addView(this@Pane.tile(x), a.dp(104), a.dp(118)); put(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(r) }, 2) }
        head("Places"); fun place(t: String, sub: String, i: Int, to: String) = row(t, sub, i) { go(to) }.setOnDragListener { x, e -> hover(x, e, to); drop(e, to) }
        place("Phone storage", "Everything you and your apps saved", R.drawable.ic_drive, a.home); File("/storage").listFiles()?.filter { it.name.contains('-') && it.canRead() }?.forEach { place("Card ${it.name}", "${size(it.usableSpace)} free", R.drawable.ic_drive, it.path) }
        stars().filter { File(it).exists() }.forEach { p -> if (File(p).isDirectory) place(File(p).name, p.removePrefix(a.home + "/"), R.drawable.ic_star, p) else row(File(p).name, p.removePrefix(a.home + "/"), R.drawable.ic_star) { act("f_open", listOf(p)) } }
        if (!a.picking) { row("Trash", if (o == null) "" else size(o.getLong("trash")), R.drawable.ic_trash) { folder("d_trash") }
            head("Make room"); row("Biggest files", "The 40 that take the most space", R.drawable.ic_sort) { seen?.let { show("Biggest files", it.getJSONArray("big").objects()) } ?: a.note("Still counting") }
            row("Same file twice", "Finds copies by what is in them, not by name", R.drawable.ic_copy) { a.job("Comparing files", "harbor.same", "path" to a.home) { j -> show("Copies", j.getJSONArray("found").objects()) } }
            head("More"); row("Move to another phone", "Contacts, messages, calls, calendar and apps in one file", R.drawable.ic_send) { a.startActivity(Intent(a, Move::class.java)) }; row("Send files over Wi-Fi", "Opens Server, so any computer nearby can fetch and send", R.drawable.ic_network) { a.packageManager.getLaunchIntentForPackage("com.expstudio.atlarilic.beacon")?.let(a::startActivity) ?: a.note("Server is not on this phone") } }
    }
    private fun draw() {
        head.removeAllViews(); a.touch(this)
        val bar = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(a.dp(4), a.dp(10), 0, a.dp(2)) }
        if (dir.isNotEmpty() || found != null || sel.isNotEmpty()) bar.addView(a.iconButton(if (sel.isEmpty()) R.drawable.ic_back else R.drawable.ic_close, if (sel.isEmpty()) "Back" else "Clear the selection") { back() }, a.dp(44), a.dp(44))
        val title = when { sel.isNotEmpty() -> "${sel.size} selected"; found != null -> "$found · ${items.size}"; dir.isEmpty() -> if (a.picking) "Choose a file" else "Files"; dir == a.home -> "Phone storage"; else -> File(dir).name.ifEmpty { "/" } }
        bar.addView(a.label(title, 24f, l.ink, true).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }, LayoutParams(0, -2, 1f))
        if (sel.isEmpty()) { bar.addView(a.iconButton(R.drawable.ic_search, "Search") { search() }, a.dp(44), a.dp(44)); bar.addView(a.iconButton(R.drawable.ic_more, "Folder menu") { menu() }, a.dp(44), a.dp(44)) }
        head.addView(bar); dash?.let(::removeView); dash = null; val front = dir.isEmpty() && found == null; list.visibility = if (front) View.GONE else View.VISIBLE
        if (front) dash = ScrollView(a).apply { isVerticalScrollBarEnabled = false; addView(runCatching { home() }.getOrElse { e -> Col(a).apply { text("This page could not be shown: ${e.message}", l.danger); button("Open the phone storage") { go(a.home) } } }) }.also { val y = at; addView(it, 1, LayoutParams(-1, 0, 1f)); it.post { it.scrollY = y }; it.setOnScrollChangeListener { _, _, n, _, _ -> at = n } }
        if (!front && found == null && sel.isEmpty()) {
            val path = LinearLayout(a); val scroll = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(path) }
            fun chip(t: String, to: String) = path.addView(a.label(t, 14f, if (to == dir) l.ink else l.muted).apply { background = a.pearl(if (to == dir) l.raised else l.ground, 18, to == dir); setPadding(a.dp(13), a.dp(8), a.dp(13), a.dp(8)); setOnClickListener { go(to) }; setOnDragListener { _, e -> drop(e, to) } })
            chip("Files", ""); chip("Phone", a.home); if (dir.startsWith(a.home + "/")) { var p = a.home; dir.removePrefix(a.home + "/").split('/').forEach { p += "/$it"; chip(it, p) } } else if (dir != a.home) chip(dir, dir)
            head.addView(scroll, LayoutParams(-1, -2).apply { bottomMargin = a.dp(6) }); scroll.post { scroll.fullScroll(FOCUS_RIGHT) }
        }
        if (wrong != null && !front) head.addView(a.label("This folder cannot be opened: $wrong", 15f, l.danger).apply { setPadding(a.dp(8), a.dp(24), a.dp(8), 0) }) else if (items.isEmpty() && !front) head.addView(a.label(if (!ready) "Opening…" else if (found != null) "Nothing matches." else "This folder is empty. Drop files here or use the menu to add some.", 15f, l.muted).apply { setPadding(a.dp(8), a.dp(24), a.dp(8), 0) })
        foot.removeAllViews()
        if (sel.isNotEmpty() && a.picking) foot.addView(a.label("Use ${count(sel.size, "file")}", 15f, l.onAccent, true).apply { gravity = Gravity.CENTER; background = a.pearl(l.accent, 27); setOnClickListener { a.hand(sel.toList()) } }, LayoutParams(0, a.dp(54), 1f))
        else if (sel.isNotEmpty()) { fun b(i: Int, t: String, k: String) = foot.addView(a.iconButton(i, t) { act(k, sel.toList()) }, LayoutParams(0, a.dp(56), 1f))
            b(R.drawable.ic_copy, "Copy", "f_copy"); b(R.drawable.ic_cut, "Move", "f_cut"); b(R.drawable.ic_share, "Send", "f_share"); b(R.drawable.ic_trash, "Move to trash", "f_trash"); foot.addView(a.iconButton(R.drawable.ic_more, "More") { sheet(sel.toList()) }, LayoutParams(0, a.dp(56), 1f)) }
        else if (Clip.paths.isNotEmpty() && dir.isNotEmpty()) { foot.addView(a.label("${if (Clip.move) "Move" else "Copy"} ${count(Clip.paths.size, "item")} here", 15f, l.onAccent, true).apply { gravity = Gravity.CENTER; background = a.pearl(l.accent, 27); setOnClickListener { folder("d_paste") } }, LayoutParams(0, a.dp(54), 1f)); foot.addView(a.iconButton(R.drawable.ic_close, "Cancel") { Clip.paths = emptyList(); a.reload() }, a.dp(54), a.dp(54)) }
        ad.notifyDataSetChanged()
    }
    private fun icon(o: JSONObject, px: Int) = ImageView(a).apply { val k = o.getString("kind"); setImageResource(ICON[k] ?: R.drawable.ic_file); setColorFilter(if (o.getBoolean("dir")) l.accent else l.muted); scaleType = ImageView.ScaleType.CENTER_INSIDE; if (P.b("thumbs") && (k == "image" || k == "video" || k == "app")) Thumbs.show(this, o.getString("path"), k, px, o.getLong("time")) }
    private fun sub(o: JSONObject) = if (o.getBoolean("dir")) (if (o.getLong("size") > 0) size(o.getLong("size")) + "  ·  " else "") + day(o.getLong("time")) else size(o.getLong("size")) + "  ·  " + day(o.getLong("time"))
    private fun wire(v: View, o: JSONObject) {
        val p = o.getString("path"); v.background = a.pearl(if (p in sel) l.soft else l.surface); if (Build.VERSION.SDK_INT >= 30) v.stateDescription = if (p in sel) "Selected" else null
        v.setOnClickListener { Pearl.tick(it); a.touch(this); if (sel.isNotEmpty()) flip(p) else if (o.getBoolean("dir")) go(p) else if (a.picking) a.hand(listOf(p)) else act("f_open", listOf(p)) }
        v.setOnLongClickListener { Pearl.tick(it, true); if (a.picking) { if (a.many) flip(p); return@setOnLongClickListener true }; if (sel.isEmpty() || p !in sel) flip(p); a.lift(it, sel.toList(), dir); true }
        if (o.getBoolean("dir")) v.setOnDragListener { x, e -> if (e.action == DragEvent.ACTION_DRAG_ENTERED) x.background = a.pearl(l.soft) else if (e.action == DragEvent.ACTION_DRAG_EXITED) x.background = a.pearl(l.surface); hover(x, e, p); drop(e, p) }
    }
    private var wait: Runnable? = null
    /** Holding files over a folder for a moment opens it, as deep as needed. */
    private fun hover(v: View, e: DragEvent, p: String) { when (e.action) { DragEvent.ACTION_DRAG_ENTERED -> { wait?.let(Native.ui::removeCallbacks); val r = Runnable { if (P.b("spring") && dir != p) { Pearl.tick(this, true); go(p) } }; wait = r; Native.ui.postDelayed(r, 1100) }; DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DROP, DragEvent.ACTION_DRAG_ENDED -> { wait?.let(Native.ui::removeCallbacks); wait = null } } }
    private fun flip(p: String) { if (!sel.remove(p)) sel.add(p); draw() }
    private fun row(o: JSONObject): View = FrameLayout(a).apply { setPadding(0, a.dp(3), 0, a.dp(3)); addView(LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(a.dp(12), a.dp(8), a.dp(14), a.dp(8)); minimumHeight = a.dp(58); addView(icon(o, a.dp(38)), a.dp(38), a.dp(38)); addView(LinearLayout(a).apply { orientation = VERTICAL; setPadding(a.dp(14), 0, 0, 0); addView(a.label(o.getString("name"), 16f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }); if (P.b("details")) addView(a.label(sub(o), 13f, l.muted)) }, LayoutParams(0, -2, 1f)); wire(this, o) }) }
    private fun tile(o: JSONObject): View = LinearLayout(a).apply { orientation = VERTICAL; gravity = Gravity.CENTER; setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(8)); addView(icon(o, a.dp(60)), a.dp(60), a.dp(60)); addView(a.label(o.getString("name"), 13f).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }); wire(this, o) }

    // Drag and drop works inside a window, between two windows, and with other apps.
    private fun drop(e: DragEvent, to: String): Boolean {
        if (e.action != DragEvent.ACTION_DROP) return !a.picking; if (to.isEmpty()) { val own = e.localState as? Drag; if (own != null) a.shelf.add(own.paths) else a.take(e, a.home + "/Download/Shelf") { a.shelf.add(it) }; return true }
        val own = e.localState as? Drag ?: return a.take(e, to); if (own.from == to || to in own.paths || own.paths.all { File(it).parent == to }) return true
        sel.clear(); a.put(own.paths, to, P.b("drag_move")); if (own.from == "shelf") { Shelf.save(Shelf.all() - own.paths.toSet()); a.shelf.draw() }; return true
    }

    private fun stars() = P.data("stars")?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()
    private fun star(p: String) { val s = stars(); P.save("stars", (if (p in s) s - p else s + p).joinToString("\n")); draw() }
    private fun sheet(ps: List<String>) = a.sheet(if (ps.size == 1) File(ps[0]).name else count(ps.size, "item")) { d ->
        val one = ps.size == 1; val file = one && File(ps[0]).isFile; val zip = file && ps[0].lowercase().let { it.endsWith(".zip") || it.endsWith(".tar") || it.endsWith(".gz") || it.endsWith(".tgz") || it.endsWith(".apk") }
        acts("File", keep = { k -> when (k) { "f_open", "f_with", "f_float", "f_text", "f_hex", "f_hash" -> file; "f_peek" -> zip && !ps[0].endsWith("gz") && !ps[0].endsWith("tar"); "f_unzip" -> zip; "f_batch" -> !one; "f_folder" -> found != null || dir.isEmpty(); "f_code" -> file && Files.mime(ps[0]).let { m -> m.startsWith("text/") || m.contains("script") || m.contains("json") || m == "application/octet-stream" }; "f_rename", "f_info", "f_star" -> one; else -> true } }) { d.dismiss(); act(it, ps) }
    }
    private fun view(p: String) = Intent(Intent.ACTION_VIEW).setDataAndType(Files.uri(p), Files.mime(p)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    private fun tell(title: String, f: () -> String) = Native.run(f, a::note) { t -> a.sheet(title) { put(a.label(t, 14f).apply { setTextIsSelectable(true); if (title == "Bytes") typeface = android.graphics.Typeface.MONOSPACE; background = a.pearl(l.raised); setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(14)) }) } }
    fun act(k: String, ps: List<String>) {
        val p = ps[0]; val f = File(p); fun clear() { sel.clear(); draw() }
        when (k) {
            "f_open" -> if (f.extension.lowercase() in setOf("zip", "tar", "tgz")) sheet(ps) else runCatching { a.startActivity(view(p)) }.onFailure { val t = runCatching { Native.ask("harbor.read", "path" to p) }.isSuccess; if (t) act("f_text", ps) else a.note("No app here opens this kind of file") }
            "f_with" -> a.startActivity(Intent.createChooser(view(p), "Open with"))
            "f_float" -> { val m = resources.displayMetrics; val w = m.widthPixels * 9 / 10; val h = m.heightPixels * 6 / 10; val b = android.app.ActivityOptions.makeBasic().setLaunchBounds(android.graphics.Rect((m.widthPixels - w) / 2, a.dp(80), (m.widthPixels + w) / 2, a.dp(80) + h)).toBundle().apply { putInt("android.activity.windowingMode", 5) }; runCatching { a.startActivity(view(p).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), b) }.onFailure { a.note("No app here opens this kind of file") } }
            "f_share" -> { val u = ArrayList(ps.filter { File(it).isFile }.map { Files.uri(it) }); if (u.isEmpty()) return a.note("Compress folders first, then send the ZIP"); val i = if (u.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, u[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, u); i.type = if (u.size == 1) Files.mime(p) else "*/*"; i.clipData = ClipData("Files", arrayOf("*/*"), ClipData.Item(u[0])).apply { u.drop(1).forEach { addItem(ClipData.Item(it)) } }; a.startActivity(Intent.createChooser(i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Send")) }
            "f_copy", "f_cut" -> { Clip.paths = ps; Clip.move = k == "f_cut"; sel.clear(); a.reload(); draw() }
            "f_rename" -> a.ask("Rename", "Name", f.name) { n -> Native.run({ Native.ask("harbor.rename", "path" to p, "name" to n) }, a::note) { clear(); a.reload() } }
            "f_batch" -> batch(ps)
            "f_shelf" -> { clear(); a.shelf.add(ps) }
            "f_code" -> runCatching { a.startActivity(Intent(Intent.ACTION_EDIT).setDataAndType(Files.uri(p), "text/plain").setPackage("com.expstudio.atlarilic.forge").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)) }.onFailure { act("f_text", ps) }
            "f_folder" -> go(f.parent ?: a.home)
            "f_star" -> { star(p); clear() }
            "f_zip" -> a.ask("Name of the ZIP", "Name", (if (ps.size == 1) f.nameWithoutExtension else File(dir).name) + ".zip", "Compress") { n -> clear(); a.job("Compressing", "harbor.compress", "paths" to ps, "to" to "${dir.ifEmpty { a.home + "/Download" }}/${n.replace('/', '_')}") }
            "f_peek" -> tell("Inside ${f.name}") { Native.arr("harbor.zip_list", "path" to p).objects().filter { !it.getBoolean("dir") }.joinToString("\n") { it.getString("name") + "  ·  " + size(it.getLong("size")) }.ifEmpty { "It is empty" } }
            "f_unzip" -> { clear(); a.job("Extracting", "harbor.extract", "path" to p, "to" to "${f.parent}/${f.name.substringBefore('.')}") }
            "f_text" -> Native.run({ Native.ask("harbor.read", "path" to p) as String }, a::note) { t -> a.sheet(f.name) { d -> val e = field("Empty file", t, lines = 12); e.typeface = android.graphics.Typeface.MONOSPACE; button("Save") { Native.run({ Native.ask("harbor.write", "path" to p, "text" to e.text.toString()) }, a::note) { d.dismiss(); a.note("Saved"); a.reload() } } } }
            "f_hex" -> tell("Bytes") { Native.ask("harbor.hex", "path" to p) as String }
            "f_hash" -> a.job("Reading ${f.name}", "harbor.hash", "path" to p) { j -> tell("SHA-256") { j.getString("now") } }
            "f_info" -> tell(f.name) { val o = Native.obj("harbor.info", "path" to p); val i = o.getJSONObject("item"); "${i.getString("kind").replaceFirstChar { it.uppercase() }}\n${size(o.getLong("bytes"))} (${"%,d".format(o.getLong("bytes"))} bytes)\n" + (if (i.getBoolean("dir")) "${"%,d".format(o.getLong("files"))} files inside\n" else "") + "Changed ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(i.getLong("time") * 1000))}\nPermissions ${Integer.toOctalString(i.getInt("mode") and 0xfff)}\n$p" }
            "f_path" -> { a.copy(ps.joinToString("\n")); clear() }
            "f_trash" -> { val go = { clear(); a.job("Moving to trash", "harbor.delete", "paths" to ps, "volume" to volume()) }; if (P.b("confirm")) a.confirm("Move ${if (ps.size == 1) f.name else count(ps.size, "item")} to the trash?", "You can undo this for ${count(P.i("trash_days"), "day")}.", "Move to trash", go) else go() }
            "f_shred" -> a.confirm("Delete ${if (ps.size == 1) f.name else count(ps.size, "item")} for good?", "This cannot be undone.", "Delete for good") { clear(); a.job("Deleting", "harbor.delete", "paths" to ps, "volume" to volume(), "forever" to true) }
            else -> error("No code for $k")
        }
    }
    private fun volume(): String = if (dir.isEmpty() || dir.startsWith(a.home)) a.home else Regex("^/storage/[^/]+").find(dir)?.value ?: a.home
    private fun batch(ps: List<String>) = a.sheet("Rename ${count(ps.size, "item")}") { d ->
        text("Use {name} for the old name, {ext} for its ending, {n} or {n3} for a number and {date} for the date.")
        val pat = field("New names", "{name}.{ext}"); val find = field("Find"); val rep = field("Replace with"); val out = text("")
        fun rule() = mapOf("pattern" to pat.text.toString(), "find" to find.text.toString(), "replace" to rep.text.toString(), "start" to 1, "case" to "")
        fun preview() { out.text = runCatching { val r = Native.arr("harbor.batch_preview", "paths" to ps, "pattern" to rule()); List(minOf(4, r.length())) { File(r.getJSONArray(it).getString(0)).name + "  →  " + r.getJSONArray(it).getString(1) }.joinToString("\n") }.getOrElse { it.message ?: "" } }
        for (t in listOf(pat, find, rep)) t.addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(s: android.text.Editable) = preview(); override fun beforeTextChanged(s: CharSequence?, x: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, x: Int, b: Int, c: Int) {} })
        preview(); button("Rename") { Native.run({ Native.ask("harbor.batch_rename", "paths" to ps, "pattern" to rule()) }, a::note) { d.dismiss(); sel.clear(); a.reload() } }
    }
    private fun menu() = a.sheet("Folder") { d -> acts("Folder", { when (it) { "d_folder" -> R.drawable.ic_folder; "d_file" -> R.drawable.ic_file; "d_search" -> R.drawable.ic_search; "d_window" -> R.drawable.ic_window; "d_star" -> R.drawable.ic_star; "d_trash" -> R.drawable.ic_trash; "d_paste" -> R.drawable.ic_copy; else -> R.drawable.ic_check } }, keep = { if (dir.isEmpty()) it in setOf("d_search", "d_window", "d_trash", "d_sizes") else it != "d_paste" || Clip.paths.isNotEmpty() }) { d.dismiss(); folder(it) }; row("Options", icon = R.drawable.ic_sliders) { d.dismiss(); a.startActivity(Intent(a, Options::class.java)) } }
    private fun folder(k: String) { when (k) {
        "d_paste" -> { val c = Clip.paths; val m = Clip.move; Clip.paths = emptyList(); a.put(c, dir, m) }
        "d_folder" -> a.ask("New folder", "Name", ok = "Create") { n -> Native.run({ Native.ask("harbor.mkdir", "path" to "$dir/$n") }, a::note) { a.reload() } }
        "d_file" -> a.ask("New text file", "Name", "Note.txt", "Create") { n -> Native.run({ Native.ask("harbor.touch", "path" to "$dir/${n.replace('/', '_')}") as String }, a::note) { a.reload(); act("f_text", listOf(it)) } }
        "d_sizes" -> { val d = dir.ifEmpty { a.home }; a.note("Counting"); Native.run({ Native.arr("harbor.sizes", "path" to d).objects() }, a::note) { x -> show("Sizes in ${if (d == a.home) "Phone" else File(d).name}", x) } }
        "d_all" -> { sel.addAll(items.map { it.getString("path") }); draw() }
        "d_search" -> search()
        "d_window" -> a.startActivity(Intent(a, Main::class.java).putExtra("dir", dir).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT))
        "d_star" -> star(dir)
        "d_trash" -> Native.run({ Native.arr("harbor.trash", "volume" to volume()).objects() }, a::note) { t -> a.sheet("Trash") { d -> if (t.isEmpty()) text("The trash is empty."); for (b in t) { val i = b.getJSONArray("items").objects(); row(File(i[0].getString("from")).name + if (i.size > 1) " and ${i.size - 1} more" else "", "${size(i.sumOf { it.getLong("size") })}  ·  ${day(b.getLong("when"))}  ·  Tap to put back", R.drawable.ic_undo) { Native.run({ Native.ask("harbor.undo", "volume" to volume(), "id" to b.getString("id")) }, a::note) { d.dismiss(); a.note("Put back"); a.reload() } } }
            if (t.isNotEmpty()) button("Empty the trash", false) { d.dismiss(); a.confirm("Empty the trash?", "${count(t.size, "deletion")} will be gone for good.", "Empty the trash") { Native.run({ (Native.ask("harbor.purge", "volume" to volume(), "days" to 0) as Number).toLong() }, a::note) { a.note("Freed ${size(it)}") } } } } }
        else -> error("No code for $k")
    } }
    private fun search() = a.sheet("Search ${if (dir.isEmpty() || dir == a.home) "the phone" else File(dir).name}") { d ->
        val q = field("Name or words"); var inside = false; var kind = ""; switch("Look inside text files", "", false) { inside = it }
        val kinds = listOf("Any kind", "Image", "Video", "Audio", "Document", "Archive", "App", "Text"); lateinit var b: LinearLayout
        b = button("Any kind", false) { a.choose("Kind of file", kinds) { kind = if (it == 0) "" else kinds[it].lowercase(); (b.getChildAt(0) as TextView).text = kinds[it] } }
        button("Search") { d.dismiss(); a.job("Searching", "harbor.search", "path" to dir.ifEmpty { a.home }, "query" to mapOf("text" to q.text.toString(), "inside" to inside, "kind" to kind, "hidden" to P.b("hidden"), "limit" to 2000)) { j -> show("Found", j.getJSONArray("found").objects()) } }
        q.requestFocus()
    }
}
object Thumbs {
    private val pool = Executors.newFixedThreadPool(3); private val c = object : LruCache<String, Bitmap>(16 shl 20) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    fun show(v: ImageView, p: String, kind: String, px: Int, time: Long) {
        val k = "$p@$time@$px"; v.tag = k; fun set(b: Bitmap) { v.clearColorFilter(); v.scaleType = ImageView.ScaleType.CENTER_CROP; v.setImageBitmap(b); v.clipToOutline = true; v.outlineProvider = object : ViewOutlineProvider() { override fun getOutline(x: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, x.width, x.height, px * .2f) } }
        c.get(k)?.let { return set(it) }; val pm = v.context.packageManager
        pool.execute { val b = runCatching { when (kind) {
            "image" -> { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(p, o); o.inSampleSize = generateSequence(1) { it * 2 }.first { minOf(o.outWidth, o.outHeight) / (it * 2) < px }; o.inJustDecodeBounds = false; ThumbnailUtils.extractThumbnail(BitmapFactory.decodeFile(p, o), px, px) }
            "video" -> @Suppress("DEPRECATION") ThumbnailUtils.createVideoThumbnail(p, 1)?.let { ThumbnailUtils.extractThumbnail(it, px, px) }
            else -> pm.getPackageArchiveInfo(p, 0)?.applicationInfo?.let { i -> i.sourceDir = p; i.publicSourceDir = p; val d = i.loadIcon(pm); Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, px, px); d.draw(android.graphics.Canvas(it)) } } } }.getOrNull() ?: return@execute
            Native.ui.post { c.put(k, b); if (v.tag == k) set(b) } }
    }
}
class Options : Screen() { override fun home() = Page("Files options") { settings(this) } }
