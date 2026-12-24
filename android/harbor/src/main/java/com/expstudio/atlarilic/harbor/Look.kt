package com.expstudio.atlarilic.harbor

import android.app.Activity
import android.content.Intent
import android.graphics.*
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.View
import android.widget.*
import com.expstudio.atlarilic.kit.*
import java.io.File
import java.text.DateFormat
import java.util.Date

private fun kindOf(p: String) = if (File(p).isDirectory) "folder" else Native.obj("harbor.info", "path" to p).getJSONObject("item").getString("kind")
private fun clock(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

/** Everything worth knowing about a file or folder, in lines of two. */
fun facts(a: Activity, p: String): List<Pair<String, String>> {
    val o = Native.obj("harbor.info", "path" to p); val i = o.getJSONObject("item"); val out = ArrayList<Pair<String, String>>(); val f = File(p); val bytes = o.getLong("bytes")
    out += "Type" to type(i); out += "Size" to "${size(bytes)} (${"%,d".format(bytes)} bytes)"; if (i.dir) out += "Inside" to count(o.getLong("files").toInt(), "file"); out += "Place" to (f.parent ?: "/"); out += "Changed" to DateFormat.getDateTimeInstance().format(Date(i.time * 1000))
    val m = i.getInt("mode"); out += "Rights" to (8 downTo 0).joinToString("") { b -> if (m shr b and 1 == 1) "rwx"[(8 - b) % 3].toString() else "-" } + " (${Integer.toOctalString(m)})"; if (i.getBoolean("link")) out += "Link to" to runCatching { f.canonicalPath }.getOrDefault("?")
    runCatching { when (i.kind) {
        "image" -> { val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(p, b); if (b.outWidth > 0) out += "Picture" to "${b.outWidth} × ${b.outHeight}, ${"%.1f".format(b.outWidth.toLong() * b.outHeight / 1e6)} megapixels"
            val x = ExifInterface(p); listOfNotNull(x.getAttribute(ExifInterface.TAG_MAKE), x.getAttribute(ExifInterface.TAG_MODEL)).joinToString(" ").takeIf { it.isNotBlank() }?.let { out += "Camera" to it }; x.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let { out += "Taken" to it.replaceFirst(":", "-").replaceFirst(":", "-") }
            listOfNotNull(x.getAttribute(ExifInterface.TAG_F_NUMBER)?.let { "f/$it" }, x.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }?.let { if (it < 1) "1/${(1 / it + .5).toInt()} s" else "$it s" }, x.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)?.let { "ISO $it" }).joinToString(", ").takeIf { it.isNotEmpty() }?.let { out += "Shot with" to it }
            val at = FloatArray(2); if (x.getLatLong(at)) out += "Taken at" to "%.5f, %.5f".format(java.util.Locale.US, at[0], at[1]) }
        "video", "audio" -> { val r = MediaMetadataRetriever(); try { r.setDataSource(p); fun g(k: Int) = r.extractMetadata(k)?.takeIf { it.isNotBlank() }
            g(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { out += "Length" to clock(it) }; g(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.let { out += "Picture" to "$it × ${g(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)}" }; g(MediaMetadataRetriever.METADATA_KEY_TITLE)?.let { out += "Title" to it }; g(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.let { out += "Artist" to it }; g(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.let { out += "Album" to it }; g(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { out += "Quality" to "${it / 1000} kbit/s" } } finally { r.release() } }
        "app" -> a.packageManager.getPackageArchiveInfo(p, 0)?.let { x -> x.applicationInfo?.let { it.sourceDir = p; it.publicSourceDir = p; out += "App" to it.loadLabel(a.packageManager).toString(); out += "Needs" to "Android ${it.minSdkVersion.let { s -> if (s >= 33) "${s - 20}" else "API $s" }}" }; out += "Package" to x.packageName; out += "Version" to (x.versionName ?: "?")
            runCatching { a.packageManager.getPackageInfo(x.packageName, 0) }.getOrNull()?.let { out += "On this phone" to "version ${it.versionName}" } ?: run { out += "On this phone" to "no" } }
        "document" -> if (p.lowercase().endsWith(".pdf")) ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { d -> PdfRenderer(d).use { out += "Pages" to "${it.pageCount}" } }
    } }
    return out
}
fun Col.facts(l: List<Pair<String, String>>) { val c = Pearl.look; for ((k, v) in l) addView(LinearLayout(context).apply { setPadding(context.dp(6), context.dp(5), context.dp(6), context.dp(5)); addView(context.label(k, 13.5f, c.muted), context.dp(98), -2); addView(context.label(v, 14f, c.ink).apply { setTextIsSelectable(true) }, LinearLayout.LayoutParams(0, -2, 1f)) }) }

/** One sound at a time, right in the preview. */
object Sound { private var m: MediaPlayer? = null; private var of = ""; val playing get() = m?.isPlaying == true
    fun toggle(p: String): Boolean { if (of == p) m?.let { if (it.isPlaying) it.pause() else it.start(); return it.isPlaying }; stop(); m = MediaPlayer().apply { setDataSource(p); prepare(); start() }; of = p; return true }
    fun stop() { m?.release(); m = null; of = "" } }

/** What is in a file, without opening an app for it. */
fun Col.peek(a: Main, p: String) {
    val l = Pearl.look; val f = File(p); val top = put(FrameLayout(context), 4); val room = a.resources.displayMetrics.widthPixels.coerceAtMost(a.dp(900))
    fun pic(b: Bitmap, play: Boolean = false) { top.addView(ImageView(context).apply { setImageBitmap(b); adjustViewBounds = true; maxHeight = a.dp(420); contentDescription = f.name; background = a.pearl(l.raised, 16, false); clipToOutline = true; outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, a.dpf(16)) }; setOnClickListener { a.pane()?.act("f_open", listOf(p)) } }, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER)); if (play) top.addView(a.iconView(R.drawable.ic_play, -1).apply { background = a.pearl(0xAA000000.toInt(), 30, false); setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(14)) }, FrameLayout.LayoutParams(a.dp(58), a.dp(58), Gravity.CENTER)) }
    fun words(t: String) = top.addView(a.label(t.ifEmpty { "It is empty" }, 13f, l.ink).apply { typeface = Typeface.MONOSPACE; background = a.pearl(l.raised, 16, false); setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12)); setTextIsSelectable(true); maxLines = 60 })
    Native.run({ val k = kindOf(p); k to when {
        k == "image" -> { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(p, o); o.inSampleSize = generateSequence(1) { it * 2 }.first { o.outWidth / (it * 2) < room / 2 }; o.inJustDecodeBounds = false; BitmapFactory.decodeFile(p, o)?.let { turned(it, p) } }
        k == "video" -> @Suppress("DEPRECATION") android.media.ThumbnailUtils.createVideoThumbnail(p, 1)
        k == "audio" -> { val r = MediaMetadataRetriever(); try { r.setDataSource(p); r.embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } } catch (e: Exception) { null } finally { r.release() } }
        k == "document" && p.lowercase().endsWith(".pdf") -> ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { d -> PdfRenderer(d).use { it.openPage(0).use { g -> val w = minOf(room, 900); Bitmap.createBitmap(w, w * g.height / g.width, Bitmap.Config.ARGB_8888).also { b -> b.eraseColor(-1); g.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) } } } }
        k == "folder" -> File(p).list()?.sortedBy { it.lowercase() }?.filter { P.b("hidden") || !it.startsWith(".") }?.take(40)?.joinToString("\n").orEmpty()
        k == "archive" && p.lowercase().endsWith(".zip") -> Native.arr("harbor.zip_list", "path" to p).objects().filter { !it.dir }.take(200).joinToString("\n") { it.name }
        k == "text" || k == "code" || k == "other" || k == "document" -> f.inputStream().use { i -> val b = ByteArray(12_000); val n = i.read(b).coerceAtLeast(0); if (b.take(n).any { it.toInt() == 0 }) null else String(b, 0, n) }
        k == "app" -> a.packageManager.getPackageArchiveInfo(p, 0)?.applicationInfo?.let { i -> i.sourceDir = p; i.publicSourceDir = p; val d = i.loadIcon(a.packageManager); Bitmap.createBitmap(a.dp(96), a.dp(96), Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, a.dp(96), a.dp(96)); d.draw(Canvas(it)) } }
        else -> null } }, {}) { (k, x) -> when (x) { is Bitmap -> if (k == "app") top.addView(ImageView(context).apply { setImageBitmap(x) }, FrameLayout.LayoutParams(a.dp(96), a.dp(96), Gravity.CENTER)) else pic(x, k == "video"); is String -> words(x); else -> top.addView(a.iconView(ICON[k] ?: R.drawable.ic_file, l.accent), FrameLayout.LayoutParams(a.dp(72), a.dp(72), Gravity.CENTER)) }
            if (k == "audio") { lateinit var b: LinearLayout; b = LinearLayout(context); val hold = Col(context).apply { setPadding(0, 0, 0, 0) }; b = hold.button("Play", icon = R.drawable.ic_play) { val on = runCatching { Sound.toggle(p) }.getOrElse { a.note("This sound cannot be played"); false }; (b.getChildAt(1) as TextView).text = if (on) "Pause" else "Play"; (b.getChildAt(0) as ImageView).setImageResource(if (on) R.drawable.ic_stop else R.drawable.ic_play) }; addView(hold, indexOfChild(top) + 1) } }
}
/** Phones store a picture the way the camera lay, and write down how to turn it. */
fun turned(b: Bitmap, p: String): Bitmap { val d = runCatching { when (ExifInterface(p).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f } }.getOrDefault(0f); return if (d == 0f) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { setRotate(d) }, true) }

