package com.expstudio.atlarilic.fathom

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Base64
import android.view.accessibility.AccessibilityEvent
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

fun Context.glass(): Point = Point().also { @Suppress("DEPRECATION") getSystemService(DisplayManager::class.java).getDisplay(0).getRealSize(it) }

/** The last moments of the screen, as a film of single pictures with their times. Nothing of it is ever saved. */
class Film {
    private val roll = ArrayDeque<Pair<Long, Bitmap>>()
    @Synchronized fun add(b: Bitmap) { roll.addLast(SystemClock.elapsedRealtime() to b); while (roll.size > 12) roll.removeFirst() }
    @Synchronized fun clear() = roll.clear()
    val empty @Synchronized get() = roll.isEmpty()
    @get:Synchronized val size: Pair<Int, Int> get() = roll.lastOrNull()?.second?.let { it.width to it.height } ?: (0 to 0)
    /** The newest picture, and up to [n] in all, spread over the time since [since]. */
    @Synchronized private fun pick(n: Int, since: Long): List<Pair<Long, Bitmap>> { val last = roll.lastOrNull() ?: return emptyList(); val l = roll.filter { it.first >= since && it.second.width == last.second.width }; if (n < 2 || l.size < 2) return listOf(last); val k = minOf(n, l.size); return List(k) { l[it * (l.size - 1) / (k - 1)] } }
    fun tell(n: Int, since: Long, raw: Boolean): JSONArray { val now = SystemClock.elapsedRealtime(); val l = pick(n, since)
        return JSONArray().also { a -> l.forEachIndexed { i, (t, b) -> a.put(JSONObject().put("data", if (raw) colours(b) else jpeg(b)).put("ago", if (i == l.size - 1) 0.0 else (now - t) / 1000.0)) } } }
    private fun jpeg(b: Bitmap) = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 62, it) }.toByteArray().let { Base64.encodeToString(it, Base64.NO_WRAP) }
    private fun colours(b: Bitmap): String { val p = IntArray(b.width * b.height); b.getPixels(p, 0, b.width, 0, 0, b.width, b.height); val o = ByteArray(p.size * 3); for (i in p.indices) { o[i * 3] = (p[i] shr 16).toByte(); o[i * 3 + 1] = (p[i] shr 8).toByte(); o[i * 3 + 2] = p[i].toByte() }; return "rgb:${b.width}:${b.height}:" + Base64.encodeToString(o, Base64.NO_WRAP) }
}

/** How Atla sees and uses a phone. On Atlarilic OS the system helps, elsewhere a service that the person switches on. */
abstract class Body(val c: Context) {
    val film = Film()
    open val name = ""
    abstract fun start(long: Int); abstract fun end()
    abstract fun ui(): JSONObject
    /** Makes sure the newest moment is on the film. */
    abstract fun shoot()
    abstract fun tap(x: Double, y: Double, hold: Boolean); abstract fun swipe(a: JSONObject)
    abstract fun type(x: Double, y: Double, text: String, add: Boolean); abstract fun enter(); abstract fun key(k: String)
    open fun open(go: String) { c.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(android.content.ComponentName.unflattenFromString(go)).addFlags(0x10200000)) }
    abstract fun close(pkg: String): String
    abstract fun switch(what: String, v: Int)
    companion object {
        fun here(c: Context): Body? = if (Grip.here) Hand(c) else Eyes.now?.let { Look(it) }
    }
}

