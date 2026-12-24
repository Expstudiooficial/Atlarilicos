package com.expstudio.atlarilic.aluminium

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.view.*
import android.webkit.*
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class Start : Application() {
    override fun onCreate() {
        super.onCreate(); me = this; val p = if (Build.VERSION.SDK_INT >= 28) getProcessName() else packageName; hidden = p.endsWith(":private")
        if (hidden && Build.VERSION.SDK_INT >= 28) { File(dataDir, "app_webview_private").deleteRecursively(); File(cacheDir, "WebView_private").deleteRecursively(); WebView.setDataDirectorySuffix("private") }
        P.init(this); Pearl.load(this); Shield.load(this)
        if (!hidden) Native.run({ Native.ask("aluminium.open", "dir" to File(filesDir, "library").path) }) {}
    }
    companion object { lateinit var me: Start; private set; /** This process holds the private tabs. It never writes anything down. */ var hidden = false; private set }
}
/** Saves something, unless this is the private process. */
fun keep(k: String, v: String?) { if (!Start.hidden) P.save(k, v) }
fun js(c: Context, name: String) = c.assets.open("js/$name.js").bufferedReader().readText()
fun quote(s: String): String = JSONObject.quote(s).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
fun host(u: String?): String = runCatching { Uri.parse(u ?: "").host.orEmpty().lowercase() }.getOrDefault("")
fun short(u: String): String = runCatching { Native.ask("aluminium.short", "url" to u) as String }.getOrDefault(u)
fun now() = System.currentTimeMillis() / 1000

/** What the user allowed one site. */
object Site {
    private val mem = ConcurrentHashMap<String, JSONObject>()
    private fun o(h: String) = mem.getOrPut(h) { runCatching { JSONObject(P.data("site.$h") ?: "{}") }.getOrDefault(JSONObject()) }
    fun get(h: String, k: String): String? = o(h).optString(k).ifEmpty { null }
    fun set(h: String, k: String, v: String?) { if (h.isEmpty()) return; val x = o(h); if (v == null) x.remove(k) else x.put(k, v); keep("site.$h", if (x.length() == 0) null else x.toString()) }
    fun on(h: String, k: String, d: Boolean) = get(h, k)?.let { it == "1" } ?: d
}

/** The block lists. The first page waits a moment for them, everything after that does not have to. */
object Shield {
    val LISTS = listOf(Triple("easylist", "block_ads", "https://easylist.to/easylist/easylist.txt"), Triple("easyprivacy", "block_track", "https://easylist.to/easylist/easyprivacy.txt"), Triple("cookies", "block_notes", "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt"))
    @Volatile private var gate = CountDownLatch(1); @Volatile var rules = 0; private set; @Volatile var total = 0L
    fun file(c: Context, n: String) = File(c.filesDir, "lists/$n.txt")
    fun load(c: Context) { val g = CountDownLatch(1); gate = g; total = P.data("blocked")?.toLongOrNull() ?: 0
        Native.run({ try { val t = LISTS.filter { P.b(it.second) }.map { (n) -> file(c, n).takeIf { it.exists() }?.readText() ?: c.assets.open("lists/$n.txt").bufferedReader().readText() } + (P.data("zapped") ?: ""); (Native.ask("aluminium.lists", "texts" to t) as Number).toInt() } finally { g.countDown() } }) { rules = it } }
    fun stops(url: String, page: String, accept: String, dest: String): Boolean { gate.await(2, TimeUnit.SECONDS); return runCatching { Native.ask("aluminium.stops", "url" to url, "page" to page, "accept" to accept, "dest" to dest) as Boolean }.getOrDefault(false) }
    fun popup(url: String, page: String) = runCatching { Native.ask("aluminium.stops", "url" to url, "page" to page, "popup" to true) as Boolean }.getOrDefault(false)
    fun sheet(page: String, names: List<String>? = null): String = runCatching { Native.ask("aluminium.sheet", "page" to page, "names" to names) as String }.getOrDefault("")
    /** Things the user removed by hand from a site. */
    fun zap(c: Context, h: String, s: String) { keep("zapped", ((P.data("zapped") ?: "") + "\n$h##$s").trim()); load(c) }
    fun unzap(c: Context, h: String) { keep("zapped", (P.data("zapped") ?: "").lines().filter { !it.startsWith("$h##") }.joinToString("\n").ifEmpty { null }); load(c) }
}
class Asked(val url: String, val stopped: Boolean, val how: String)