/** The strip on the right that shows what is chosen. */
class Preview(private val a: Main) : ScrollView(a) {
    private val box = Col(a).apply { setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(24)) }; private var of = "?"
    init { isVerticalScrollBarEnabled = false; addView(box); show(emptyList(), "") }
    fun show(ps: List<String>, dir: String) { val key = ps.joinToString("\n") + "|" + dir; if (key == of) return; of = key; Sound.stop(); box.removeAllViews(); with(box) {
        if (ps.size > 1) { text(count(ps.size, "item") + " chosen", Pearl.look.ink); return }; val p = ps.firstOrNull() ?: dir.ifEmpty { text("Choose a file to see it here."); return }
        put(a.label(File(p).name.ifEmpty { p }, 17f, Pearl.look.ink, true)); if (ps.isNotEmpty()) peek(a, p); val hold = put(Col(a)) { setPadding(0, 0, 0, 0) }
        Native.run({ facts(a, p) }, {}) { if (of == key) hold.facts(it) }
        if (ps.isNotEmpty()) { button("Open", icon = R.drawable.ic_window) { a.pane()?.act("f_open", ps) }; if (File(p).isFile) button("Send", false, R.drawable.ic_share) { a.pane()?.act("f_share", ps) } } } }
}

/** Smaller pictures, other formats, and copies that do not say where they were taken. */
fun Main.pictures(ps: List<String>) = sheet("Resize or convert ${count(ps.size, "picture")}") { d ->
    var side = 1600; var kind = "JPG"; text("Makes copies next to the old ones. The place and camera data are left out.")
    val sizes = listOf("Same size" to 0, "Large, 2560" to 2560, "Medium, 1600" to 1600, "Small, 1024" to 1024, "Tiny, 640" to 640); lateinit var s: LinearLayout; lateinit var k: LinearLayout
    s = button("Medium, 1600", false) { choose("Longest side", sizes.map { it.first }) { side = sizes[it].second; (s.getChildAt(0) as TextView).text = sizes[it].first } }; k = button("JPG", false) { val l = listOf("JPG", "PNG", "WebP"); choose("Format", l) { kind = l[it]; (k.getChildAt(0) as TextView).text = l[it] } }
    button("Make copies") { d.dismiss(); note("Working"); Native.run({ val made = ArrayList<String>()
        for (p in ps) runCatching { val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(p, o); val long = maxOf(o.outWidth, o.outHeight); val want = if (side == 0) minOf(long, 8000) else minOf(side, long); o.inSampleSize = generateSequence(1) { it * 2 }.first { long / (it * 2) < want }; o.inJustDecodeBounds = false
            var b = turned(BitmapFactory.decodeFile(p, o)!!, p); val r = want.toFloat() / maxOf(b.width, b.height); if (r < 1) b = Bitmap.createScaledBitmap(b, (b.width * r).toInt().coerceAtLeast(1), (b.height * r).toInt().coerceAtLeast(1), true)
            if (kind == "JPG" && b.hasAlpha()) b = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { n -> n.eraseColor(-1); Canvas(n).drawBitmap(b, 0f, 0f, null) }
            val f = File(p); val to = Native.ask("harbor.touch", "path" to "${f.parent}/${f.nameWithoutExtension} (${b.width}).${kind.lowercase()}") as String; File(to).outputStream().use { @Suppress("DEPRECATION") b.compress(when (kind) { "PNG" -> Bitmap.CompressFormat.PNG; "WebP" -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP; else -> Bitmap.CompressFormat.JPEG }, 88, it) }; made += to }; made }, ::note) { l -> if (l.isNotEmpty()) Undo.add(Undo.Step("the new pictures", Undo.pairs(*l.map { "" to it }.toTypedArray()), true)); did(if (l.size == ps.size) "Made ${count(l.size, "picture")}" else "Made ${l.size} of ${ps.size}. The others could not be read"); reload() } }
}

