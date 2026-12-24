package com.expstudio.atlarilic.aluminium

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.Presentation
import android.app.job.*
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.*
import android.graphics.*
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.view.*
import android.webkit.*
import android.widget.*
import com.expstudio.atlarilic.kit.*
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import kotlin.math.abs

/**
 * A piece of a website on the home screen. The page is loaded unseen now and then, the chosen piece becomes a picture, and a tap opens the site.
 * What each widget shows: u address, t name, w width of the page, x y cw ch the piece (all in the units of the page), s an element near it and sy where it was, m minutes, d desktop version.
 */
class Tile : AppWidgetProvider() {
    override fun onReceive(c: Context, i: Intent) { P.init(c); when (i.action) {
        MADE -> { val id = i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0); val s = P.data("tile.next"); if (id != 0 && s != null) { P.save("tile.$id", s); P.save("tile.next", null); draw(c, id, null, "Loading…"); Fresh.soon(c, id) } }
        AGAIN -> { val id = i.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0); if (id != 0) { draw(c, id, null, "Loading…"); Fresh.soon(c, id) } }
        else -> super.onReceive(c, i) } }
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) { for (id in ids) { val f = File(c.filesDir, "tiles/$id.png"); draw(c, id, if (f.exists()) BitmapFactory.decodeFile(f.path) else null, if (P.data("tile.$id") == null) "Open a page in Aluminium, then choose \"Put it on the home screen as a widget\" in the menu" else "Loading…") }; Fresh.plan(c) }
    override fun onDeleted(c: Context, ids: IntArray) { for (id in ids) { P.save("tile.$id", null); File(c.filesDir, "tiles/$id.png").delete() } }
    companion object {
        const val MADE = "com.expstudio.atlarilic.aluminium.MADE"; const val AGAIN = "com.expstudio.atlarilic.aluminium.AGAIN"
        fun ids(c: Context): IntArray = AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, Tile::class.java))
        fun draw(c: Context, id: Int, b: Bitmap?, words: String) { val o = P.data("tile.$id")?.let(::JSONObject); val r = RemoteViews(c.packageName, R.layout.tile); if (b != null) { r.setImageViewBitmap(R.id.picture, b); r.setContentDescription(R.id.picture, o?.optString("t") ?: "Website") }; r.setViewVisibility(R.id.words, if (b == null) View.VISIBLE else View.GONE); r.setTextViewText(R.id.words, words); r.setViewVisibility(R.id.again, if (o == null) View.GONE else View.VISIBLE)
            val go = Intent(c, Main::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply { if (o != null) { action = Main.GO; putExtra("u", o.getString("u")); data = Uri.parse("tile:$id") } }; r.setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(c, id, go, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            r.setOnClickPendingIntent(R.id.again, PendingIntent.getBroadcast(c, id, Intent(c, Tile::class.java).setAction(AGAIN).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id).setData(Uri.parse("tile:$id")), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)); AppWidgetManager.getInstance(c).updateAppWidget(id, r) }
    }
}