/** One open page. It may sleep: then only its address, title and history are kept. */
class Tab(var a: Main, var url: String = "", var title: String = "", val id: String = java.lang.Long.toString(System.nanoTime(), 36)) {
    var web: Web? = null; var icon: Bitmap? = null; var thumb: Bitmap? = null; var group = ""; var pinned = false; var desktop = false; var from: Tab? = null; var used = System.currentTimeMillis()
    @Volatile var page = url; @Volatile var blocked = 0; val log = ArrayDeque<Asked>(); val said = ArrayDeque<String>()
    var progress = 100; var wrong: Wrong? = null; var state: ByteArray? = null; var popup = false; var login: JSONObject? = null; var reading = false; private var port: WebMessagePort? = null
    class Wrong(val title: String, val text: String, val again: String, val plain: String? = null, val ssl: SslError? = null)
    val empty get() = url.isEmpty() && web == null
    val name get() = title.ifEmpty { if (url.isEmpty()) "New tab" else short(url) }
    val shielded get() = Site.on(host(page), "shield", true)

    fun wake(): Web { web?.let { return it }; val w = Web(a.look(), this); web = w; apply(w)
        val s = state; state = null; val back = s != null && runCatching { w.restoreState(Bundle().apply { putByteArray("WEBVIEW_CHROMIUM_STATE", s) }) }.getOrNull() != null
        if (!back && url.isNotEmpty()) load(url); return w }
    fun sleep() { val w = web ?: return; state = pack(w); web = null; (w.parent as? ViewGroup)?.removeView(w); w.stopLoading(); w.destroy() }
    fun pack(w: Web? = web): ByteArray? = if (w == null) state else runCatching { Bundle().also { w.saveState(it) }.getByteArray("WEBVIEW_CHROMIUM_STATE") }.getOrNull()
    fun load(u: String) { wrong = null; reading = false; url = u; page = u; val w = web; if (w == null) { wake(); return }; w.settings.allowFileAccess = u.startsWith("file://${a.filesDir.path}/pages/"); w.loadUrl(u, if (P.b("gpc")) mapOf("Sec-GPC" to "1", "DNT" to "1") else emptyMap()) }
    /** The address a link really gets: without tracking marks, and secure if the site can. */
    fun tidy(u: String): String { var x = u; if (P.b("clean")) x = runCatching { Native.ask("aluminium.clean", "url" to x) as String }.getOrDefault(x); if (P.b("https") && host(x) !in PLAIN) runCatching { Native.ask("aluminium.upgrade", "url" to x) as? String }.getOrNull()?.let { x = it }; return x }
    fun js(s: String, f: ((String) -> Unit)? = null) { web?.evaluateJavascript(s) { r -> f?.invoke(r ?: "null") } }

