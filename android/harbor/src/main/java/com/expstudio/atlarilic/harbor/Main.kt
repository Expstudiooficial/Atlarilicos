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

/** Runs a Rust job and shows how far it is. */
fun Activity.work(title: String, method: String, vararg a: Pair<String, Any?>, done: (JSONObject) -> Unit) {
    val id = runCatching { Native.ask(method, *a) }.getOrElse { Toast.makeText(this, it.message ?: "It did not work", Toast.LENGTH_LONG).show(); return }
    var ring: Ring? = null; var d: android.app.Dialog? = null; var gone = false; var turns = 0
    fun open() { d = sheet(title) { d -> ring = ring("", "", 0f); button("Stop", false) { Native.ask("harbor.job", "id" to id, "stop" to true) }; button("Hide", false) { d.dismiss() } }.also { it.setOnDismissListener { gone = true } } }
    fun step() { val j = runCatching { Native.obj("harbor.job", "id" to id) }.getOrNull() ?: return; val (n, t) = j.getLong("done") to j.getLong("total")
        if (j.getBoolean("finished")) { if (!gone) d?.dismiss(); val e = j.getJSONArray("errors").strings(); if (e.isNotEmpty() && !isFinishing) sheet("Some things did not work") { e.take(20).forEach { text(it) } }; if (!isFinishing) done(j); return }
        // Quick work needs no window that blinks.
        if (++turns == 5 && !isFinishing) open(); if (!gone) ring?.set(if (t > 0) "${n * 100 / t}%" else size(n), if (t > 0) "${size(n)} of ${size(t)}" else "", if (t > 0) n.toFloat() / t else 0f); Native.ui.postDelayed(::step, if (turns < 5) 60L else 120L) }
    step()
}

