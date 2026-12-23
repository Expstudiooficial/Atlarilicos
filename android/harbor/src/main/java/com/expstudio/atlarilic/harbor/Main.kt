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

private val ICON = mapOf("image" to R.drawable.ic_image, "video" to R.drawable.ic_video, "audio" to R.drawable.ic_audio, "archive" to R.drawable.ic_archive, "app" to R.drawable.ic_app, "code" to R.drawable.ic_code, "folder" to R.drawable.ic_folder)

class Main : Activity() {
    private lateinit var root: LinearLayout; private val panes = ArrayList<Pane>(); private var at = 0
    val home: String = Environment.getExternalStorageDirectory().path
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); P.init(this); Pearl.load(this); Pearl.window(this)
        root = LinearLayout(this); setContentView(root)
        root.setOnApplyWindowInsetsListener { _, i -> if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout()).let { root.setPadding(it.left, it.top, it.right, it.bottom) } else @Suppress("DEPRECATION") root.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom); i }
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { back() }
        layout(b?.getStringArrayList("dirs"))
        if (canFiles(this)) Native.run({ Native.ask("harbor.purge", "volume" to home, "days" to P.i("trash_days")) }) {}
        receive(intent)
    }
    private var asked = false
    override fun onResume() { super.onResume(); Tilt.start(this); if (asked != canFiles(this)) { asked = canFiles(this); layout(null) } else panes.forEach { it.load() } }
    override fun onPause() { super.onPause(); Tilt.stop(this) }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putStringArrayList("dirs", ArrayList(panes.map { it.dir })) }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); layout(panes.map { it.dir }) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); receive(i) }
    fun layout(dirs: List<String>?) {
        root.removeAllViews(); panes.clear()
        if (!canFiles(this)) { root.addView(ScrollView(this).apply { addView(Col(this@Main).apply { needFiles(this@Main, "Harbor needs access to your files to show and move them. Nothing leaves the phone.") }) }, -1, -1); return }
        val two = P.s("panes") == "two" || P.s("panes") == "auto" && resources.configuration.screenWidthDp >= 600
        val start = intent.getStringExtra("dir") ?: P.data("dir")?.takeIf { P.b("remember") && File(it).isDirectory } ?: home
        for (n in 0..if (two) 1 else 0) { val p = Pane(this, n, dirs?.getOrNull(n) ?: if (n == 0) start else home); panes.add(p); root.addView(p, LinearLayout.LayoutParams(0, -1, 1f)); p.load() }
        root.requestApplyInsets()
    }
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
    fun bring(uris: List<Uri>, to: String) = Native.run({ var n = 0; for (u in uris) { val name = contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: u.lastPathSegment ?: "file"
        var f = File(to, name.substringAfterLast('/').ifEmpty { "file" }); var k = 1; while (f.exists()) f = File(to, "${name.substringBeforeLast('.')} (${k++})" + name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }); contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { i.copyTo(it, 1 shl 18) } }; n++ }; n }, { note("That could not be saved: $it"); reload() }) { note("Saved ${count(it, "file")}"); reload() }
    private fun receive(i: Intent) {
        @Suppress("DEPRECATION") val u = when (i.action) { Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)); Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) ?: emptyList(); else -> return }
        i.action = Intent.ACTION_MAIN; val p = panes.firstOrNull() ?: return; if (u.isNotEmpty()) confirm("Save ${count(u.size, "file")} here?", p.dir, "Save") { bring(u, p.dir) }
    }
}