    @SuppressLint("SetJavaScriptEnabled") fun apply(w: Web) = with(w.settings) {
        val h = host(url); javaScriptEnabled = Site.on(h, "js", P.b("script")); domStorageEnabled = true; setSupportMultipleWindows(true); javaScriptCanOpenWindowsAutomatically = !P.b("block_popups"); mediaPlaybackRequiresUserGesture = !P.b("autoplay")
        useWideViewPort = true; loadWithOverviewMode = true; builtInZoomControls = true; displayZoomControls = false; textZoom = Site.get(h, "zoom")?.toIntOrNull() ?: P.i("zoom"); allowFileAccess = false; allowContentAccess = false; mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        val few = P.s("pictures") == "never" || P.s("pictures") == "wifi" && a.getSystemService(android.net.ConnectivityManager::class.java).isActiveNetworkMetered; blockNetworkImage = few; setGeolocationEnabled(true)
        val d = desktop || Site.on(h, "desktop", P.b("desktop_all")); val base = WebSettings.getDefaultUserAgent(a).replace("; wv", "").replace(Regex(" Version/\\S+"), ""); val ua = if (d) base.replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile", "") else base; if (userAgentString != ua) userAgentString = ua
        if (Build.VERSION.SDK_INT >= 33) isAlgorithmicDarkeningAllowed = a.night() && Site.on(h, "dark", true) else if (Build.VERSION.SDK_INT >= 29) @Suppress("DEPRECATION") { forceDark = if (a.night() && Site.on(h, "dark", true)) WebSettings.FORCE_DARK_ON else WebSettings.FORCE_DARK_OFF }
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, !P.b("cookies3")); WebView.setWebContentsDebuggingEnabled(P.b("devtools") && !Start.hidden)
    }

    /** Hides what the lists name, for the classes that turned up since the last look. */
    private fun hide() { if (!shielded) return; js(js(a, "names")) { r -> val n = runCatching { JSONArray(r).strings() }.getOrDefault(emptyList()); if (n.isNotEmpty()) { val p = page; Native.run({ Shield.sheet(p, n) }) { css -> if (css.isNotEmpty() && p == page) style(css) } } } }
    private fun style(css: String) = js(js(a, "style").replace("@@", quote(css)))
    private fun scripts(start: Boolean) { val u = url; for (s in Scripts.all()) if (s.on) runCatching { val i = Native.obj("aluminium.script", "code" to s.code); if (i.getBoolean("start") == start && Native.ask("aluminium.script_runs", "code" to s.code, "url" to u) as Boolean) js(js(a, "gm").replace("@N@", quote(i.getString("name"))).replace("@START@", "$start").replace("@CODE@", s.code)) } }
    private fun begun() { js(js(a, "start").replace("@GPC@", "${P.b("gpc")}")); if (shielded) { val p = page; Native.run({ Shield.sheet(p) }) { if (it.isNotEmpty() && p == page) style(it) } }; scripts(true) }
    private fun seen() { hide(); if ((desktop || Site.on(host(url), "desktop", P.b("desktop_all"))) && !a.wide) js("(function(){var m=document.querySelector('meta[name=viewport]');if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m)}m.content='width=1100'})()"); if (P.b("zoom_all")) js("(function(){var m=document.querySelector('meta[name=viewport]');if(m)m.content=m.content.replace(/user-scalable\\s*=\\s*(no|0)/i,'user-scalable=yes').replace(/maximum-scale\\s*=\\s*[\\d.]+/i,'maximum-scale=8')})()") }
    /** Listens for the login form of a secure page, to offer the saved password or to save a new one. */
    private fun listen(w: Web) {
        if (!P.b("keep_logins") || Start.hidden || !url.startsWith("https://")) return; val o = Uri.parse(url).let { "${it.scheme}://${it.authority}" }; port?.close(); w.evaluateJavascript(js(a, "login")) {
            if (web !== w) return@evaluateJavascript; val c = w.createWebMessageChannel(); port = c[0]
            c[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() { override fun onMessage(p: WebMessagePort, m: WebMessage) { val j = runCatching { JSONObject(m.data ?: "") }.getOrNull() ?: return; if (!url.startsWith(o)) return
                when (j.optString("k")) { "form" -> a.offer(this@Tab, o); "save" -> login = j.put("o", o) } } })
            w.postWebMessage(WebMessage("aluminium-login", arrayOf(c[1])), Uri.parse(o)) }
    }

    inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
            val u = r.url.toString(); when (r.url.scheme?.lowercase()) { "http", "https" -> {}; "about", "data", "blob", "javascript" -> return false; "file", "content" -> return true; else -> { if (r.isForMainFrame) a.outside(this@Tab, u, r.hasGesture()); return true } }
            if (!r.isForMainFrame) return false; if (popup && P.b("block_popups") && Shield.popup(u, from?.page ?: "")) { a.close(this@Tab, false); return true }
            if (a.leaves(this@Tab, u, r.hasGesture())) return true; val t = tidy(u); if (t != u && r.method == "GET") { load(t); return true }; return false
        }
        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
            val u = r.url.toString(); if (r.isForMainFrame) { page = u; return null }; if (!u.startsWith("http")) return null
            val how = r.requestHeaders["Sec-Fetch-Dest"].orEmpty(); val stop = shielded && Shield.stops(u, page, r.requestHeaders["Accept"].orEmpty(), how)
            synchronized(log) { log.addLast(Asked(u, stop, how)); if (log.size > 600) log.removeFirst() }; if (!stop) return null; blocked++; Shield.total++; Native.ui.post { a.count(this@Tab) }
            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
        }
        override fun onPageStarted(v: WebView, u: String, i: Bitmap?) { if (reading && (u == url || !u.startsWith("http"))) { progress = 5; return a.changed(this@Tab) }; reading = false; login?.let { login = null; a.save(it) }; url = u; page = u; title = ""; wrong = null; blocked = 0; progress = 5; synchronized(log) { log.clear() }; icon = i ?: Icons.get(u); apply(v as Web); begun(); a.changed(this@Tab) }
        override fun onPageCommitVisible(v: WebView, u: String) { if (!reading) seen(); a.changed(this@Tab) }
        override fun onPageFinished(v: WebView, u: String) { progress = 100; if (reading) return a.changed(this@Tab); seen(); scripts(false); listen(v as Web); a.changed(this@Tab); v.postDelayed({ if (web === v) hide() }, 1800); v.postDelayed({ if (web === v) hide() }, 6000); a.ended(this@Tab) }
        override fun doUpdateVisitedHistory(v: WebView, u: String, again: Boolean) { if (reading) return; url = u; page = u; visit(); a.changed(this@Tab) }
        override fun onReceivedError(v: WebView, r: WebResourceRequest, e: WebResourceError) { if (!r.isForMainFrame) return; val u = r.url.toString(); val h = short(u)
            wrong = when (e.errorCode) {
                ERROR_HOST_LOOKUP -> if (a.online()) Wrong("$h was not found", "There is no website with this name. Look for a typing mistake, or search for it.", u) else Wrong("You are offline", "Connect to Wi-Fi or mobile data, then try again. Pages you kept for offline still open.", u)
                ERROR_CONNECT, ERROR_TIMEOUT, ERROR_FAILED_SSL_HANDSHAKE, ERROR_IO -> Wrong("$h does not answer", "The site may be down or very busy. Try again in a moment.", u, u.takeIf { it.startsWith("https://") && P.b("https") }?.replaceFirst("https://", "http://"))
                ERROR_REDIRECT_LOOP -> Wrong("$h goes round in circles", "The site keeps sending you back. Forgetting its cookies often helps: About this site, Forget its data.", u)
                ERROR_UNSAFE_RESOURCE -> Wrong("$h looks dangerous", "It is on a list of sites that steal data or spread harmful apps.", u)
                else -> Wrong("$h could not be opened", "${e.description}", u) }; progress = 100; a.changed(this@Tab) }
        override fun onReceivedSslError(v: WebView, g: SslErrorHandler, e: SslError) { val h = host(e.url); if (h in TRUSTED) { g.proceed(); return }; g.cancel(); if (h != host(url) && host(url).isNotEmpty() && e.url != page) return
            wrong = Wrong("${short(e.url)} is not who it says", when (e.primaryError) { SslError.SSL_EXPIRED -> "Its certificate has expired."; SslError.SSL_NOTYETVALID -> "Its certificate is not valid yet. Check the date of this phone."; SslError.SSL_IDMISMATCH -> "Its certificate belongs to another site."; else -> "Its certificate was made by nobody this phone trusts." } + " Someone on this network may be reading along. Do not type passwords or card numbers.", e.url, null, e); progress = 100; a.changed(this@Tab) }
        override fun onReceivedHttpAuthRequest(v: WebView, g: HttpAuthHandler, h: String, realm: String?) { val d = a.sheet("Sign in to $h") { d -> text(realm.orEmpty().ifEmpty { "This site asks for a name and password." }); val n = field("Name"); val p = field("Password", secret = true); button("Sign in") { d.setOnDismissListener(null); d.dismiss(); g.proceed(n.text.toString(), p.text.toString()) } }; d.setOnDismissListener { g.cancel() } }
        override fun onRenderProcessGone(v: WebView, d: RenderProcessGoneDetail): Boolean { val u = url; (v.parent as? ViewGroup)?.removeView(v); v.destroy(); if (web === v) web = null; state = null; if (d.didCrash()) wrong = Wrong("This page stopped", "It used too much memory or has a fault. Your other tabs are fine.", u); a.changed(this@Tab, true); return true }
    }
    private fun visit() { val u = url; val t = title; if (Start.hidden || !P.b("keep_history") || reading) return; Native.run({ Native.ask("aluminium.visit", "time" to now(), "url" to u, "title" to t) }) {} }

    inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(v: WebView, n: Int) { progress = n; a.bit(this@Tab) }
        override fun onReceivedTitle(v: WebView, t: String?) { if (reading) return; title = t.orEmpty().let { if (it == v.url) "" else it }; visit(); a.changed(this@Tab) }
        override fun onReceivedIcon(v: WebView, b: Bitmap?) { icon = b; if (b != null) Icons.put(url, b); a.changed(this@Tab) }
        override fun onCreateWindow(v: WebView, dialog: Boolean, gesture: Boolean, m: Message): Boolean {
            if (!gesture && P.b("block_popups")) { a.quiet("Stopped a window that opened by itself"); return false }
            val t = Tab(a); t.from = this@Tab; t.popup = true; t.group = group; val w = Web(a.look(), t); t.web = w; t.apply(w); a.add(t, true); (m.obj as WebView.WebViewTransport).webView = w; m.sendToTarget(); return true
        }
        override fun onCloseWindow(v: WebView) { if (popup) a.close(this@Tab, false) }
        override fun onShowCustomView(v: View, c: CustomViewCallback) = a.full(v, c)
        override fun onHideCustomView() = a.unfull()
        override fun onConsoleMessage(m: ConsoleMessage): Boolean { said.addLast("${when (m.messageLevel()) { ConsoleMessage.MessageLevel.ERROR -> "✕"; ConsoleMessage.MessageLevel.WARNING -> "!"; else -> "›" }} ${m.message()}" + if (m.lineNumber() > 0) "  (${m.sourceId().substringAfterLast('/').take(40)}:${m.lineNumber()})" else ""); if (said.size > 300) said.removeFirst(); return true }
        override fun onShowFileChooser(v: WebView, c: ValueCallback<Array<Uri>>, p: FileChooserParams) = a.files(c, p)
        override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        override fun onPermissionRequest(r: PermissionRequest) = a.wants(this@Tab, r)
        override fun onGeolocationPermissionsShowPrompt(o: String, c: GeolocationPermissions.Callback) = a.place(this@Tab, o, c)
    }
    companion object { /** Sites that turned out to have no secure version, and sites with a bad certificate the user opened anyway. Forgotten when the browser ends. */ val PLAIN = HashSet<String>(); val TRUSTED = HashSet<String>() }
}