/** Another app asked for a file: the same explorer, but a tap gives the file to that app. */
class Pick : Main() { override val picking = true }
open class Main : Activity() {
    open val picking = false; lateinit var shelf: Shelf; val home: String = Environment.getExternalStorageDirectory().path
    private lateinit var base: FrameLayout; private lateinit var root: LinearLayout; private var strip: LinearLayout? = null; private var side: Side? = null; private var preview: Preview? = null; private var drawer: View? = null; private var snack: View? = null
    private val tabs = ArrayList<Tab>(); private var tab = 0; private val panes = ArrayList<Pane>(); private var at = 0; private var asked = false; private var shown = false
    fun pane() = panes.getOrNull(at); fun other(p: Pane) = panes.firstOrNull { it !== p }?.dir; fun places() = tabs.flatMap { it.places }.map { it.dir }.filter { it.isNotEmpty() }.distinct()
    private val width get() = resources.configuration.screenWidthDp
    /** Wide enough for the list of places to stay open. */
    val wide get() = width >= 700
    /** How wide one pane is, in dp. */
    var room = 400; private set
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); P.init(this); Pearl.load(this); Pearl.window(this)
        base = FrameLayout(this); root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; base.addView(root, -1, -1); setContentView(base)
        base.setOnApplyWindowInsetsListener { _, i -> if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout()).let { base.setPadding(it.left, it.top, it.right, it.bottom) } else @Suppress("DEPRECATION") base.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom); i }
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { back() }
        asked = canFiles(this); start(b?.getString("tabs") ?: P.data("tabs").takeIf { P.b("remember") && !picking && intent.getStringExtra("dir") == null }, b?.getInt("tab") ?: P.data("tab")?.toIntOrNull() ?: 0); layout()
        if (asked) Native.run({ Native.ask("harbor.purge", "volume" to home, "days" to P.i("trash_days")) }) {}
        receive(intent)
    }
    private fun start(saved: String?, now: Int) {
        runCatching { val a = org.json.JSONArray(saved ?: return@runCatching); for (i in 0 until minOf(a.length(), 20)) tabs += Tab(a.getJSONArray(i).strings().map { d -> if (File(d).isDirectory) d else "" }) }
        if (tabs.isEmpty()) tabs += Tab(listOf(real(intent.getStringExtra("dir") ?: ""), home)); tab = now.coerceIn(tabs.indices)
    }
    private fun kept() = org.json.JSONArray(tabs.map { t -> org.json.JSONArray(t.places.map { it.dir }) }).toString()
    override fun onResume() { super.onResume(); shown = true; Tilt.start(this); if (asked != canFiles(this)) { asked = canFiles(this); layout() } else { reload(); if (::shelf.isInitialized) shelf.draw() } }
    override fun onPause() { super.onPause(); shown = false; Tilt.stop(this); panes.forEach { it.rest() }; if (!isChangingConfigurations) Sound.stop() }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putString("tabs", kept()); o.putInt("tab", tab) }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); layout() }
    /** The phone's storage has several names. One is enough. */
    fun real(p: String): String { for (o in listOf("/sdcard", "/mnt/sdcard", "/storage/self/primary")) if (p == o || p.startsWith("$o/")) return home + p.removePrefix(o); return p }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); i.getStringExtra("dir")?.let(::real)?.let { if (panes.firstOrNull()?.dir != it) open(it) }; receive(i) }
    fun layout() {
        root.removeAllViews(); panes.forEach { it.rest() }; panes.clear(); strip = null; side = null; preview = null; close(); at = 0
        if (!canFiles(this)) { root.addView(ScrollView(this).apply { addView(Col(this@Main).apply { needFiles(this@Main, "Files needs access to your storage to show and move them. Nothing leaves the phone.") }) }, -1, -1); return }
        shelf = Shelf(this); val line = { View(this).apply { setBackgroundColor(Pearl.look.line) } }; val left = wide && P.b("side_on"); val right = !picking && width >= 1000 && P.b("look_on"); var free = width - (if (left) 236 else 0) - (if (right) 290 else 0)
        val two = !picking && (P.s("panes") == "two" || P.s("panes") == "auto" && width >= 600 && free >= 900); if (two) free /= 2; room = free
        if (wide || tabs.size > 1) { strip = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(6), dp(8), dp(2)) }; root.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(strip) }, -1, -2) }
        val row = LinearLayout(this); root.addView(row, LinearLayout.LayoutParams(-1, 0, 1f)); if (!picking) root.addView(shelf, -1, -2); side = if (left) Side(this).also { row.addView(it, dp(232), -1); row.addView(line(), dp(1), -1) } else null
        for (n in 0..if (two) 1 else 0) { if (n > 0) row.addView(line(), dp(1), -1); val p = Pane(this, tabs[tab].places[n]); panes.add(p); row.addView(p, LinearLayout.LayoutParams(0, -1, 1f)) }
        if (right) preview = Preview(this).also { row.addView(line(), dp(1), -1); row.addView(it, dp(288), -1) }
        panes.forEach { it.draw(); it.load() }; at = 0; bar(); side?.draw(); base.requestApplyInsets()
    }
    // --- tabs ---
    private fun title(d: String) = when (d) { "" -> "Start"; home -> "Phone storage"; else -> File(d).name.ifEmpty { "/" } }
    private fun bar() { val s = strip ?: return; val l = Pearl.look; s.removeAllViews()
        for ((n, t) in tabs.withIndex()) { val on = n == tab; val d = t.places[0].dir; val name = title(d)
            s.addView(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = pearl(if (on) l.raised else l.ground, 14, on); setPadding(dp(12), 0, dp(2), 0); addView(iconView(if (d.isEmpty()) R.drawable.ic_window else R.drawable.ic_folder, l.accent), dp(17), dp(17)); addView(label(name, 14f, if (on) l.ink else l.muted, on).apply { isSingleLine = true; maxWidth = dp(150); ellipsize = android.text.TextUtils.TruncateAt.MIDDLE; setPadding(dp(8), 0, dp(4), 0) })
                addView(iconButton(R.drawable.ic_close, "Close the tab $name") { shut(n) }.apply { setPadding(dp(8), dp(8), dp(8), dp(8)); scaleType = ImageView.ScaleType.CENTER_INSIDE }, dp(32), dp(32)); contentDescription = "Tab $name"; setOnClickListener { to(n) }
                setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN && e.buttonState and MotionEvent.BUTTON_TERTIARY != 0) { shut(n); true } else false }; setOnLongClickListener { pop(it, listOf(Line("Open it twice", R.drawable.ic_copy) { open(d) }, Line("Close the other tabs", R.drawable.ic_close, on = tabs.size > 1) { val k = tabs[n]; tabs.clear(); tabs += k; tab = 0; layout(); keep() })); true }
                setOnDragListener { _, e -> if (e.action == DragEvent.ACTION_DRAG_ENTERED && n != tab) postDelayed({ if (isAttachedToWindow && n != tab && n < tabs.size) to(n) }, 700); drop(e, d) } }, LinearLayout.LayoutParams(-2, dp(38)).apply { marginEnd = dp(4) }) }
        s.addView(iconButton(R.drawable.ic_plus, "New tab") { open("") }, dp(40), dp(40)); s.post { (s.parent as? HorizontalScrollView)?.let { h -> s.getChildAt(tab)?.let { c -> if (c.right > h.scrollX + h.width || c.left < h.scrollX) h.smoothScrollTo(c.left - dp(40), 0) } } } }
    private fun keep() { if (P.b("remember") && !picking) { P.save("tabs", kept()); P.save("tab", "$tab") } }
    private fun to(n: Int) { if (n == tab) return; tab = n; layout(); keep() }
    fun turn(by: Int) = to((tab + by + tabs.size) % tabs.size); fun jump(n: Int) { if (n in tabs.indices) to(n) }
    fun open(d: String) { if (tabs.size >= 20) return note("That is a lot of tabs. Close some first."); tabs.add(tab + 1, Tab(listOf(d, home))); tab++; layout(); keep() }
    fun shut(n: Int = tab) { if (tabs.size == 1) return finish(); tabs.removeAt(n); if (n < tab || tab >= tabs.size) tab--; layout(); keep() }
    /** A pane went somewhere else. */
    fun moved() { bar(); side?.draw(); keep() }
    fun chosen(ps: List<String>, dir: String) { preview?.show(ps, dir) }
    fun touch(p: Pane) { val n = panes.indexOf(p).coerceAtLeast(0); if (n != at) { at = n; side?.draw() } }
    fun reload() { side?.fresh(); panes.forEach { it.load() } }

    // --- the list of places on narrow screens ---
    fun places(v: View) { close(); val s = Side(this) { close() }.apply { background = pearl(Pearl.look.ground, 24); isClickable = true }; val f = FrameLayout(this).apply { setBackgroundColor(0x55000000); setOnClickListener { close() }; contentDescription = "Close the list of places"; addView(s, FrameLayout.LayoutParams(minOf(dp(300), base.width - dp(56)), -1)) }; drawer = f; base.addView(f, -1, -1)
        if (Pearl.look.motion > 0) { s.translationX = -dpf(300); s.animate().translationX(0f).setDuration(Pearl.ms(200)).start() } }
    private fun close(): Boolean { val d = drawer ?: return false; drawer = null; base.removeView(d); return true }
    /** Says what was done, with a way back for a few seconds. */
    fun did(t: String) { snack?.let(base::removeView); val l = Pearl.look; val v = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = pearl(l.ink, 18, false); setPadding(dp(18), dp(4), dp(8), dp(4)); minimumHeight = dp(48); addView(label(t, 14.5f, l.ground).apply { maxLines = 2; maxWidth = base.width - dp(150) }); if (Undo.last != null) addView(label("Undo", 15f, l.ground, true).apply { setPadding(dp(16), dp(12), dp(12), dp(12)); setOnClickListener { snack?.let(base::removeView); snack = null; Undo.back(this@Main) } }) }
        snack = v; base.addView(v, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(112) }); v.postDelayed({ if (snack === v) { base.removeView(v); snack = null } }, 6000) }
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
    @Deprecated("Deprecated in Java") override fun onBackPressed() = back()
    private fun back() { if (close()) return; val p = pane() ?: return finish(); if (!p.back()) finish() }
    fun note(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
    /** Keys first go to a field if someone is typing, then to the folder. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean { if (e.action == KeyEvent.ACTION_DOWN && currentFocus !is EditText && pane()?.key(e) == true) return true; if (e.action == KeyEvent.ACTION_DOWN && e.keyCode == KeyEvent.KEYCODE_ESCAPE && currentFocus is EditText) { pane()?.calm(); return true }; return super.dispatchKeyEvent(e) }

    fun stars() = P.data("stars")?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()
    fun star(p: String) { val s = stars(); P.save("stars", (if (p in s) s - p else s + p).joinToString("\n")); side?.draw(); panes.forEach { it.draw() } }
    fun cards() = File("/storage").listFiles()?.filter { it.name.contains('-') && it.canRead() }.orEmpty()
    /** The top of the storage a path is on. The trash has to be on the same one. */
    fun volume(p: String): String = if (p.isEmpty() || p.startsWith(home)) home else Regex("^/storage/[^/]+").find(p)?.value ?: home

    fun job(title: String, method: String, vararg a: Pair<String, Any?>, done: (JSONObject) -> Unit = { reload() }) = work(title, method, *a, done = done)
    fun put(paths: List<String>, to: String, move: Boolean) {
        val inside = paths.filter { to == it || to.startsWith("$it/") }; if (inside.isNotEmpty()) return note("A folder cannot go inside itself")
        val taken = paths.any { File(it).parent != to && File(to, File(it).name).exists() }; val what = count(paths.size, "item")
        fun go(c: String) = job(if (move) "Moving $what" else "Copying $what", "harbor.transfer", "paths" to paths, "to" to to, "move" to move, "clash" to c) { j -> val m = j.getJSONArray("moved"); if (m.length() > 0) { Undo.add(Undo.Step(if (move) "moving ${count(m.length(), "item")}" else "copying ${count(m.length(), "item")}", m, !move)); did("${if (move) "Moved" else "Copied"} ${count(m.length(), "item")} to ${title(to)}") }; reload() }
        if (taken && P.s("clash") == "ask") sheet("Some names are already taken") { d -> for ((k, t) in listOf("rename" to "Keep both", "replace" to "Replace the old ones", "skip" to "Skip these")) button(t, k == "rename") { d.dismiss(); go(k) } } else go(if (P.s("clash") == "ask") "rename" else P.s("clash"))
    }
    /** Drag and drop works inside a window, between two windows, and with other apps. */
    fun drop(e: DragEvent, to: String): Boolean {
        if (e.action != DragEvent.ACTION_DROP) return !picking; if (to.isEmpty()) { val own = e.localState as? Drag; if (own != null) shelf.add(own.paths) else take(e, "$home/Download/Shelf") { shelf.add(it) }; return true }
        val own = e.localState as? Drag ?: return take(e, to); if (own.from == to || to in own.paths || own.paths.all { File(it).parent == to }) return true
        panes.forEach { it.clear() }; put(own.paths, to, P.b("drag_move")); if (own.from == "shelf") { Shelf.save(Shelf.all() - own.paths.toSet()); shelf.draw() }; return true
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