/** On Atlarilic OS: through Crew, the part of the system that may press and type. */
class Hand(c: Context) : Body(c) {
    @Volatile private var reader: ImageReader? = null; private var long = 1170; private var shape = Point(); private val work = HandlerThread("film").apply { start() }; private val h = Handler(work.looper); private var last = 0L; private var due = false
    override fun start(long: Int) { this.long = long; film.clear(); mirror() }
    private fun mirror() {
        val z = c.glass(); shape = z; val k = long / maxOf(z.x, z.y).toFloat(); val w = (z.x * k).toInt() / 2 * 2; val t = (z.y * k).toInt() / 2 * 2
        val r = ImageReader.newInstance(w, t, PixelFormat.RGBA_8888, 3); r.setOnImageAvailableListener({ take(r) }, h); val old = reader; reader = r; last = 0
        Grip.ask("mirror", "w" to w, "h" to t, surface = r.surface)
        // Closed on the film thread, never while a picture is being copied out of it: that crashed AI Chat.
        h.post { old?.close() }
    }
    /** Four pictures a second are plenty. The one that comes last is always kept. */
    private fun take(r: ImageReader) {
        if (r !== reader) return
        val wait = last + 250 - SystemClock.elapsedRealtime(); if (wait > 0) { if (!due) { due = true; h.postDelayed({ due = false; take(r) }, wait) }; return }
        val i = runCatching { r.acquireLatestImage() }.getOrNull() ?: return
        try { val p = i.planes[0]; val wide = p.rowStride / p.pixelStride; val b = Bitmap.createBitmap(wide, i.height, Bitmap.Config.ARGB_8888); b.copyPixelsFromBuffer(p.buffer); film.add(if (wide == i.width) b else Bitmap.createBitmap(b, 0, 0, i.width, i.height)); last = SystemClock.elapsedRealtime() } catch (_: IllegalStateException) {} finally { i.close() }
    }
    override fun shoot() { if (c.glass() != shape) { film.clear(); mirror() }; var n = 0; while (film.empty && n++ < 30) Thread.sleep(50) }
    override fun end() { runCatching { Grip.ask("ui.close") }; val r = reader; reader = null; h.post { r?.close(); film.clear() }; work.quitSafely() }
    override fun ui() = Grip.ask("ui") as JSONObject
    override fun tap(x: Double, y: Double, hold: Boolean) { Grip.ask("tap", "x" to x, "y" to y, "hold" to if (hold) 700 else 45) }
    override fun swipe(a: JSONObject) { Grip.ask("swipe", "x" to a.getDouble("x"), "y" to a.getDouble("y"), "x2" to a.getDouble("x2"), "y2" to a.getDouble("y2"), "time" to a.getInt("ms")) }
    override fun type(x: Double, y: Double, text: String, add: Boolean) { if (x >= 0) { tap(x, y, false); Thread.sleep(350) }; if (Grip.ask("ui.type", "x" to x, "y" to y.coerceAtLeast(0.0), "text" to text, "add" to add) != true) Grip.ask("text", "text" to text) }
    override fun enter() { if (Grip.ask("ui.enter") != true) Grip.ask("key", "code" to 66) }
    override fun key(k: String) { when (k) { "notifications", "quick_settings" -> Grip.ask("swipe", "x" to if (k == "notifications") .25 else .85, "y" to .001, "x2" to if (k == "notifications") .25 else .85, "y2" to .6, "time" to 250); "enter" -> enter()
        else -> Grip.ask("key", "code" to (mapOf("back" to 4, "home" to 3, "recents" to 187, "play_pause" to 85, "next_track" to 87, "previous_track" to 88, "close_keyboard" to 111)[k] ?: throw EngineError("There is no key called $k"))) } }
    override fun open(go: String) { Grip.ask("open", "app" to go) }
    override fun close(pkg: String): String { Grip.ask("stop", "app" to pkg); return "" }
    override fun switch(what: String, v: Int) { when (what) {
        "brightness" -> { Grip.ask("setting", "space" to "system", "key" to "screen_brightness_mode", "value" to "0"); Grip.ask("setting", "space" to "system", "key" to "screen_brightness", "value" to "${(v * 255 / 100).coerceIn(1, 255)}") }
        "dark_mode" -> Grip.ask("night", "on" to (v > 0))
        else -> Grip.ask("radio", "what" to (mapOf("wifi" to "wifi", "bluetooth" to "bluetooth", "do_not_disturb" to "quiet", "battery_saver" to "saver")[what] ?: throw EngineError("This phone cannot switch $what")), "on" to (v > 0)) } }
}