/** The page itself, with pulling down to load again and sound that may go on. */
@SuppressLint("ViewConstructor") class Web(c: Context, val t: Tab) : WebView(c) {
    var stay = false; private var startY = -1f; private var pulled = 0f; private var top = false; private val far = c.dpf(110)
    init {
        webViewClient = t.Client(); webChromeClient = t.Chrome(); isFocusable = true; isFocusableInTouchMode = true; setBackgroundColor(if (t.a.night()) 0xFF14181C.toInt() else -1)
        setDownloadListener { u, ua, cd, mime, n -> t.a.download(t, u, ua, cd, mime, n) }
        setOnCreateContextMenuListener { _, _, _ -> t.a.held(t, hitTestResult) }
        if (Start.hidden) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    }
    override fun onWindowVisibilityChanged(v: Int) = super.onWindowVisibilityChanged(if (stay) View.VISIBLE else v)
    override fun onOverScrolled(x: Int, y: Int, cx: Boolean, cy: Boolean) { super.onOverScrolled(x, y, cx, cy); if (cy && y == 0) top = true }
    override fun onScrollChanged(l: Int, y: Int, ol: Int, oy: Int) { super.onScrollChanged(l, y, ol, oy); if (y > 0) top = false; t.a.scrolled(t, y, y - oy) }
    @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { t.a.touched(t); startY = if (scrollY == 0) e.y else -1f; pulled = 0f; top = false }
            MotionEvent.ACTION_POINTER_DOWN -> startY = -1f
            MotionEvent.ACTION_MOVE -> if (startY >= 0 && top && P.b("pull")) { pulled = ((e.y - startY) / far / 1.6f).coerceIn(0f, 1f); t.a.pull(pulled) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (pulled >= 1f && e.actionMasked == MotionEvent.ACTION_UP) { Pearl.tick(this, true); reload() }; if (pulled > 0) t.a.pull(0f); pulled = 0f; startY = -1f }
        }
        return super.onTouchEvent(e)
    }
}