/** Loads the widgets' pages again, and the block lists once a week. Android picks the moment so the battery is spared. */
class Fresh : JobService() {
    private var web: WebView? = null; private var stopped = false; private val clock = Handler(Looper.getMainLooper())
    private var stage: Presentation? = null; private var glass: VirtualDisplay? = null; private var film: ImageReader? = null
    /** A page that lies on no screen thinks nobody looks and loads no pictures, so it gets a small screen of its own that nobody sees. */
    private fun show(v: View, w: Int, h: Int) { runCatching { val f = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2); film = f; f.setOnImageAvailableListener({ runCatching { it.acquireLatestImage()?.close() } }, clock); val g = getSystemService(DisplayManager::class.java).createVirtualDisplay("widget", w, h, resources.displayMetrics.densityDpi, f.surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY)!!; glass = g
        val p = Presentation(this, g.display, android.R.style.Theme_DeviceDefault_Light_NoActionBar_Fullscreen); p.setContentView(v, ViewGroup.LayoutParams(w, h)); p.show(); stage = p }.onFailure { (v.parent as? ViewGroup)?.removeView(v); hide(); v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); v.layout(0, 0, w, h) } }
    private fun hide() { runCatching { stage?.dismiss() }; stage = null; glass?.release(); glass = null; film?.close(); film = null }
    override fun onStartJob(p: JobParameters): Boolean {
        P.init(this); if (p.jobId == LISTS) { Lists.load(this) { jobFinished(p, !it) }; return true }
        val one = p.extras.getInt("id"); val at = now(); val l = (if (one != 0) listOf(one) else Tile.ids(this).toList()).filter { id -> val o = P.data("tile.$id")?.let(::JSONObject); o != null && (one != 0 || at - o.optLong("at") >= o.optInt("m", 60) * 60 - 120) }.toMutableList()
        fun next() { val id = l.removeFirstOrNull(); if (id == null || stopped) { jobFinished(p, false); return }; runCatching { render(id) { next() } }.onFailure { next() } }; if (l.isEmpty()) return false; next(); return true
    }
    override fun onStopJob(p: JobParameters): Boolean { stopped = true; clock.removeCallbacksAndMessages(null); hide(); web?.destroy(); web = null; return true }
    @SuppressLint("SetJavaScriptEnabled") private fun render(id: Int, done: () -> Unit) {
        val o = JSONObject(P.data("tile.$id") ?: return done()); val k = o.optDouble("k", 1.0).toFloat(); val w = (o.getInt("w") * k).toInt().coerceIn(200, 3000); val cw = (o.getInt("cw") * k).toInt().coerceIn(20, w); val ch = (o.getInt("ch") * k).toInt().coerceIn(20, 3000); val v = WebView(this); web = v; var over = false; var failed = false; val page = o.getString("u")
        fun end(b: Bitmap?) { if (over) return; over = true; v.stopLoading(); hide(); v.destroy(); web = null; if (b != null) { P.data("tile.$id")?.let { P.save("tile.$id", JSONObject(it).put("at", now()).toString()) }; File(filesDir, "tiles").mkdirs(); File(filesDir, "tiles/$id.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; Tile.draw(this, id, b, "") } else { val f = File(filesDir, "tiles/$id.png"); Tile.draw(this, id, if (f.exists()) BitmapFactory.decodeFile(f.path) else null, "This page does not answer. Tap to open it") }; done() }
        with(v.settings) { javaScriptEnabled = true; domStorageEnabled = true; useWideViewPort = true; loadWithOverviewMode = true; textZoom = o.optInt("z", 100); val base = WebSettings.getDefaultUserAgent(this@Fresh).replace("; wv", "").replace(Regex(" Version/\\S+"), ""); userAgentString = if (o.optBoolean("d")) base.replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile", "") else base }
        CookieManager.getInstance().setAcceptThirdPartyCookies(v, !P.b("cookies3")); val high = maxOf(ch, dp(480)); show(v, w, high)
        fun take() { if (over) return; val find = o.optString("s"); v.evaluateJavascript("(function(){var y=${o.getInt("y")},s=${quote(find)};if(s){var e=document.querySelector(s);if(e){var n=e.getBoundingClientRect().top+scrollY;if(Math.abs(n-${o.optDouble("sy", 0.0)})<6000)y+=n-${o.optDouble("sy", 0.0)}}}y=Math.max(0,y);window.scrollTo(${o.getInt("x")},y);return y})()") { r -> val y = r.toFloatOrNull() ?: 0f
            clock.postDelayed({ if (over) return@postDelayed; v.evaluateJavascript("window.scrollY+','+window.scrollX") { a -> if (over) return@evaluateJavascript; val at = plain(a).split(','); val dy = (y - (at.getOrNull(0)?.toFloatOrNull() ?: y)) * k; val dx = (o.getInt("x") - (at.getOrNull(1)?.toFloatOrNull() ?: 0f)) * k; end(runCatching { val s = minOf(1f, 900f / cw); Bitmap.createBitmap((cw * s).toInt(), (ch * s).toInt(), Bitmap.Config.ARGB_8888).also { b -> val c = Canvas(b); c.drawColor(-1); c.scale(s, s); c.translate(-dx - v.scrollX, -dy - v.scrollY); v.draw(c) } }.getOrNull()) } }, 1400) } }
        v.webViewClient = object : WebViewClient() { var last = 0; override fun onPageFinished(x: WebView, u: String) { val n = ++last; val css = Shield.sheet(page); if (css.isNotEmpty()) v.evaluateJavascript(js(this@Fresh, "style").replace("@@", quote(css)), null); v.evaluateJavascript(js(this@Fresh, "names")) { r -> runCatching { val names = org.json.JSONArray(r).strings(); val c = Shield.sheet(page, names); if (c.isNotEmpty()) v.evaluateJavascript(js(this@Fresh, "style").replace("@@", quote(c)), null) } }; clock.postDelayed({ if (n == last) if (failed) end(null) else take() }, 2500) }
            override fun onReceivedError(x: WebView, q: WebResourceRequest, e: WebResourceError) { if (q.isForMainFrame) failed = true }
            override fun shouldInterceptRequest(x: WebView, q: WebResourceRequest) = if (!q.isForMainFrame && Shield.stops(q.url.toString(), page, q.requestHeaders["Accept"].orEmpty(), q.requestHeaders["Sec-Fetch-Dest"].orEmpty())) WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))) else null
            override fun shouldOverrideUrlLoading(x: WebView, q: WebResourceRequest) = q.url.scheme !in setOf("http", "https")
            override fun onRenderProcessGone(x: WebView, d: RenderProcessGoneDetail): Boolean { if (!over) { over = true; web = null; hide(); x.destroy(); done() }; return true } }
        v.loadUrl(page); clock.postDelayed({ if (!over) if (failed) end(null) else take() }, 25_000)
    }
    companion object { const val TURN = 1; const val LISTS = 2
        fun plan(c: Context) { val s = c.getSystemService(JobScheduler::class.java); if (Tile.ids(c).isEmpty()) return s.cancel(TURN); if (s.getPendingJob(TURN) == null) s.schedule(JobInfo.Builder(TURN, ComponentName(c, Fresh::class.java)).setPeriodic(15 * 60_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()) }
        fun soon(c: Context, id: Int) { c.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(1000 + id, ComponentName(c, Fresh::class.java)).setExtras(PersistableBundle().apply { putInt("id", id) }).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).apply { if (Build.VERSION.SDK_INT >= 31) setExpedited(true) else setOverrideDeadline(0) }.build()); plan(c) }
    }
}