/** Two folders next to each other: what is only here, only there, or newer. */
class Compare : Screen() {
    private val one by lazy { intent.getStringExtra("left")!! }; private val two by lazy { intent.getStringExtra("right")!! }; private var all: List<org.json.JSONObject>? = null; private var only = ""
    private fun top(p: String) = Regex("^/storage/(emulated/\\d+|[^/]+)").find(p)?.value ?: p
    private val words = mapOf("left" to "Only on the left", "right" to "Only on the right", "newer_left" to "Newer on the left", "newer_right" to "Newer on the right", "differs" to "Different, same age")
    override fun home() = Page("Compare folders") {
        row(File(one).name.ifEmpty { one }, "Left: $one", R.drawable.ic_folder, f = null); row(File(two).name.ifEmpty { two }, "Right: $two", R.drawable.ic_folder, f = null); val l = all
        if (l == null) { text("Comparing…"); return@Page }; if (l.isEmpty()) { text("Both folders hold the same files.", Pearl.look.good); return@Page }
        val n = l.groupingBy { it.getString("what") }.eachCount(); val r = (n["left"] ?: 0) + (n["newer_left"] ?: 0); val b = r + (n["right"] ?: 0) + (n["newer_right"] ?: 0)
        if (r > 0) button("Bring the right one up to date (${count(r, "file")})", icon = R.drawable.ic_forward) { sync(false, r) }; if (b > r) button("Bring both up to date (${count(b, "file")})", false, R.drawable.ic_refresh) { sync(true, b) }
        text("Nothing gets deleted. When an older file is replaced, the old one goes to the trash."); for ((k, t) in words) n[k]?.let { c -> row(t, if (only == k) "Tap to show everything" else count(c, "file"), if (only == k) R.drawable.ic_check else 0) { only = if (only == k) "" else k; refresh() } }
        head("Files"); val show = l.filter { only.isEmpty() || it.getString("what") == only }; for (x in show.take(300)) { fun s(k: String) = x.optJSONArray(k)?.let { "${size(it.getLong(0))}, ${day(it.getLong(1))}" } ?: "missing"
            row(x.getString("rel"), "${words[x.getString("what")]}\nLeft: ${s("left")}\nRight: ${s("right")}", f = null) }; if (show.size > 300) text("And ${show.size - 300} more.")
    }
    override fun onResume() { super.onResume(); if (all == null) look() }
    private fun look() = work("Comparing", "harbor.compare", "path" to one, "with" to two) { all = org.json.JSONArray(it.getString("now").ifEmpty { "[]" }).objects(); refresh() }
    private fun sync(both: Boolean, n: Int) = confirm("Copy ${count(n, "file")}?", if (both) "What is missing or older on one side comes from the other." else "What is missing or older on the right comes from the left.", "Copy") { work("Copying", "harbor.sync", "path" to one, "with" to two, "both" to both, "volume" to top(one), "volume2" to top(two)) { note("Copied ${count(it.getString("now").toIntOrNull() ?: 0, "file")}"); all = null; refresh(); look() } }
}