/** Little pictures of sites, kept so lists are not grey. */
object Icons {
    private val mem = android.util.LruCache<String, Bitmap>(200); private val dir get() = File(Start.me.cacheDir, "icons").apply { mkdirs() }
    private fun f(h: String) = File(dir, h.replace(Regex("[^a-z0-9.-]"), "_") + ".png")
    fun get(u: String): Bitmap? { val h = host(u); if (h.isEmpty()) return null; return mem.get(h) ?: f(h).takeIf { it.exists() }?.let { android.graphics.BitmapFactory.decodeFile(it.path) }?.also { mem.put(h, it) } }
    fun put(u: String, b: Bitmap) { val h = host(u); if (h.isEmpty() || b.width < 8) return; val old = mem.get(h); if (old != null && old.width > b.width) return; mem.put(h, b); if (!Start.hidden) Native.run({ f(h).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }) {} }
}
/** The user's own scripts. */
class Script(val id: String, val code: String, val on: Boolean)
object Scripts {
    private var list: List<Script>? = null
    fun all(): List<Script> = list ?: runCatching { JSONArray(P.data("scripts") ?: "[]").objects().map { Script(it.getString("i"), it.getString("c"), it.optBoolean("on", true)) } }.getOrDefault(emptyList()).also { list = it }
    fun put(s: Script) = save(all().filter { it.id != s.id } + s)
    fun drop(id: String) = save(all().filter { it.id != id })
    private fun save(l: List<Script>) { list = l; keep("scripts", JSONArray(l.map { JSONObject().put("i", it.id).put("c", it.code).put("on", it.on) }).toString()) }
}
/** Lends pictures that this app made to the app the user sends them to. */
class Lend : android.content.ContentProvider() {
    override fun onCreate() = true
    private fun file(u: Uri): File { val d = File(context!!.cacheDir, "lend").canonicalFile; val f = File(d, u.lastPathSegment ?: "").canonicalFile; if (f.parentFile != d || !f.isFile) throw java.io.FileNotFoundException(); return f }
    override fun openFile(u: Uri, m: String): android.os.ParcelFileDescriptor = android.os.ParcelFileDescriptor.open(file(u), android.os.ParcelFileDescriptor.MODE_READ_ONLY)
    override fun getType(u: Uri) = if (u.path.orEmpty().endsWith(".html")) "text/html" else "image/png"
    override fun query(u: Uri, p: Array<String>?, s: String?, b: Array<String>?, o: String?): android.database.Cursor { val f = file(u); val c = p ?: arrayOf("_display_name", "_size"); return android.database.MatrixCursor(c).apply { addRow(c.map { when (it) { "_display_name" -> f.name; "_size" -> f.length(); else -> null } }) } }
    override fun insert(u: Uri, v: android.content.ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: android.content.ContentValues?, s: String?, a: Array<String>?) = 0
    companion object { fun send(c: Context, name: String, type: String, w: (java.io.OutputStream) -> Unit) { val f = File(File(c.cacheDir, "lend").apply { mkdirs() }, name); f.outputStream().use(w); val u = Uri.parse("content://com.expstudio.atlarilic.aluminium.lend/${Uri.encode(name)}")
        c.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = android.content.ClipData.newRawUri("", u) }, "Send").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}