/** Newer block lists, straight from the people who write them. A download that does not look like a list is thrown away. */
object Lists {
    fun plan(c: Context) { val s = c.getSystemService(JobScheduler::class.java); if (s.getPendingJob(Fresh.LISTS) == null) s.schedule(JobInfo.Builder(Fresh.LISTS, ComponentName(c, Fresh::class.java)).setPeriodic(7 * 86_400_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).setRequiresBatteryNotLow(true).setPersisted(true).build()) }
    fun load(c: Context, done: (Boolean) -> Unit) = Native.run({ var ok = true; for ((n, k, u) in Shield.LISTS) if (P.b(k)) runCatching { val h = java.net.URL(u).openConnection() as java.net.HttpURLConnection; h.connectTimeout = 15_000; h.readTimeout = 30_000; val t = h.inputStream.use { it.readNBytes2(12_000_000) }.decodeToString(); check(t.length > 200_000 && t.trimStart('\uFEFF').startsWith("[Adblock") && t.lineSequence().count { it.contains("||") || it.contains("##") } > 5000); val f = Shield.file(c, n); f.parentFile?.mkdirs(); val x = File(f.path + ".new"); x.writeText(t); check(x.renameTo(f)) }.onFailure { ok = false }; if (ok) P.save("lists", "${now()}"); ok }, { done(false) }) { if (it) Shield.load(c); done(it) }
}

