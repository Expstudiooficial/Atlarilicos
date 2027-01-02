package com.expstudio.atlarilic.macros

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.net.LocalServerSocket
import android.os.*
import android.view.*
import com.expstudio.atlarilic.kit.Grip
import com.expstudio.atlarilic.kit.Tree
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * The part of Atlarilic OS that may touch the screen for you. Init starts it with the rights of Android's own shell,
 * no more, and it answers only apps that are part of the system image. It never runs text it is given as a command.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi", "SoonBlockedPrivateApi")
object Crew {
    private lateinit var ctx: Context
    private val screens = ConcurrentHashMap<Int, VirtualDisplay>(); private val jobs = ConcurrentHashMap<Int, Play>(); private var next = 1
    private var tape: Tape? = null

    @JvmStatic fun main(a: Array<String>) {
        if (Looper.getMainLooper() == null) Looper.prepareMainLooper()
        ctx = Shell(system())
        // "-" reads questions from the keyboard, one per line. Only someone with an adb shell, who has these rights anyway, can do that.
        if (a.firstOrNull() == "-") Thread { generateSequence(::readLine).filter { it.startsWith("{") }.forEach { println(call(JSONObject(it), null)) }; System.exit(0) }.start() else Thread(::doorbell, "doorbell").start()
        Looper.loop()
    }
    /** A context that says who we really are: Android's shell. */
    private class Shell(b: Context) : ContextWrapper(b) {
        override fun getPackageName() = "com.android.shell"
        override fun getOpPackageName() = "com.android.shell"
        override fun getAttributionSource(): AttributionSource = AttributionSource.Builder(2000).setPackageName("com.android.shell").build()
        override fun getApplicationContext(): Context = this
        override fun createPackageContext(n: String, f: Int): Context = this
        override fun getSystemService(n: String): Any? { val s = super.getSystemService(n); if (s != null && (n == Context.CLIPBOARD_SERVICE || n == Context.ACTIVITY_SERVICE)) runCatching { s.javaClass.getDeclaredField("mContext").apply { isAccessible = true }.set(s, this) }; return s }
    }
    private fun system(): Context {
        val c = Class.forName("android.app.ActivityThread"); val t = c.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        c.getDeclaredField("sCurrentActivityThread").apply { isAccessible = true }.set(null, t); c.getDeclaredField("mSystemThread").apply { isAccessible = true }.setBoolean(t, true)
        return c.getDeclaredMethod("getSystemContext").invoke(t) as Context
    }

    // --- who may ask ---
    /** Only packages that ship in the read-only system image, under our name. */
    private fun trusted(uid: Int): String? = ctx.packageManager.getPackagesForUid(uid)?.firstOrNull { p -> p.startsWith("com.expstudio.atlarilic.") && runCatching { ctx.packageManager.getApplicationInfo(p, 0).run { flags and ApplicationInfo.FLAG_SYSTEM != 0 && sourceDir.startsWith("/system/priv-app/Atlarilic") } }.getOrDefault(false) }
    /** Apps ring here to be handed the real connection. The answer goes to the package's own door, never back down this line. */
    private fun doorbell() {
        val s = LocalServerSocket(Grip.BELL)
        while (true) runCatching { s.accept().use { c -> val p = trusted(c.peerCredentials.uid) ?: return@use; hand(p, c.peerCredentials.uid / 100_000); c.outputStream.write(1) } }.onFailure { SystemClock.sleep(200) }
    }
    private fun hand(pkg: String, user: Int) {
        val am = Class.forName("android.app.ActivityManager").getDeclaredMethod("getService").invoke(null)!!; val token = Binder(); val name = "$pkg.grip"
        val h = am.javaClass.getMethod("getContentProviderExternal", String::class.java, Int::class.java, IBinder::class.java, String::class.java).invoke(am, name, user, token, "crew") ?: return
        try {
            val p = h.javaClass.getField("provider").apply { isAccessible = true }.get(h)!!; val x = Bundle().apply { putBinder("grip", door) }
            p.javaClass.getMethod("call", AttributionSource::class.java, String::class.java, String::class.java, String::class.java, Bundle::class.java).invoke(p, ctx.attributionSource, name, "grip", null, x)
        } finally { runCatching { am.javaClass.getMethod("removeContentProviderExternalAsUser", String::class.java, IBinder::class.java, Int::class.java).invoke(am, name, token, user) } }
    }
    private val door = object : Binder() {
        override fun onTransact(code: Int, d: Parcel, r: Parcel?, flags: Int): Boolean {
            if (code != 1) return super.onTransact(code, d, r, flags)
            val uid = getCallingUid(); d.enforceInterface(Grip.NAME)
            val out = if (trusted(uid) == null) JSONObject().put("error", "not allowed") else { val q = d.readString() ?: "{}"; val s = if (d.readInt() == 1) Surface.CREATOR.createFromParcel(d) else null; val who = d.readStrongBinder(); val id = clearCallingIdentity(); try { call(JSONObject(q), s, who) } finally { restoreCallingIdentity(id) } }
            r?.writeNoException(); r?.writeString(out.toString()); return true
        }
    }