/** On other Androids: through the service the person switched on. */
class Look(private val s: Eyes) : Body(s) {
    private var last = 0L; private var long = 1170
    override fun start(long: Int) { this.long = long; film.clear(); s.busy = true }
    override fun end() { s.busy = false; film.clear() }
    override fun ui(): JSONObject { val z = c.glass(); return Tree.read(s.windows, s.rootInActiveWindow, z.x, z.y, c.packageName) }
    override fun shoot() { if (Build.VERSION.SDK_INT < 30) return; val wait = last + 1050 - SystemClock.elapsedRealtime(); if (wait > 0) Thread.sleep(wait); s.picture(long)?.let(film::add); last = SystemClock.elapsedRealtime() }
    private fun move(x: Double, y: Double, x2: Double, y2: Double, ms: Long) { val z = c.glass(); val p = Path().apply { moveTo((x * z.x).toFloat(), (y * z.y).toFloat()); if (x != x2 || y != y2) lineTo((x2 * z.x).toFloat(), (y2 * z.y).toFloat()) }
        val w = CountDownLatch(1); var ok = false; s.dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, ms)).build(), object : AccessibilityService.GestureResultCallback() { override fun onCompleted(g: GestureDescription?) { ok = true; w.countDown() }; override fun onCancelled(g: GestureDescription?) = w.countDown() }, Native.ui); w.await(ms + 2000, TimeUnit.MILLISECONDS); if (!ok) throw EngineError("Android stopped the touch") }
    override fun tap(x: Double, y: Double, hold: Boolean) = move(x, y, x, y, if (hold) 750 else 60)
    override fun swipe(a: JSONObject) = move(a.getDouble("x"), a.getDouble("y"), a.getDouble("x2"), a.getDouble("y2"), a.getLong("ms"))
    override fun type(x: Double, y: Double, text: String, add: Boolean) { if (x >= 0) { tap(x, y, false); Thread.sleep(400) }; val z = c.glass(); if (!Tree.type(s.rootInActiveWindow, if (x < 0) -1 else (x * z.x).toInt(), (y * z.y).toInt(), text, add) && !Tree.type(s.rootInActiveWindow, -1, 0, text, add)) throw EngineError("This app does not let me type here") }
    override fun enter() { if (!Tree.enter(s.rootInActiveWindow)) throw EngineError("Enter does not work here. Look for a search or send button.") }
    override fun key(k: String) { val g = mapOf("back" to 1, "home" to 2, "recents" to 3, "notifications" to 4, "quick_settings" to 5)[k]; if (g != null) { s.performGlobalAction(g); return }
        if (k == "enter") return enter(); if (k == "close_keyboard") { if (s.windows.any { it.type == 2 }) s.performGlobalAction(1); return }
        val code = mapOf("play_pause" to 85, "next_track" to 87, "previous_track" to 88)[k] ?: throw EngineError("There is no key called $k"); val a = c.getSystemService(android.media.AudioManager::class.java); for (d in 0..1) a.dispatchMediaKeyEvent(android.view.KeyEvent(d, code)) }
    override fun close(pkg: String): String { s.performGlobalAction(2); Thread.sleep(600); c.getSystemService(android.app.ActivityManager::class.java).killBackgroundProcesses(pkg); return "Left the app. Only Atlarilic OS can close it completely." }
    override fun switch(what: String, v: Int) = throw EngineError("Only Atlarilic OS lets me switch this directly. Use quick_settings instead.")
}

/** Off until the person switches it on in Android's settings, and blind while Atla has nothing to do. Atlarilic OS does not need it. */
class Eyes : AccessibilityService() {
    @Volatile var busy = false
    override fun onServiceConnected() { now = this }
    override fun onUnbind(i: Intent?): Boolean { now = null; return false }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    @SuppressLint("NewApi") fun picture(long: Int): Bitmap? { if (!busy) return null; var b: Bitmap? = null; val w = CountDownLatch(1)
        takeScreenshot(0, { it.run() }, object : TakeScreenshotCallback { override fun onSuccess(r: ScreenshotResult) { runCatching { Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)?.let { f -> val s = f.copy(Bitmap.Config.ARGB_8888, false); val k = long / maxOf(s.width, s.height).toFloat(); b = if (k < 1) Bitmap.createScaledBitmap(s, (s.width * k).toInt(), (s.height * k).toInt(), true) else s }; r.hardwareBuffer.close() }; w.countDown() }; override fun onFailure(e: Int) = w.countDown() })
        w.await(3, TimeUnit.SECONDS); return b }
    companion object { @Volatile var now: Eyes? = null }
}