/** Choosing the piece of the page that the widget shows: a frame that can be moved and pulled by its corners. */
fun Main.crop(t: Tab) {
    val w = t.web ?: return; val at = IntArray(2); w.getLocationInWindow(at); val o = IntArray(2); root.getLocationInWindow(o); val left = at[0] - o[0]; val topY = at[1] - o[1]; val page = Rect(left, topY, left + w.width, topY + w.height); val m = dp(24)
    val frame = RectF(page.left + m.toFloat(), page.top + m * 2f, page.right - m.toFloat(), page.top + m * 2f + (page.width() - 2 * m) * .62f)
    val v = object : View(this) { val p = Paint(Paint.ANTI_ALIAS_FLAG); var grab = 0; var lx = 0f; var ly = 0f
        override fun onDraw(c: Canvas) { p.style = Paint.Style.FILL; p.color = 0x99000000.toInt(); c.save(); c.clipOutRect(frame); c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p); c.restore(); p.style = Paint.Style.STROKE; p.strokeWidth = dpf(3); p.color = -1; c.drawRoundRect(frame, dpf(10), dpf(10), p); p.style = Paint.Style.FILL; p.color = Pearl.look.accent; for ((x, y) in corners()) { c.drawCircle(x, y, dpf(11), p) }; p.color = -1; for ((x, y) in corners()) c.drawCircle(x, y, dpf(5), p) }
        fun corners() = listOf(frame.left to frame.top, frame.right to frame.top, frame.left to frame.bottom, frame.right to frame.bottom)
        @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean { when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lx = e.x; ly = e.y; grab = corners().indexOfFirst { abs(it.first - e.x) < dp(34) && abs(it.second - e.y) < dp(34) } + 1; if (grab == 0) grab = if (frame.contains(e.x, e.y)) 5 else 6 }
            MotionEvent.ACTION_MOVE -> { val dx = e.x - lx; val dy = e.y - ly; lx = e.x; ly = e.y; val s = dpf(72); when (grab) { 5 -> { frame.offset(dx.coerceIn(page.left - frame.left, page.right - frame.right), dy.coerceIn(page.top - frame.top, page.bottom - frame.bottom)) }; 6 -> w.scrollBy(0, -dy.toInt()); else -> { if (grab == 1 || grab == 3) frame.left = (frame.left + dx).coerceIn(page.left.toFloat(), frame.right - s) else frame.right = (frame.right + dx).coerceIn(frame.left + s, page.right.toFloat()); if (grab < 3) frame.top = (frame.top + dy).coerceIn(page.top.toFloat(), frame.bottom - s) else frame.bottom = (frame.bottom + dy).coerceIn(frame.top + s, page.bottom.toFloat()) } }; invalidate() } }; return true } }
    v.contentDescription = "Frame around the piece of the page that becomes the widget"
    val f = FrameLayout(this); f.addView(v, -1, -1); val times = listOf(15, 30, 60, 180, 720); var every = 60
    f.addView(Col(this).apply { background = pearl(Pearl.look.ground, 26); setPadding(dp(14), dp(10), dp(14), dp(10)); text("Pull the frame around what the widget should show. Drag outside it to scroll the page.", Pearl.look.ink); lateinit var r: View; fun line() { r = row("Load it again", if (every < 60) "Every $every minutes" else if (every == 60) "Every hour" else "Every ${every / 60} hours", R.drawable.ic_clock) { choose("Load it again", times.map { if (it < 60) "Every $it minutes" else if (it == 60) "Every hour" else "Every ${it / 60} hours" }) { every = times[it]; val i = indexOfChild(r); removeView(r); line(); val n = r; removeView(n); addView(n, i) } } }; line()
        button("Put it on the home screen") { @Suppress("DEPRECATION") val k = w.scale; val fx = frame.left - page.left; val fy = frame.top - page.top; w.evaluateJavascript(js(this@crop, "anchor").replace("@X@", "${(fx + frame.width() / 2) / k}").replace("@Y@", "${(fy + frame.height() / 3) / k}")) { a -> val n = answer(a); w.evaluateJavascript("window.scrollX+','+window.scrollY") { p -> val q = plain(p).split(',').mapNotNull { it.toFloatOrNull() }
            val spec = JSONObject().put("u", t.url).put("t", t.name).put("k", k.toDouble()).put("w", (w.width / k).toInt()).put("x", ((q.getOrNull(0) ?: 0f) + fx / k).toInt()).put("y", ((q.getOrNull(1) ?: 0f) + fy / k).toInt()).put("cw", (frame.width() / k).toInt()).put("ch", (frame.height() / k).toInt()).put("m", every).put("z", w.settings.textZoom).put("d", t.desktop || Site.on(host(t.url), "desktop", P.b("desktop_all"))); n?.optString("s")?.ifEmpty { null }?.let { spec.put("s", it).put("sy", n.optDouble("y")) }
            P.save("tile.next", spec.toString()); closeOver(); val g = AppWidgetManager.getInstance(this@crop); val back = PendingIntent.getBroadcast(this@crop, 7, Intent(this@crop, Tile::class.java).setAction(Tile.MADE), PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0); if (!g.isRequestPinAppWidgetSupported || !runCatching { g.requestPinAppWidget(ComponentName(this@crop, Tile::class.java), Bundle().apply { putFloat("shape", frame.height() / frame.width()) }, back) }.getOrDefault(false)) quiet("Hold an empty place on the home screen and add the widget called Website") } } }
        button("Cancel", false) { closeOver() } }, FrameLayout.LayoutParams(minOf(resources.displayMetrics.widthPixels - dp(20), dp(520)), -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { @Suppress("DEPRECATION") val edge = root.rootWindowInsets?.systemWindowInsetBottom ?: 0; bottomMargin = dp(8) + edge })
    // The window's own edges are kept free by the cover, but this one has to lie exactly on the page.
    cover(f); f.setPadding(0, 0, 0, 0); f.setOnApplyWindowInsetsListener { x, i -> x.setPadding(0, 0, 0, 0); i }
}