    // --- what it can do ---
    fun call(q: JSONObject, s: Surface?, who: IBinder? = null): JSONObject = try { if (q.getString("m") in LEASHED && who != null) leash(who); JSONObject().put("ok", answer(q, s) ?: JSONObject.NULL) } catch (e: Throwable) { val c = generateSequence(e) { it.cause }.last(); JSONObject().put("error", c.message ?: c.javaClass.simpleName) }
    private val leashed = java.util.Collections.newSetFromMap(java.util.WeakHashMap<IBinder, Boolean>())
    private val LEASHED = setOf("play", "ui", "mirror")
    /** If the app that started a macro dies, its macros stop. The same goes for what Atla sees. */
    private fun leash(b: IBinder) { if (leashed.add(b)) b.linkToDeath({ leashed.remove(b); blind(); jobs.values.toList().forEach { it.off = true; it.interrupt(); jobs.remove(it.id) } }, 0) }
    private var held = 0L
    private fun answer(q: JSONObject, s: Surface?): Any? = when (val m = q.getString("m")) {
        "ping" -> "Crew"
        // Touch and keys
        "tap" -> { val (x, y) = point(q); touch(q.optInt("display"), q.optLong("hold", 40), listOf(x to y)) }
        "swipe" -> touch(q.optInt("display"), q.optLong("time", 300), listOf(q.getDouble("x").toFloat() to q.getDouble("y").toFloat(), q.getDouble("x2").toFloat() to q.getDouble("y2").toFloat()))
        // One finger on a live picture of a screen
        "finger" -> { val a = q.getInt("a"); val d = q.optInt("display"); if (a == 0) held = SystemClock.uptimeMillis(); val (x, y) = point(q); motion(held, a, d, listOf(Triple(0, x, y)), size(d)); null }
        // The phone as a mouse for another screen
        "mouse" -> { val (x, y) = point(q); mouse(q.getInt("display"), q.getString("do"), x, y, q.optDouble("v", 0.0).toFloat(), q.optDouble("h", 0.0).toFloat()); null }
        "key" -> key(q.getInt("code"), q.optInt("display"), q.optLong("hold", 40))
        "text" -> text(q.getString("text"), q.optInt("display"))
        // Recording and playing
        "record" -> { tape?.stop(); tape = Tape(size(0)).also { it.start() }; null }
        "record.stop" -> tape?.stop().also { tape = null } ?: JSONArray()
        "mark" -> mark(q.getDouble("x").toFloat(), q.getDouble("y").toFloat())
        "play" -> { val id = next++; jobs[id] = Play(id, q.getJSONArray("steps"), q.optInt("display"), q.optDouble("speed", 1.0), q.optInt("loops", 1), q.optLong("gap")).also { it.start() }; id }
        "play.state" -> JSONObject().also { o -> jobs.values.forEach { o.put("${it.id}", JSONObject().put("round", it.round).put("on", it.isAlive).put("error", it.error ?: "").put("display", it.display)) } }
        "play.stop" -> { val id = q.optInt("id"); (if (id == 0) jobs.values.toList() else listOfNotNull(jobs[id])).forEach { it.off = true; it.interrupt(); jobs.remove(it.id) }; null }
        // Screens nobody has to look at
        "screen.new" -> { val z = size(0); screen(q.optString("name", "Background"), q.optInt("w", z.first), q.optInt("h", z.second), q.optInt("dpi", ctx.resources.displayMetrics.densityDpi), s) }
        "screen.show" -> { val id = q.getInt("display"); val d = screens[id] ?: error("That screen is closed"); d.surface = s ?: sink(id); null }
        "screen.close" -> { val d = q.getInt("display"); jobs.values.filter { it.display == d }.forEach { it.off = true; it.interrupt(); jobs.remove(it.id) }; tasks().filter { it.display == d }.forEach { t -> runCatching { run("cmd", "activity", "display", "move-stack", "${t.id}", "0") } }; screens.remove(d)?.release(); sinks.remove(d)?.close(); null }
        "screens" -> JSONArray(screens.map { (id, d) -> JSONObject().put("display", id).put("name", d.display.name).put("size", size(id).let { JSONArray().put(it.first).put(it.second) }).put("tasks", JSONArray(tasks().filter { it.display == id }.map { it.json() })) })
        "open" -> { val c = q.getString("app"); require(Regex("[\\w.]+/[\\w.$]+").matches(c)) { "Not an app name" }; run("cmd", "activity", "start-activity", "--display", "${q.optInt("display")}", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER", "-f", "0x10200000", "-n", c) }
        "move" -> { run("cmd", "activity", "display", "move-stack", "${q.getInt("task")}", "${q.getInt("display")}"); null }
        "tasks" -> JSONArray(tasks().map { it.json() })
        "size" -> { val w = q.getInt("w"); val h = q.getInt("h"); if (w == 0) run("cmd", "window", "size", "reset") else { require(w in 400..8000 && h in 400..8000) { "That size does not work" }; run("cmd", "window", "size", "${w}x$h") }; null }
        // Keeps the picture turned one way, 0 to 3 quarter turns, or lets it follow the phone again.
        "hold" -> { val t = q.getInt("turn"); if (t < 0) run("cmd", "window", "user-rotation", "free") else { require(t in 0..3) { "That turn does not work" }; run("cmd", "window", "user-rotation", "lock", "$t") }; null }
        "density" -> { val d = q.getInt("dpi"); if (d == 0) run("cmd", "window", "density", "reset") else { require(d in 120..640) { "That size does not work" }; run("cmd", "window", "density", "$d") }; null }
        "front" -> { run("cmd", "activity", "task", "focus", "${q.getInt("task")}"); null }
        "place" -> { run("cmd", "activity", "task", "resize", "${q.getInt("task")}", "${q.getInt("l")}", "${q.getInt("t")}", "${q.getInt("r")}", "${q.getInt("b")}"); null }
        "end" -> { val am = Class.forName("android.app.ActivityTaskManager").getDeclaredMethod("getService").invoke(null)!!; am.javaClass.getMethod("removeTask", Int::class.java).invoke(am, q.getInt("task")); null }
        // Android's own switches
        // What Atla sees: the screen as moving pictures into its own window, and the names of what can be pressed. Protected windows stay black.
        "mirror" -> { val w = q.getInt("w"); val h = q.getInt("h"); require(w in 100..2600 && h in 100..2600 && s != null) { "That size does not work" }; mirror?.release(); mirror = dm.createVirtualDisplay("Atla", w, h, 160, s, 1 or 16) ?: error("Android refused the picture of the screen"); null }
        "ui" -> { val (w, h) = size(0); val u = eyes(); if (Build.VERSION.SDK_INT >= 34) u.clearCache(); Tree.read(u.windows, u.rootInActiveWindow, w, h, "com.expstudio.atlarilic.fathom") }
        "ui.type" -> { val (w, h) = size(0); val x = q.getDouble("x"); Tree.type(eyes().rootInActiveWindow, if (x < 0) -1 else (x * w).toInt(), (q.getDouble("y") * h).toInt(), q.getString("text").take(8000), q.optBoolean("add")) }
        "ui.enter" -> Tree.enter(eyes().rootInActiveWindow)
        "ui.close" -> { blind(); null }
        "setting" -> { val n = space(q); val k = word(q, "key"); if (q.isNull("value")) run("cmd", "settings", "delete", n, k) else run("cmd", "settings", "put", n, k, q.getString("value")); null }
        "settings" -> run("cmd", "settings", "list", space(q))
        "flag" -> { val n = word(q, "space"); val k = word(q, "key"); if (q.isNull("value")) run("cmd", "device_config", "delete", n, k) else run("cmd", "device_config", "put", n, k, q.getString("value")); null }
        "stop" -> { run("cmd", "activity", "force-stop", word(q, "app")); null }
        "idle" -> { run("cmd", "deviceidle", "whitelist", (if (q.getBoolean("on")) "+" else "-") + word(q, "app")); null }
        "op" -> { run("cmd", "appops", "set", word(q, "app"), word(q, "op"), word(q, "mode")); null }
        "grant" -> { run("cmd", "package", if (q.getBoolean("on")) "grant" else "revoke", word(q, "app"), word(q, "permission")); null }
        "compile" -> run("cmd", "package", "compile", "-m", "speed-profile", "-f", word(q, "app"))
        "night" -> { run("cmd", "uimode", "night", if (q.getBoolean("on")) "yes" else "no"); null }
        "look" -> { val k = q.getString("what"); run(*(LOOK[k] ?: error("No such report")).toTypedArray(), limit = q.optInt("limit", 400_000)) }
        // PyCmd and Maker are the only apps of the system that may go. The others would leave holes.
        "app.remove", "app.back" -> { val p = word(q, "app"); require(p.startsWith("com.expstudio.pycmd") || p == "com.expstudio.maker") { "This app is part of the system and stays" }; 
            // Android 17 lets only root uninstall an app that came with the system. Emptied and switched off it is just as gone: no icon, no data, never runs.
            if (m == "app.remove") { run("cmd", "package", "clear", "--user", "0", p); run("cmd", "package", "disable-user", "--user", "0", p) } else run("cmd", "package", "enable", "--user", "0", p) }
        // Google's services, both parts at once. Nothing else is switched here.
        "google" -> { val on = q.getBoolean("on"); for (p in listOf("com.google.android.gms", "com.android.vending")) if (on) run("cmd", "package", "enable", "--user", "0", p) else run("cmd", "package", "disable-user", "--user", "0", p); null }
        // The phone's own switches, by name.
        "radio" -> { val on = q.getBoolean("on"); val s = if (on) "enable" else "disable"
            when (q.getString("what")) { "wifi" -> run("svc", "wifi", s); "data" -> run("svc", "data", s); "bluetooth" -> run("cmd", "bluetooth_manager", s); "plane" -> run("cmd", "connectivity", "airplane-mode", s); "quiet" -> run("cmd", "notification", "set_dnd", if (on) "priority" else "off"); "saver" -> run("cmd", "power", "set-mode", if (on) "1" else "0"); else -> error("No such switch") }; null }
        "power.off" -> { run("svc", "power", "shutdown"); null }
        "power.restart" -> { run("svc", "power", "reboot"); null }
        else -> error("Crew does not know $m")
    }
    /** Reports for the debugging page. A fixed list, so nobody can slip a command in. */
    private val LOOK = mapOf(
        "log" to listOf("logcat", "-d", "-v", "threadtime", "-t", "1500"), "crash" to listOf("logcat", "-d", "-b", "crash", "-v", "threadtime", "-t", "600"), "top" to listOf("top", "-b", "-n", "1", "-m", "40", "-o", "PID,%CPU,%MEM,RES,ARGS"),
        "memory" to listOf("dumpsys", "-t", "20", "meminfo", "-s"), "battery" to listOf("dumpsys", "battery"), "heat" to listOf("dumpsys", "thermalservice"), "disk" to listOf("df", "-h"), "frames" to listOf("dumpsys", "gfxinfo"), "ps" to listOf("ps", "-A", "-n", "-o", "UID,PID,NAME"), "sensors" to listOf("dumpsys", "sensorservice"),
        "network" to listOf("dumpsys", "-t", "10", "connectivity", "--short"), "wakeups" to listOf("dumpsys", "alarm"), "props" to listOf("getprop"), "processes" to listOf("dumpsys", "-t", "20", "activity", "processes"), "log.clear" to listOf("logcat", "-b", "all", "-c"))
    private fun word(q: JSONObject, k: String) = q.getString(k).also { require(Regex("[\\w.:/-]{1,200}").matches(it) && !it.startsWith("-")) { "$k is not a valid name" } }
    private fun space(q: JSONObject) = q.getString("space").also { require(it in setOf("system", "secure", "global")) { "No such group" } }
    private fun run(vararg c: String, limit: Int = 200_000): String {
        val p = ProcessBuilder(*c).redirectErrorStream(true).start(); p.outputStream.close(); Thread { if (!p.waitFor(30, TimeUnit.SECONDS)) p.destroy() }.start()
        val t = p.inputStream.bufferedReader().use { r -> val b = StringBuilder(); val x = CharArray(8192); while (true) { val n = r.read(x); if (n < 0) break; if (b.length < limit) b.append(x, 0, n) }; b.toString() }
        if (p.waitFor() != 0) error(t.trim().lines().lastOrNull { it.isNotBlank() }?.take(300) ?: "${c[0]} did not work"); return t
    }

    private class Task(val id: Int, val display: Int, val app: String, val seen: Boolean, val mode: Int, val box: android.graphics.Rect?) { fun json(): JSONObject = JSONObject().put("task", id).put("display", display).put("app", app).put("seen", seen).put("mode", mode).put("box", box?.let { JSONArray(listOf(it.left, it.top, it.right, it.bottom)) }) }
    private fun tasks(): List<Task> {
        val am = Class.forName("android.app.ActivityTaskManager").getDeclaredMethod("getService").invoke(null)!!; val m = am.javaClass.methods.first { it.name == "getTasks" }
        val r = m.invoke(am, *m.parameterTypes.mapIndexed { i, t -> if (t == Int::class.java) (if (i == 0) 60 else -1) else false }.toTypedArray()) as List<*>
        return r.mapNotNull { t -> val c = t!!.javaClass; fun f(n: String) = generateSequence<Class<*>>(c) { it.superclass }.firstNotNullOfOrNull { k -> runCatching { k.getDeclaredField(n).apply { isAccessible = true } }.getOrNull() }?.get(t)
            val b = f("baseActivity") as? android.content.ComponentName ?: return@mapNotNull null; val w = runCatching { f("configuration")!!.let { it.javaClass.getField("windowConfiguration").get(it)!! } }.getOrNull()
            Task(f("taskId") as Int, f("displayId") as Int, b.flattenToShortString(), f("isVisible") as? Boolean ?: false, w?.let { runCatching { it.javaClass.getMethod("getWindowingMode").invoke(it) as Int }.getOrNull() } ?: 0, w?.let { runCatching { it.javaClass.getMethod("getBounds").invoke(it) as android.graphics.Rect }.getOrNull() }) }
    }

    // --- Atla's eyes ---
    private var mirror: VirtualDisplay? = null; private var ua: android.app.UiAutomation? = null
    /** Android's own way to read the screen for tests, in a form that leaves the phone's accessibility services running. */
    @Synchronized private fun eyes(): android.app.UiAutomation { ua?.let { return it }
        val c = Class.forName("android.app.UiAutomationConnection").getDeclaredConstructor().apply { isAccessible = true }.newInstance(); val l = HandlerThread("eyes").apply { start() }.looper
        val k = android.app.UiAutomation::class.java.declaredConstructors.first { it.parameterTypes.size == 2 && it.parameterTypes[0] == Looper::class.java }.apply { isAccessible = true }
        val u = k.newInstance(l, c) as android.app.UiAutomation; android.app.UiAutomation::class.java.getDeclaredMethod("connect", Int::class.java).apply { isAccessible = true }.invoke(u, android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        u.serviceInfo = u.serviceInfo.apply { flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        ua = u; SystemClock.sleep(200); return u }
    @Synchronized private fun blind() { mirror?.release(); mirror = null; ua?.let { u -> runCatching { android.app.UiAutomation::class.java.getDeclaredMethod("disconnect").apply { isAccessible = true }.invoke(u) } }; ua = null }

    // --- screens ---
    private val dm by lazy { DisplayManager::class.java.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(ctx) }
    fun size(display: Int): Pair<Int, Int> { val p = android.graphics.Point(); @Suppress("DEPRECATION") (dm.getDisplay(display) ?: error("That screen is closed")).getRealSize(p); return p.x to p.y }
    /** Public, trusted, with a focus and a wake state of its own, so apps on it stay awake while you use another. */
    private fun screen(name: String, w: Int, h: Int, dpi: Int, s: Surface?): Int {
        require(w in 100..4096 && h in 100..4096 && dpi in 72..800) { "That size does not work" }
        val d = dm.createVirtualDisplay(name, w, h, dpi, s, 1 or 2 or 8 or (1 shl 6) or (1 shl 7) or (1 shl 10) or (1 shl 11) or (1 shl 12) or (1 shl 14)) ?: error("Android refused the screen"); val id = d.display.displayId
        screens[id] = d; if (s == null) d.surface = sink(id, w, h); return id
    }
    /** Without somewhere to draw, Android treats a screen as off. This takes the pictures and throws them away. */
    private fun sink(id: Int, w: Int = size(id).first, h: Int = size(id).second): Surface = sinks.getOrPut(id) { android.media.ImageReader.newInstance(w, h, 1, 2).also { r -> r.setOnImageAvailableListener({ it.acquireLatestImage()?.close() }, drain) } }.surface
    private val drain by lazy { Handler(HandlerThread("sink").apply { start() }.looper) }
    private val sinks = ConcurrentHashMap<Int, android.media.ImageReader>()

    // --- input ---
    private val im by lazy { Class.forName("android.hardware.input.InputManagerGlobal").getDeclaredMethod("getInstance").invoke(null)!! }
    private val put by lazy { im.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.java) }
    private val on by lazy { InputEvent::class.java.getMethod("setDisplayId", Int::class.java) }
    fun send(e: InputEvent, display: Int): Boolean { on.invoke(e, display); return put.invoke(im, e, 0) as Boolean }
    /** What is under a point of the main screen, to find it again when the app moves it. Password fields are never read. */
    private fun visible(): List<android.view.accessibility.AccessibilityNodeInfo> {
        val u = eyes(); if (Build.VERSION.SDK_INT >= 34) u.clearCache(); val r = u.rootInActiveWindow ?: return emptyList(); val out = ArrayList<android.view.accessibility.AccessibilityNodeInfo>(); val q = ArrayDeque(listOf(r))
        while (q.isNotEmpty() && out.size < 1500) { val n = q.removeFirst(); if (!n.isVisibleToUser || n.isPassword) continue; out.add(n); for (i in 0 until n.childCount) n.getChild(i)?.let(q::add) }; return out
    }
    private fun label(n: android.view.accessibility.AccessibilityNodeInfo) = Triple(n.text?.toString()?.take(80).orEmpty(), n.contentDescription?.toString()?.take(80).orEmpty(), n.viewIdResourceName.orEmpty())
    fun mark(x: Float, y: Float): JSONObject? {
        val (w, h) = size(0); val px = (x * w).toInt(); val py = (y * h).toInt(); val b = android.graphics.Rect()
        val hit = visible().filter { n -> n.getBoundsInScreen(b); b.contains(px, py) && label(n).let { it.first.isNotEmpty() || it.second.isNotEmpty() || it.third.isNotEmpty() } }.minByOrNull { it.getBoundsInScreen(b); b.width().toLong() * b.height() } ?: return null
        val (t, d, id) = label(hit); return JSONObject().put("text", t).put("desc", d).put("id", id).put("app", hit.packageName?.toString().orEmpty())
    }
    fun found(m: JSONObject): Pair<Float, Float>? {
        val (w, h) = size(0); val want = Triple(m.optString("text"), m.optString("desc"), m.optString("id")); if (want.first.isEmpty() && want.second.isEmpty() && want.third.isEmpty()) return null
        val all = visible().filter { n -> val l = label(n); (want.first.isEmpty() || l.first == want.first) && (want.second.isEmpty() || l.second == want.second) && (want.third.isEmpty() || l.third == want.third) }
        val one = all.singleOrNull() ?: return null; val b = android.graphics.Rect(); one.getBoundsInScreen(b); return (b.exactCenterX() / w) to (b.exactCenterY() / h)
    }
    private fun point(q: JSONObject) = q.getDouble("x").toFloat() to q.getDouble("y").toFloat()
    /** Places are parts of the screen from 0 to 1, so a macro made on one phone fits another. */
    fun motion(down: Long, action: Int, display: Int, pts: List<Triple<Int, Float, Float>>, z: Pair<Int, Int>): Boolean {
        val pr = Array(pts.size) { MotionEvent.PointerProperties().apply { id = pts[it].first; toolType = MotionEvent.TOOL_TYPE_FINGER } }; val pc = Array(pts.size) { MotionEvent.PointerCoords().apply { x = (pts[it].second * z.first).coerceIn(0f, z.first - 1f); y = (pts[it].third * z.second).coerceIn(0f, z.second - 1f); pressure = 1f; size = 1f } }
        val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, pts.size, pr, pc, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0); return try { send(e, display) } finally { e.recycle() }
    }
    fun touch(display: Int, time: Long, path: List<Pair<Float, Float>>): Any? {
        val z = size(display); val t = SystemClock.uptimeMillis(); motion(t, 0, display, listOf(Triple(0, path[0].first, path[0].second)), z)
        var last = path[0]
        try { if (path.size == 1) Thread.sleep(time) else { val n = (time / 12).toInt().coerceAtLeast(2); for (i in 1..n) { Thread.sleep(time / n); val k = i.toFloat() / n; last = path[0].first + (path[1].first - path[0].first) * k to path[0].second + (path[1].second - path[0].second) * k; motion(t, 2, display, listOf(Triple(0, last.first, last.second)), z) } } }
        finally { motion(t, 1, display, listOf(Triple(0, last.first, last.second)), z) }
        return null
    }
    private var pressed = 0L
    /** What a mouse does. Places are parts of the screen from 0 to 1. */
    private fun mouse(display: Int, what: String, fx: Float, fy: Float, v: Float, h: Float) {
        val z = size(display); val pr = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }); val pc = arrayOf(MotionEvent.PointerCoords().apply { x = (fx * z.first).coerceIn(0f, z.first - 1f); y = (fy * z.second).coerceIn(0f, z.second - 1f); setAxisValue(MotionEvent.AXIS_VSCROLL, v); setAxisValue(MotionEvent.AXIS_HSCROLL, h) })
        fun e(action: Int, buttons: Int = 0, down: Long = SystemClock.uptimeMillis(), button: Int = 0) { val m = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 1, pr, pc, 0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0); try { if (button != 0) MotionEvent::class.java.getMethod("setActionButton", Int::class.java).invoke(m, button); send(m, display) } finally { m.recycle() } }
        fun press(b: Int) { pressed = SystemClock.uptimeMillis(); e(MotionEvent.ACTION_DOWN, b, pressed); e(MotionEvent.ACTION_BUTTON_PRESS, b, pressed, b) }
        fun release(b: Int) { e(MotionEvent.ACTION_BUTTON_RELEASE, 0, pressed, b); e(MotionEvent.ACTION_UP, 0, pressed) }
        when (what) {
            "move" -> e(MotionEvent.ACTION_HOVER_MOVE); "scroll" -> e(MotionEvent.ACTION_SCROLL); "drag" -> e(MotionEvent.ACTION_MOVE, MotionEvent.BUTTON_PRIMARY, pressed)
            "down" -> press(MotionEvent.BUTTON_PRIMARY); "up" -> release(MotionEvent.BUTTON_PRIMARY)
            "click", "right" -> { val b = if (what == "click") MotionEvent.BUTTON_PRIMARY else MotionEvent.BUTTON_SECONDARY; press(b); try { Thread.sleep(30) } finally { release(b) } }
            else -> error("Mice do not $what")
        }
    }
    fun key(code: Int, display: Int, hold: Long): Any? {
        val t = SystemClock.uptimeMillis(); fun e(a: Int) = KeyEvent(t, SystemClock.uptimeMillis(), a, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
        send(e(0), display); try { Thread.sleep(hold) } finally { send(e(1), display) }; return null
    }
    fun text(s: String, display: Int): Any? {
        val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
        for (c in s) { val ev = map.getEvents(charArrayOf(c)); if (ev == null) { paste("$c", display); continue }; ev.forEach { send(KeyEvent.changeTimeRepeat(it, SystemClock.uptimeMillis(), 0), display) }; Thread.sleep(8) }
        return null
    }
    /** Letters no keyboard event exists for, such as emoji, go through the clipboard. */
    private fun paste(s: String, display: Int) { ctx.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("", s)); Thread.sleep(30); key(KeyEvent.KEYCODE_PASTE, display, 20); Thread.sleep(60) }

    /** Plays steps in a loop until told to stop or the rounds are done. */
    class Play(val id: Int, private val steps: JSONArray, val display: Int, speed: Double, private val loops: Int, private val gap: Long) : Thread("play") {
        @Volatile var off = false; @Volatile var round = 0; @Volatile var error: String? = null; private val k = speed.coerceIn(.05, 50.0)
        private fun rest(ms: Long) { if (ms > 0) sleep(ms) }
        private fun scaled(ms: Long) = (ms / k).toLong()
        override fun run() { try { while (!off && (loops == 0 || round < loops)) { round++; for (i in 0 until steps.length()) { if (off) return; step(steps.getJSONObject(i)) }; if (loops != 1) rest(scaled(gap).coerceAtLeast(5)) } } catch (_: InterruptedException) {} catch (e: Throwable) { error = generateSequence(e) { it.cause }.last().message ?: "It stopped" } }
        private fun step(s: JSONObject) { when (s.getString("do")) {
            "tap" -> { var p = s.getDouble("x").toFloat() to s.getDouble("y").toFloat()
                // A button that moved is found again by what it says. If it cannot be told apart, the usual place is tapped.
                if (display == 0 && s.has("mark")) for (i in 0 until 4) { val f = runCatching { found(s.getJSONObject("mark")) }.getOrNull(); if (f != null) { p = f; break }; if (i < 3) rest(300) }
                touch(display, scaled(s.optLong("hold", 40)).coerceAtLeast(12), listOf(p)) }
            "swipe" -> touch(display, scaled(s.optLong("time", 300)).coerceAtLeast(30), listOf(s.getDouble("x").toFloat() to s.getDouble("y").toFloat(), s.getDouble("x2").toFloat() to s.getDouble("y2").toFloat()))
            "key" -> key(s.getInt("code"), display, scaled(s.optLong("hold", 40)).coerceAtLeast(12))
            "text" -> text(s.getString("text"), display)
            "wait" -> rest(scaled(s.getLong("ms")))
            "touches" -> replay(s.getJSONArray("events"))
        } }
        /** A recording: [ms since the start, action, finger, x, y, finger, x, y…]. */
        private fun replay(ev: JSONArray) {
            val z = size(display); val from = SystemClock.uptimeMillis(); var down = from; var held: List<Triple<Int, Float, Float>> = emptyList()
            try { for (i in 0 until ev.length()) { val e = ev.getJSONArray(i); val at = from + (e.getLong(0) / k).toLong(); rest(at - SystemClock.uptimeMillis()); if (off) return; val a = e.getInt(1)
                val p = (2 until e.length() step 3).map { Triple(e.getInt(it), e.getDouble(it + 1).toFloat(), e.getDouble(it + 2).toFloat()) }; if (a and 0xff == 100) { key(e.getInt(2), display, 30); continue }
                if (a == 0) down = SystemClock.uptimeMillis(); motion(down, a, display, p, z); held = if (a == 1) emptyList() else p } }
            // Never leave a finger down when a macro is stopped halfway.
            finally { if (held.isNotEmpty()) motion(down, MotionEvent.ACTION_CANCEL, display, held, z) }
        }
    }

    /** Listens to the real touchscreen and keyboard, and writes down what the fingers do. */
    class Tape(private val z: Pair<Int, Int>) {
        private val out = JSONArray(); private val files = ArrayList<RandomAccessFile>(); private var t0 = 0L; @Volatile private var off = false
        private class Pad(val f: File, val maxX: Int, val maxY: Int)
        /** `getevent -p` tells each device's size. */
        private fun pads(): Pair<List<Pad>, List<File>> { val t = Crew.run("getevent", "-p"); val pads = ArrayList<Pad>(); val keys = ArrayList<File>()
            for (d in t.split("add device ").drop(1)) { val f = File("/dev/input/" + Regex("/dev/input/(event\\d+)").find(d)!!.groupValues[1]); fun max(code: String) = Regex("\\b$code\\s*: value -?\\d+, min -?\\d+, max (\\d+)").find(d)?.groupValues?.get(1)?.toInt()
                val x = max("0035"); val y = max("0036"); if (x != null && y != null && x > 0 && y > 0) pads.add(Pad(f, x, y)) else if (Regex("KEY \\(0001\\):").containsMatchIn(d)) keys.add(f) }
            return pads to keys }
        fun start() { val (pads, keys) = pads(); if (pads.isEmpty()) error("No touchscreen was found"); t0 = SystemClock.uptimeMillis(); for (p in pads) read(p.f) { r, _ -> fingers(r, p) }; for (k in keys) read(k) { r, _ -> typed(r) } }
        private fun read(f: File, go: (RandomAccessFile, Unit) -> Unit) { val r = runCatching { RandomAccessFile(f, "r") }.getOrNull() ?: return; files.add(r); Thread({ runCatching { go(r, Unit) } }, "tape").apply { isDaemon = true }.start() }
        private fun events(r: RandomAccessFile, f: (type: Int, code: Int, value: Int) -> Unit) { val b = ByteArray(24 * 64); while (!off) { val n = r.read(b); if (n < 24) return; val bb = ByteBuffer.wrap(b, 0, n).order(ByteOrder.nativeOrder()); for (i in 0 until n / 24) f(bb.getShort(i * 24 + 16).toInt() and 0xffff, bb.getShort(i * 24 + 18).toInt() and 0xffff, bb.getInt(i * 24 + 20)) } }
        private fun turn(x: Float, y: Float): Pair<Float, Float> = when (@Suppress("DEPRECATION") dm.getDisplay(0).rotation) { 1 -> y to 1 - x; 2 -> 1 - x to 1 - y; 3 -> 1 - y to x; else -> x to y }
        private class Finger(var x: Float = 0f, var y: Float = 0f, var new: Boolean = true, var gone: Boolean = false)
        private fun add(a: Int, l: List<Pair<Int, Finger>>) { val e = JSONArray().put(SystemClock.uptimeMillis() - t0).put(a); for ((id, f) in l) { val (x, y) = turn(f.x, f.y); e.put(id).put(Math.round(x * 1e4) / 1e4).put(Math.round(y * 1e4) / 1e4) }; synchronized(out) { if (out.length() < 60_000) out.put(e) } }
        private fun fingers(r: RandomAccessFile, p: Pad) { var slot = 0; val f = java.util.TreeMap<Int, Finger>(); var moved = false
            events(r) { t, c, v -> if (t == 3) when (c) { 0x2f -> slot = v; 0x39 -> if (v == -1) f[slot]?.gone = true else f[slot] = Finger(); 0x35 -> f[slot]?.let { it.x = v.toFloat() / p.maxX; moved = true }; 0x36 -> f[slot]?.let { it.y = v.toFloat() / p.maxY; moved = true } } else if (t == 0 && c == 0) {
                // One report is over: say who came, who moved and who left, in the order Android expects.
                for ((id, n) in f.toList().filter { it.second.new && !it.second.gone }) { n.new = false; val l = f.toList().filter { !it.second.new }; val i = l.indexOfFirst { it.first == id }; add(if (l.size == 1) 0 else 5 or (i shl 8), l); moved = false }
                if (moved && f.values.any { !it.new && !it.gone }) add(2, f.toList().filter { !it.second.new }); moved = false
                for ((id, g) in f.toList().filter { it.second.gone }) { if (g.new) { f.remove(id); continue }; val l = f.toList().filter { !it.second.new }; val i = l.indexOfFirst { it.first == id }; add(if (l.size == 1) 1 else 6 or (i shl 8), l); f.remove(id) } } } }
        private val map by lazy { KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD) }
        private fun typed(r: RandomAccessFile) = events(r) { t, c, v -> if (t == 1 && v == 1) KEYS[c]?.let { k -> synchronized(out) { out.put(JSONArray().put(SystemClock.uptimeMillis() - t0).put(100).put(k)) } } }
        fun stop(): JSONArray { off = true; files.forEach { runCatching { it.close() } }; return synchronized(out) { val a = ArrayList<JSONArray>(); for (i in 0 until out.length()) a.add(out.getJSONArray(i)); JSONArray(a.sortedBy { it.getLong(0) }) } }
        private companion object {
            /** Linux key numbers to Android's. */
            val KEYS: Map<Int, Int> = HashMap<Int, Int>().apply { "1234567890".forEachIndexed { i, c -> put(2 + i, KeyEvent.KEYCODE_0 + (c - '0')) }; for ((from, s) in listOf(16 to "QWERTYUIOP", 30 to "ASDFGHJKL", 44 to "ZXCVBNM")) s.forEachIndexed { i, c -> put(from + i, KeyEvent.KEYCODE_A + (c - 'A')) }
                put(14, 67); put(15, 61); put(28, 66); put(57, 62); put(1, 111); put(12, 69); put(13, 70); put(51, 55); put(52, 56); put(53, 76); put(39, 74); put(40, 75); put(103, 19); put(108, 20); put(105, 21); put(106, 22); put(42, 59); put(29, 113); put(158, 4) }
        }
    }
}