/** One folder on screen. Two of them sit side by side on wide screens. */
class Pane(private val a: Main, private val n: Int, var dir: String) : LinearLayout(a) {
    private val l = Pearl.look; private val list = ListView(a); private val head = LinearLayout(a); private val foot = LinearLayout(a); private var items: List<JSONObject> = emptyList(); private val sel = LinkedHashSet<String>(); private var found = false; private var gen = 0; private var ready = false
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
    fun go(d: String) { sel.clear(); found = false; ready = false; items = emptyList(); dir = d; draw(); if (n == 0) P.save("dir", d); load(); list.setSelection(0) }
    fun back(): Boolean { if (sel.isNotEmpty()) { sel.clear(); draw(); return true }; if (found) { found = false; load(); return true }; if (dir == a.home || dir == "/") return false; go(File(dir).parent ?: "/"); return true }
    fun load() {
        if (found) return; if (head.childCount == 0) draw(); val g = ++gen; val v = mapOf("sort" to P.s("sort"), "desc" to P.b("desc"), "hidden" to P.b("hidden"), "mixed" to P.b("mixed")); val d = dir
        Native.run({ Native.arr("harbor.list", "path" to d, "view" to v).objects() }, { if (g == gen) { ready = true; items = emptyList(); draw(); a.note(it) } }) { if (g == gen) { ready = true; items = it; sel.retainAll(it.map { x -> x.getString("path") }.toSet()); draw() } }
    }
    private fun draw() {
        head.removeAllViews(); a.touch(this)
        val bar = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(a.dp(4), a.dp(10), 0, a.dp(2)) }
        if (dir != a.home || found || sel.isNotEmpty()) bar.addView(a.iconButton(if (sel.isEmpty()) R.drawable.ic_back else R.drawable.ic_close, if (sel.isEmpty()) "Back" else "Clear the selection") { back() }, a.dp(44), a.dp(44))
        val title = when { sel.isNotEmpty() -> "${sel.size} selected"; found -> "Found ${items.size}"; dir == a.home -> "Harbor"; else -> File(dir).name.ifEmpty { "/" } }
        bar.addView(a.label(title, 24f, l.ink, true).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }, LayoutParams(0, -2, 1f))
        if (sel.isEmpty()) { bar.addView(a.iconButton(R.drawable.ic_search, "Search") { search() }, a.dp(44), a.dp(44)); bar.addView(a.iconButton(R.drawable.ic_more, "Folder menu") { menu() }, a.dp(44), a.dp(44)) }
        head.addView(bar)
        if (!found && sel.isEmpty()) {
            val path = LinearLayout(a); val scroll = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(path) }
            fun chip(t: String, to: String) = path.addView(a.label(t, 14f, if (to == dir) l.ink else l.muted).apply { background = a.pearl(if (to == dir) l.raised else l.ground, 18, to == dir); setPadding(a.dp(13), a.dp(8), a.dp(13), a.dp(8)); setOnClickListener { go(to) }; setOnDragListener { _, e -> drop(e, to) } })
            chip("Phone", a.home); if (dir.startsWith(a.home + "/")) { var p = a.home; dir.removePrefix(a.home + "/").split('/').forEach { p += "/$it"; chip(it, p) } } else if (dir != a.home) chip(dir, dir)
            if (dir == a.home) { File("/storage").listFiles()?.filter { it.name.contains('-') && it.canRead() }?.forEach { chip("Card ${it.name}", it.path) }; stars().filter { File(it).exists() }.forEach { chip("★ ${File(it).name}", it) } }
            head.addView(scroll, LayoutParams(-1, -2).apply { bottomMargin = a.dp(6) }); scroll.post { scroll.fullScroll(FOCUS_RIGHT) }
        }
        if (items.isEmpty()) head.addView(a.label(if (!ready) "Opening…" else if (found) "Nothing matches." else "This folder is empty. Drop files here or use the menu to add some.", 15f, l.muted).apply { setPadding(a.dp(8), a.dp(24), a.dp(8), 0) })
        foot.removeAllViews()
        if (sel.isNotEmpty()) { fun b(i: Int, t: String, k: String) = foot.addView(a.iconButton(i, t) { act(k, sel.toList()) }, LayoutParams(0, a.dp(56), 1f))
            b(R.drawable.ic_copy, "Copy", "f_copy"); b(R.drawable.ic_cut, "Move", "f_cut"); b(R.drawable.ic_share, "Send", "f_share"); b(R.drawable.ic_trash, "Move to trash", "f_trash"); foot.addView(a.iconButton(R.drawable.ic_more, "More") { sheet(sel.toList()) }, LayoutParams(0, a.dp(56), 1f)) }
        else if (Clip.paths.isNotEmpty()) { foot.addView(a.label("${if (Clip.move) "Move" else "Copy"} ${count(Clip.paths.size, "item")} here", 15f, l.onAccent, true).apply { gravity = Gravity.CENTER; background = a.pearl(l.accent, 27); setOnClickListener { folder("d_paste") } }, LayoutParams(0, a.dp(54), 1f)); foot.addView(a.iconButton(R.drawable.ic_close, "Cancel") { Clip.paths = emptyList(); a.reload() }, a.dp(54), a.dp(54)) }
        ad.notifyDataSetChanged()
    }
    private fun icon(o: JSONObject, px: Int) = ImageView(a).apply { val k = o.getString("kind"); setImageResource(ICON[k] ?: R.drawable.ic_file); setColorFilter(if (o.getBoolean("dir")) l.accent else l.muted); scaleType = ImageView.ScaleType.CENTER_INSIDE; if (P.b("thumbs") && (k == "image" || k == "video" || k == "app")) Thumbs.show(this, o.getString("path"), k, px, o.getLong("time")) }
    private fun sub(o: JSONObject) = if (o.getBoolean("dir")) day(o.getLong("time")) else size(o.getLong("size")) + "  ·  " + day(o.getLong("time"))
    private fun wire(v: View, o: JSONObject) {
        val p = o.getString("path"); v.background = a.pearl(if (p in sel) l.soft else l.surface); if (Build.VERSION.SDK_INT >= 30) v.stateDescription = if (p in sel) "Selected" else null
        v.setOnClickListener { Pearl.tick(it); a.touch(this); if (sel.isNotEmpty()) flip(p) else if (o.getBoolean("dir")) go(p) else act("f_open", listOf(p)) }
        v.setOnLongClickListener { Pearl.tick(it, true); if (sel.isEmpty() || p !in sel) flip(p); lift(it); true }
        if (o.getBoolean("dir")) v.setOnDragListener { x, e -> if (e.action == DragEvent.ACTION_DRAG_ENTERED) x.background = a.pearl(l.soft) else if (e.action == DragEvent.ACTION_DRAG_EXITED) x.background = a.pearl(l.surface); drop(e, p) }
    }
    private fun flip(p: String) { if (!sel.remove(p)) sel.add(p); draw() }
    private fun row(o: JSONObject): View = FrameLayout(a).apply { setPadding(0, a.dp(3), 0, a.dp(3)); addView(LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(a.dp(12), a.dp(8), a.dp(14), a.dp(8)); minimumHeight = a.dp(58); addView(icon(o, a.dp(38)), a.dp(38), a.dp(38)); addView(LinearLayout(a).apply { orientation = VERTICAL; setPadding(a.dp(14), 0, 0, 0); addView(a.label(o.getString("name"), 16f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }); if (P.b("details")) addView(a.label(sub(o), 13f, l.muted)) }, LayoutParams(0, -2, 1f)); wire(this, o) }) }
    private fun tile(o: JSONObject): View = LinearLayout(a).apply { orientation = VERTICAL; gravity = Gravity.CENTER; setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(8)); addView(icon(o, a.dp(60)), a.dp(60), a.dp(60)); addView(a.label(o.getString("name"), 13f).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }); wire(this, o) }

    // Drag and drop works inside a window, between two windows, and with other apps.
    private fun lift(v: View) {
        val ps = sel.toList(); val files = ps.filter { File(it).isFile }.take(200); val clip = if (files.isEmpty()) ClipData.newPlainText("", ps.joinToString("\n")) else ClipData(ClipDescription("Files", files.map { Files.mime(it) }.distinct().toTypedArray()), ClipData.Item(Files.uri(files[0]))).apply { files.drop(1).forEach { addItem(ClipData.Item(Files.uri(it))) } }
        clip.description.extras = PersistableBundle().apply { putStringArray("harbor", ps.toTypedArray()); putString("from", dir) }
        v.startDragAndDrop(clip, object : View.DragShadowBuilder() { val t = a.label(if (ps.size == 1) File(ps[0]).name else count(ps.size, "item"), 15f, l.onAccent, true).apply { background = a.pearl(l.accent, 22, false); setPadding(a.dp(18), a.dp(12), a.dp(18), a.dp(12)); maxWidth = a.dp(240); measure(0, 0); layout(0, 0, measuredWidth, measuredHeight) }
            override fun onProvideShadowMetrics(s: android.graphics.Point, t2: android.graphics.Point) { s.set(t.measuredWidth, t.measuredHeight); t2.set(t.measuredWidth / 2, t.measuredHeight + a.dp(18)) }; override fun onDrawShadow(c: android.graphics.Canvas) = t.draw(c) }, Drag(ps, dir), View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ)
    }
    private fun drop(e: DragEvent, to: String): Boolean {
        if (e.action != DragEvent.ACTION_DROP) return true
        val own = e.localState as? Drag
        if (own != null) { if (own.from == to || to in own.paths) return true; sel.clear(); a.put(own.paths, to, P.b("drag_move")); return true }
        val x = e.clipData ?: return false
        // Another Harbor window: its paths are only trusted because both windows run as the same app with the same rights.
        val uris = (0 until x.itemCount).mapNotNull { x.getItemAt(it).uri }
        val paths = uris.filter { it.authority == "com.expstudio.atlarilic.harbor.files" }.mapNotNull { it.path }
        if (paths.isNotEmpty() && paths.size == uris.size) { if (File(paths[0]).parent != to) a.put(paths, to, P.b("drag_move")); return true }
        val text = if (uris.isEmpty()) (0 until x.itemCount).mapNotNull { x.getItemAt(it).text }.joinToString("\n") else ""
        if (text.isNotEmpty()) { Native.run({ val f = Native.ask("harbor.touch", "path" to "$to/Dropped text.txt") as String; Native.ask("harbor.write", "path" to f, "text" to text) }, a::note) { a.reload() }; return true }
        if (uris.isEmpty()) return false
        a.requestDragAndDropPermissions(e); a.bring(uris, to); return true
    }

    private fun stars() = P.data("stars")?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()
    private fun star(p: String) { val s = stars(); P.save("stars", (if (p in s) s - p else s + p).joinToString("\n")); draw() }
    private fun sheet(ps: List<String>) = a.sheet(if (ps.size == 1) File(ps[0]).name else count(ps.size, "item")) { d ->
        val one = ps.size == 1; val file = one && File(ps[0]).isFile; val zip = file && ps[0].lowercase().let { it.endsWith(".zip") || it.endsWith(".tar") || it.endsWith(".gz") || it.endsWith(".tgz") || it.endsWith(".apk") }
        acts("File", keep = { k -> when (k) { "f_open", "f_with", "f_float", "f_text", "f_hex", "f_hash" -> file; "f_peek" -> zip && !ps[0].endsWith("gz") && !ps[0].endsWith("tar"); "f_unzip" -> zip; "f_batch" -> !one; "f_rename", "f_info", "f_star" -> one; else -> true } }) { d.dismiss(); act(it, ps) }
    }
    private fun view(p: String) = Intent(Intent.ACTION_VIEW).setDataAndType(Files.uri(p), Files.mime(p)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    private fun tell(title: String, f: () -> String) = Native.run(f, a::note) { t -> a.sheet(title) { put(a.label(t, 14f).apply { setTextIsSelectable(true); if (title == "Bytes") typeface = android.graphics.Typeface.MONOSPACE; background = a.pearl(l.raised); setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(14)) }) } }
    private fun act(k: String, ps: List<String>) {
        val p = ps[0]; val f = File(p); fun clear() { sel.clear(); draw() }
        when (k) {
            "f_open" -> if (f.extension.lowercase() in setOf("zip", "tar", "tgz")) sheet(ps) else runCatching { a.startActivity(view(p)) }.onFailure { val t = runCatching { Native.ask("harbor.read", "path" to p) }.isSuccess; if (t) act("f_text", ps) else a.note("No app here opens this kind of file") }
            "f_with" -> a.startActivity(Intent.createChooser(view(p), "Open with"))
            "f_float" -> { val m = resources.displayMetrics; val w = m.widthPixels * 9 / 10; val h = m.heightPixels * 6 / 10; val b = android.app.ActivityOptions.makeBasic().setLaunchBounds(android.graphics.Rect((m.widthPixels - w) / 2, a.dp(80), (m.widthPixels + w) / 2, a.dp(80) + h)).toBundle().apply { putInt("android.activity.windowingMode", 5) }; runCatching { a.startActivity(view(p).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), b) }.onFailure { a.note("No app here opens this kind of file") } }
            "f_share" -> { val u = ArrayList(ps.filter { File(it).isFile }.map { Files.uri(it) }); if (u.isEmpty()) return a.note("Compress folders first, then send the ZIP"); val i = if (u.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, u[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, u); i.type = if (u.size == 1) Files.mime(p) else "*/*"; i.clipData = ClipData("Files", arrayOf("*/*"), ClipData.Item(u[0])).apply { u.drop(1).forEach { addItem(ClipData.Item(it)) } }; a.startActivity(Intent.createChooser(i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Send")) }
            "f_copy", "f_cut" -> { Clip.paths = ps; Clip.move = k == "f_cut"; sel.clear(); a.reload(); draw() }
            "f_rename" -> a.ask("Rename", "Name", f.name) { n -> Native.run({ Native.ask("harbor.rename", "path" to p, "name" to n) }, a::note) { clear(); a.reload() } }
            "f_batch" -> batch(ps)
            "f_star" -> { star(p); clear() }
            "f_zip" -> a.ask("Name of the ZIP", "Name", (if (ps.size == 1) f.nameWithoutExtension else File(dir).name) + ".zip", "Compress") { n -> clear(); a.job("Compressing", "harbor.compress", "paths" to ps, "to" to "$dir/${n.replace('/', '_')}") }
            "f_peek" -> tell("Inside ${f.name}") { Native.arr("harbor.zip_list", "path" to p).objects().filter { !it.getBoolean("dir") }.joinToString("\n") { it.getString("name") + "  ·  " + size(it.getLong("size")) }.ifEmpty { "It is empty" } }
            "f_unzip" -> { clear(); a.job("Extracting", "harbor.extract", "path" to p, "to" to "$dir/${f.name.substringBefore('.')}") }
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
    private fun volume(): String = if (dir.startsWith(a.home)) a.home else Regex("^/storage/[^/]+").find(dir)?.value ?: a.home
    private fun batch(ps: List<String>) = a.sheet("Rename ${count(ps.size, "item")}") { d ->
        text("Use {name} for the old name, {ext} for its ending, {n} or {n3} for a number and {date} for the date.")
        val pat = field("New names", "{name}.{ext}"); val find = field("Find"); val rep = field("Replace with"); val out = text("")
        fun rule() = mapOf("pattern" to pat.text.toString(), "find" to find.text.toString(), "replace" to rep.text.toString(), "start" to 1, "case" to "")
        fun preview() { out.text = runCatching { val r = Native.arr("harbor.batch_preview", "paths" to ps, "pattern" to rule()); List(minOf(4, r.length())) { File(r.getJSONArray(it).getString(0)).name + "  →  " + r.getJSONArray(it).getString(1) }.joinToString("\n") }.getOrElse { it.message ?: "" } }
        for (t in listOf(pat, find, rep)) t.addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(s: android.text.Editable) = preview(); override fun beforeTextChanged(s: CharSequence?, x: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, x: Int, b: Int, c: Int) {} })
        preview(); button("Rename") { Native.run({ Native.ask("harbor.batch_rename", "paths" to ps, "pattern" to rule()) }, a::note) { d.dismiss(); sel.clear(); a.reload() } }
    }
    private fun menu() = a.sheet("Folder") { d -> acts("Folder", { when (it) { "d_folder" -> R.drawable.ic_folder; "d_file" -> R.drawable.ic_file; "d_search" -> R.drawable.ic_search; "d_window" -> R.drawable.ic_window; "d_star" -> R.drawable.ic_star; "d_trash" -> R.drawable.ic_trash; "d_paste" -> R.drawable.ic_copy; else -> R.drawable.ic_check } }, keep = { it != "d_paste" || Clip.paths.isNotEmpty() }) { d.dismiss(); folder(it) }; row("Options", icon = R.drawable.ic_sliders) { d.dismiss(); a.startActivity(Intent(a, Options::class.java)) } }
    private fun folder(k: String) { when (k) {
        "d_paste" -> { val c = Clip.paths; val m = Clip.move; Clip.paths = emptyList(); a.put(c, dir, m) }
        "d_folder" -> a.ask("New folder", "Name", ok = "Create") { n -> Native.run({ Native.ask("harbor.mkdir", "path" to "$dir/$n") }, a::note) { a.reload() } }
        "d_file" -> a.ask("New text file", "Name", "Note.txt", "Create") { n -> Native.run({ Native.ask("harbor.touch", "path" to "$dir/${n.replace('/', '_')}") as String }, a::note) { a.reload(); act("f_text", listOf(it)) } }
        "d_all" -> { sel.addAll(items.map { it.getString("path") }); draw() }
        "d_search" -> search()
        "d_window" -> a.startActivity(Intent(a, Main::class.java).putExtra("dir", dir).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT))
        "d_star" -> star(dir)
        "d_trash" -> Native.run({ Native.arr("harbor.trash", "volume" to volume()).objects() }, a::note) { t -> a.sheet("Trash") { d -> if (t.isEmpty()) text("The trash is empty."); for (b in t) { val i = b.getJSONArray("items").objects(); row(File(i[0].getString("from")).name + if (i.size > 1) " and ${i.size - 1} more" else "", "${size(i.sumOf { it.getLong("size") })}  ·  ${day(b.getLong("when"))}  ·  Tap to put back", R.drawable.ic_undo) { Native.run({ Native.ask("harbor.undo", "volume" to volume(), "id" to b.getString("id")) }, a::note) { d.dismiss(); a.note("Put back"); a.reload() } } }
            if (t.isNotEmpty()) button("Empty the trash", false) { d.dismiss(); a.confirm("Empty the trash?", "${count(t.size, "deletion")} will be gone for good.", "Empty the trash") { Native.run({ (Native.ask("harbor.purge", "volume" to volume(), "days" to 0) as Number).toLong() }, a::note) { a.note("Freed ${size(it)}") } } } } }
        else -> error("No code for $k")
    } }
    private fun search() = a.sheet("Search ${if (dir == a.home) "the phone" else File(dir).name}") { d ->
        val q = field("Name or words"); var inside = false; var kind = ""; switch("Look inside text files", "", false) { inside = it }
        val kinds = listOf("Any kind", "Image", "Video", "Audio", "Document", "Archive", "App", "Text"); lateinit var b: LinearLayout
        b = button("Any kind", false) { a.choose("Kind of file", kinds) { kind = if (it == 0) "" else kinds[it].lowercase(); (b.getChildAt(0) as TextView).text = kinds[it] } }
        button("Search") { d.dismiss(); a.job("Searching", "harbor.search", "path" to dir, "query" to mapOf("text" to q.text.toString(), "inside" to inside, "kind" to kind, "hidden" to P.b("hidden"), "limit" to 2000)) { j -> items = j.getJSONArray("found").objects(); found = true; sel.clear(); draw() } }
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
class Options : Screen() { override fun home() = Page("Harbor options") { settings(this) } }
