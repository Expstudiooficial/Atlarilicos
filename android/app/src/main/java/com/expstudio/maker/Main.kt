package com.expstudio.maker

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.MatrixCursor
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.view.View
import android.view.WindowInsets
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.Executors

/** The part written in Rust: talks to the printer and keeps files on their way. */
object Native {
    init { System.loadLibrary("maker_printer") }
    external fun call(q: ByteArray): ByteArray
    external fun news(): ByteArray?
    external fun file(id: Long): ByteArray?
}

private const val HOME = "https://maker.localhost/"

/** One window with the same screens as on Windows. All of them are inside the app; nothing is loaded from the internet. */
class Main : Activity() {
    private lateinit var web: WebView
    private val quick = Executors.newSingleThreadExecutor() // pieces of a file stay in order
    private val slow = Executors.newCachedThreadPool()
    private var chooser: ValueCallback<Array<Uri>>? = null
    private var saving: Pair<Int, ByteArray>? = null
    private var asking: Pair<Int, String>? = null
    @Volatile private var incoming: Pair<String, Uri>? = null
    @Volatile private var ready = false
    @Volatile private var open = true

    /** Dark clock and battery on the white screens, light ones at night. */
    private fun bars() { val day = resources.configuration.uiMode and 48 != 32
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.setSystemBarsAppearance(if (day) 24 else 0, 24) else @Suppress("DEPRECATION") run { window.decorView.systemUiVisibility = if (day) 0x2010 else 0 } }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); bars() }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) WebView.setWebContentsDebuggingEnabled(true)
        web = WebView(this); setContentView(web); web.setBackgroundColor(0); bars()
        web.settings.apply { javaScriptEnabled = true; domStorageEnabled = true; allowFileAccess = false; allowContentAccess = false; setSupportZoom(false); textZoom = (100 * resources.configuration.fontScale).toInt().coerceAtMost(130) }
        web.isVerticalScrollBarEnabled = false; web.overScrollMode = View.OVER_SCROLL_NEVER
        web.setOnApplyWindowInsetsListener { v, i -> if (Build.VERSION.SDK_INT >= 30) { val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime()); (v.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { it.setMargins(b.left, b.top, b.right, b.bottom); v.layoutParams = it }; WindowInsets.CONSUMED } else i }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse = serve(r.url)
            // The page viewer runs in a process of its own. If Android ends it, the screens start again; projects are saved all the time.
            override fun onRenderProcessGone(v: WebView, d: android.webkit.RenderProcessGoneDetail): Boolean { if (open) { (v.parent as? android.view.ViewGroup)?.removeView(v); recreate() }; return true }
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = !r.url.toString().startsWith(HOME)
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(v: WebView, done: ValueCallback<Array<Uri>>, p: FileChooserParams): Boolean {
                chooser?.onReceiveValue(null); chooser = done; val pictures = p.acceptTypes.any { it.startsWith("image/") }
                return try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(if (pictures) "image/*" else "*/*"), OPEN); true } catch (e: Exception) { chooser = null; false }
            }
        }
        web.addJavascriptInterface(Host(), "MakerHost"); take(intent); web.loadUrl(HOME)
        Thread { while (open) { val n = runCatching { Native.news() }.getOrNull() ?: continue; val t = String(n); runOnUiThread { if (open) web.evaluateJavascript("window.__host(0, $t)", null) } } }.start()
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); take(i); if (ready) incoming?.let { web.evaluateJavascript("window.__file(${JSONObject.quote(it.first)}, 'incoming')", null) } }
    override fun onDestroy() { open = false; quick.shutdown(); web.destroy(); super.onDestroy() }
    @Deprecated("Simple and enough here") override fun onBackPressed() { web.evaluateJavascript("window.__back ? window.__back() : false") { if (it != "true") finishAfterTransition() } }

    /** A model from another app. */
    @Suppress("DEPRECATION") private fun take(i: Intent) {
        val u = (if (i.action == Intent.ACTION_SEND) i.getParcelableExtra(Intent.EXTRA_STREAM) else i.data) as? Uri ?: return; if (u.scheme != "content" || u.authority == "$packageName.shared") return
        val name = runCatching { contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: "Model.stl"; incoming = name to u
    }
    private fun serve(u: Uri): WebResourceResponse {
        val none = WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), ByteArrayInputStream(ByteArray(0))); if (!u.toString().startsWith(HOME)) return none
        val p = u.path!!.trimStart('/').ifEmpty { "index.html" }; val head = mapOf("Cache-Control" to "no-cache", "X-Content-Type-Options" to "nosniff")
        return try {
            if (p == "incoming") { val f = incoming ?: return none; incoming = null; return WebResourceResponse("application/octet-stream", null, 200, "OK", head, contentResolver.openInputStream(f.second)) }
            val kind = when (p.substringAfterLast('.')) { "html" -> "text/html"; "js" -> "text/javascript"; "css" -> "text/css"; "wasm" -> "application/wasm"; "webp" -> "image/webp"; else -> return none }
            WebResourceResponse(kind, if (kind.startsWith("text")) "utf-8" else null, 200, "OK", head, assets.open(p))
        } catch (e: Exception) { none }
    }
    private fun answer(id: Int, ok: Any?, error: String? = null) { val t = (if (error != null) JSONObject().put("error", error) else JSONObject().put("ok", ok ?: JSONObject.NULL)).toString(); runOnUiThread { if (open) web.evaluateJavascript("window.__host($id, $t)", null) } }

    inner class Host {
        @JavascriptInterface fun call(q: String) {
            val j = JSONObject(q); val id = j.getInt("id"); val what = j.getString("call"); val a = j.optJSONObject("with") ?: JSONObject()
            (if (what == "file.begin" || what == "file.more") quick else slow).execute { try { go(id, what, a, q) } catch (e: Throwable) { answer(id, null, "Something went wrong. Try again.") } }
        }
    }
    private fun file(a: JSONObject): Pair<String, ByteArray>? { val b = Native.file(a.getLong("file")) ?: return null; val n = (b[0].toInt() and 255 shl 8) or (b[1].toInt() and 255); return safe(String(b, 2, n)) to b.copyOfRange(2 + n, b.size) }
    private fun safe(n: String) = n.map { if (it.isISOControl() || it in "\\/:*?\"<>|") ' ' else it }.joinToString("").trim().trimStart('.').take(90).ifEmpty { "Maker.3mf" }
    private fun type(n: String) = when (n.substringAfterLast('.')) { "3mf" -> "model/3mf"; "stl" -> "model/stl"; "obj" -> "model/obj"; else -> "application/octet-stream" }

    private fun go(id: Int, what: String, a: JSONObject, q: String) {
        when (what) {
            "ready" -> { ready = true; answer(id, JSONObject().put("open", incoming?.first ?: JSONObject.NULL)) }
            "file.save" -> { val (n, b) = file(a) ?: return answer(id, null, "The file is gone. Try again."); runOnUiThread { saving?.let { answer(it.first, null) }; saving = id to b; try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, n), SAVE) } catch (e: Exception) { saving = null; answer(id, null, "There is no app to save files.") } } }
            "file.share" -> { val (n, b) = file(a) ?: return answer(id, null, "The file is gone. Try again."); val d = File(cacheDir, "shared").apply { deleteRecursively(); mkdirs() }; File(d, n).writeBytes(b); val u = Uri.Builder().scheme("content").authority("$packageName.shared").appendPath(n).build(); val i = Intent(Intent.ACTION_SEND).setType(type(n)).putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION); i.clipData = android.content.ClipData.newRawUri(n, u); runOnUiThread { startActivity(Intent.createChooser(i, n)) }; answer(id, true) }
            "printer.find", "printer.connect" -> if (allowed()) pass(id, what, q) else runOnUiThread { asking?.let { answer(it.first, null, "Allow it first.") }; asking = id to q; requestPermissions(arrayOf(NEAR), NEAR_ASK) }
            else -> pass(id, what, q)
        }
    }
    private fun pass(id: Int, what: String, q: String) {
        // Without this lock phones ignore what printers call out into the Wi-Fi.
        val lock = if (what == "printer.find") applicationContext.getSystemService(WifiManager::class.java)?.createMulticastLock("maker")?.apply { setReferenceCounted(false); runCatching { acquire() } } else null
        val r = try { JSONObject(String(Native.call(q.toByteArray()))) } finally { lock?.let { runCatching { it.release() } } }
        if (r.has("error")) answer(id, null, r.getString("error")) else answer(id, r.opt("ok"))
    }
    /** From Android 17 on, apps have to ask before they reach devices in the home network. */
    private fun allowed() = Build.VERSION.SDK_INT < 37 || checkSelfPermission(NEAR) == android.content.pm.PackageManager.PERMISSION_GRANTED
    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) { super.onRequestPermissionsResult(code, p, r); if (code == NEAR_ASK) asking?.let { (id, q) -> asking = null; if (allowed()) slow.execute { try { pass(id, JSONObject(q).getString("call"), q) } catch (e: Throwable) { answer(id, null, "Something went wrong. Try again.") } } else answer(id, null, "Maker may not reach devices in your Wi-Fi. Allow it in the settings of the app.") } }

    @Deprecated("Simple and enough here") override fun onActivityResult(code: Int, r: Int, d: Intent?) {
        val u = if (r == RESULT_OK) d?.data else null
        if (code == OPEN) { chooser?.onReceiveValue(if (u != null) arrayOf(u) else null); chooser = null }
        if (code == SAVE) { val (id, b) = saving ?: return; saving = null; if (u == null) return answer(id, null); slow.execute { try { contentResolver.openOutputStream(u, "wt")!!.use { it.write(b) }; answer(id, true) } catch (e: Exception) { answer(id, null, "The file could not be saved.") } } }
    }
    private companion object { const val OPEN = 1; const val SAVE = 2; const val NEAR_ASK = 3; const val NEAR = "android.permission.ACCESS_LOCAL_NETWORK" }
}

/** Lends one file to the app the person chose, for reading only. */
class Shared : ContentProvider() {
    private fun file(u: Uri): File { val n = u.lastPathSegment ?: throw FileNotFoundException(); val d = File(context!!.cacheDir, "shared"); val f = File(d, n); if (u.pathSegments.size != 1 || f.canonicalFile.parentFile != d.canonicalFile || !f.isFile) throw FileNotFoundException(); return f }
    override fun onCreate() = true
    override fun openFile(u: Uri, mode: String): ParcelFileDescriptor { if (mode != "r") throw FileNotFoundException(); return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY) }
    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = file(u).let { f -> val c = p?.filter { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE }?.toTypedArray() ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE); MatrixCursor(c).apply { addRow(c.map<String, Any> { if (it == OpenableColumns.SIZE) f.length() else f.name }) } }
    override fun getType(u: Uri) = when (u.lastPathSegment?.substringAfterLast('.')) { "3mf" -> "model/3mf"; "stl" -> "model/stl"; "obj" -> "model/obj"; else -> "application/octet-stream" }
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0
}
