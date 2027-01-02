package com.expstudio.atlarilic.fathom

import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.net.Uri
import android.os.*
import android.provider.AlarmClock
import android.view.*
import android.widget.*
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.LinkedBlockingQueue

/** What was said, for the pop-up. It is kept in memory only. */
object Talk {
    class Line(val who: String, val text: String)
    val lines = ArrayList<Line>(); var told: (() -> Unit)? = null; var state = ""
    fun add(who: String, text: String) { Native.ui.post { lines.add(Line(who, text)); while (lines.size > 60) lines.removeAt(0); told?.invoke() } }
    fun set(s: String) { Native.ui.post { state = s; told?.invoke() } }
}

/** Atla at work. The loop: ask the brain what is next, do it, look at the screen, and again. Stop works at every moment. */
class Atla : Service() {
    private var body: Body? = null; private var job: Thread? = null; @Volatile private var stop = false; @Volatile private var line: HttpURLConnection? = null; private var lock: PowerManager.WakeLock? = null
    private val said = LinkedBlockingQueue<Pair<Boolean, String>>(); private var since = 0L; private var spoken = false; private var voice: Voice? = null; private val skin by lazy { Skin(this) }
    override fun onBind(i: Intent?): IBinder? = null
    override fun onCreate() { super.onCreate(); P.init(this); Pearl.load(this); now = this; getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("atla", "Atla at work", NotificationManager.IMPORTANCE_LOW)); registerReceiver(off, IntentFilter(Intent.ACTION_SCREEN_OFF)) }
    private val off = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { if (working) halt("Stopped, because the screen went off.") } }
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        front("Ready"); when (i?.action) { "stop" -> halt("Stopped."); "say" -> say(i.getStringExtra("text") ?: "", i.getBooleanExtra("spoken", false), i.getStringExtra("shown")); "new" -> { halt(""); begun = false; Native.run({ Native.ask("atla.end") }) {}; Talk.lines.clear(); Talk.set(""); rest() } }; return START_NOT_STICKY }
    override fun onDestroy() { stop = true; job?.interrupt(); skin.clear(); voice?.close(); runCatching { unregisterReceiver(off) }; lock?.release(); lock = null; now = null; super.onDestroy() }
    private fun front(t: String) {
        val n = Notification.Builder(this, "atla").setSmallIcon(R.drawable.mark_fathom).setContentTitle("Atla").setContentText(t).setOngoing(true).setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, Pop::class.java), PendingIntent.FLAG_IMMUTABLE)).addAction(Notification.Action.Builder(null, "Stop", PendingIntent.getService(this, 1, Intent(this, Atla::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)).build()).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(7, n)
    }
    private fun rest() { stopForeground(STOP_FOREGROUND_REMOVE); if (!skin.card) stopSelf() }
    /** Ends whatever runs now. The thread closes what it opened. */
    fun halt(why: String) { stop = true; runCatching { line?.let { l -> Thread { runCatching { l.disconnect() } }.start() } }; if (service() == "local") runCatching { Native.ask("fathom.stop") }; job?.interrupt(); voice?.hush(); skin.pill(null); if (why.isNotEmpty() && working) Talk.add("atla", why) }
    fun reply(yes: Boolean, text: String) { said.offer(yes to text) }

    private fun say(text: String, spoken: Boolean, shown: String? = null) {
        if (text.isBlank()) return; val before = job; if (working) halt(""); this.spoken = spoken; Talk.add("me", shown ?: text.trim()); skin.hide(); voice?.hush()
        job = Thread({ runCatching { before?.join(8000) }; stop = false; said.clear(); working = true; try { work(text.trim()) } catch (_: InterruptedException) {} catch (e: Throwable) { if (!stop) end(e.message ?: "Something went wrong", false) } finally { runCatching { body?.end() }; body = null; if (Thread.currentThread() == job) { working = false; Native.ui.post { skin.pill(null); Talk.set(""); lock?.release(); lock = null; rest() } } } }, "atla").also { it.start() }
    }
    private fun show(t: String) { Talk.set(t); Native.ui.post { if (!stop) { if (body != null) skin.pill(t); front(t) } } }
    private fun work(text: String) {
        if (P.b("a_quick") && quick(text)) return
        show("Thinking"); lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "atla:work").apply { acquire(4 * 3_600_000L) }
        val s = service(); body = Body.here(this)?.also { runCatching { it.start(if (s == "local") 900 else 1170) }.onFailure { e -> runCatching { it.end() }; throw EngineError("I cannot see the screen: ${e.message}") } }
        if (!begun) { if (s == "local") Near.ready(this) { show(it) }; Native.ask("atla.begin", "setup" to setup(s)); begun = true }
        since = SystemClock.elapsedRealtime(); var step = ask("say", text, true)
        while (!stop) { if (step.has("say")) { Talk.add("atla", step.getString("say")); show(step.getString("say")) }
            step = when (step.getString("do")) {
                "http" -> net(step)
                "local" -> { show("Thinking on this phone"); Near.ready(this) { show(it) }; Native.obj("atla.think", "pictures" to P.s("a_look"), "eyes" to Near.eyes(this), "screen" to screen()) }
                "act" -> { show(step.getString("label")); val r = runCatching { true to act(step) }.getOrElse { if (it is InterruptedException) throw it; false to (it.message ?: "") }; if (stop) return; ask("did", r.second, yes = r.first) }
                "look" -> { settle(); cool(); ask("saw", "", true) }
                "confirm", "ask", "hand", "more" -> person(step)
                "done" -> return end(step.getString("text"), true)
                else -> return end(step.optString("text", "Something went wrong"), false)
            } }
    }
    /** One question to the brain, always with the screen as it is now. */
    private fun ask(m: String, text: String, full: Boolean = false, yes: Boolean = true): JSONObject {
        val b = body; if (!full || b == null) return Native.obj("atla.$m", "text" to text, "yes" to yes, "screen" to screen())
        val s = screen(); if (!s.optBoolean("shut")) runCatching { b.shoot() }; val (w, h) = b.film.size
        val shots = if (s.optBoolean("shut")) JSONArray() else b.film.tell(maxOf(films, P.i("a_pictures")), since, service() == "local"); since = SystemClock.elapsedRealtime(); films = 0
        return Native.obj("atla.$m", "text" to text, "yes" to yes, "screen" to s, "view" to listOf(w, h), "shots" to shots)
    }
    private fun screen(): JSONObject {
        val b = body ?: return JSONObject().put("app", "You cannot see or use this phone yet. If it is needed, tell the person to switch on \"Let Atla use this phone\" in Atla's settings").put("w", 1000).put("h", 2000)
        val bat = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra("level", -1) ?: -1; val now = java.text.SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", java.util.Locale.ENGLISH).format(java.util.Date()) + (if (bat >= 0) ", battery $bat%" else "")
        val shut = getSystemService(KeyguardManager::class.java).isKeyguardLocked || !getSystemService(PowerManager::class.java).isInteractive
        val o = if (shut) JSONObject().put("w", 1000).put("h", 2000) else b.ui(); val p = o.optString("pkg"); if (p.isNotEmpty()) runCatching { o.put("app", packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0))) }
        return o.put("now", now).put("shut", shut)
    }
    /** Waits until the screen has calmed down, three seconds at most. */
    private fun settle() { val b = body ?: return; Thread.sleep(450); var last = ""; for (i in 0 until 6) { if (stop) return; val n = runCatching { b.ui() }.getOrNull() ?: return; val k = n.getJSONArray("nodes").length(); val s = n.optString("pkg") + k; if (s == last && k > 0) return; last = s; Thread.sleep(380) } }
    private fun act(a: JSONObject): String {
        val k = a.getString("act"); if (k == "note") { Notes.add(a.getString("text")); return "Kept." }
        if (k == "timer" || k == "alarm") return clock(a)
        val b = body; if (k == "phone") return phone(a, b); if (k == "link") return link(a); if (k == "script") return script(a)
        if (k == "wait") { Thread.sleep((a.getDouble("seconds") * 1000).toLong()); return "" }
        b ?: throw EngineError("The person has not let you use this phone yet")
        when (k) {
            "tap" -> skin.under(a.getDouble("x"), a.getDouble("y")) { b.tap(a.getDouble("x"), a.getDouble("y"), a.getBoolean("hold")) }
            "swipe" -> skin.under(a.getDouble("x"), a.getDouble("y")) { b.swipe(a) }
            "type" -> { b.type(a.getDouble("x"), a.getDouble("y"), a.getString("text"), a.getBoolean("add")); if (a.getBoolean("enter")) { Thread.sleep(250); b.enter() } }
            "key" -> b.key(a.getString("key"))
            "open" -> { b.open(a.getString("app")); Thread.sleep(1100) }
            "close" -> return b.close(a.getString("pkg"))
            "watch" -> { val end = SystemClock.elapsedRealtime() + (a.getDouble("seconds") * 1000).toLong(); since = SystemClock.elapsedRealtime(); while (!stop && SystemClock.elapsedRealtime() < end) { b.shoot(); Thread.sleep(300) }; films = 8; return "These pictures show what happened." }
            "auto" -> return auto(a, b)
        }; return ""
    }
    /** One of the person's programs, run by the Code app. */
    private fun script(a: JSONObject): String {
        show("Running ${a.getString("name")}")
        val r = contentResolver.call(Uri.parse("content://com.expstudio.atlarilic.forge"), "tool", null, Bundle().apply { putString("name", a.getString("name")); putString("input", a.optString("input")) }) ?: return "Code is not on this phone."
        r.getString("error")?.let { return it }
        val out = r.getString("out").orEmpty().trim(); val why = r.getString("why").orEmpty()
        return (if (out.isEmpty()) "It printed nothing." else "It printed:\n$out") + if (why.isNotEmpty()) "\n($why)" else if (r.getInt("code") != 0) "\n(It ended with code ${r.getInt("code")})" else ""
    }
    private fun scripts(): List<String> = runCatching { contentResolver.call(Uri.parse("content://com.expstudio.atlarilic.forge"), "tools", null, null)?.getStringArray("names")?.toList() }.getOrNull().orEmpty()
    private var films = 0
    /** Scrolls without asking the AI each time, so an evening of Shorts costs nothing. It ends when the person goes elsewhere. */
    private fun auto(a: JSONObject, b: Body): String {
        val every = a.getLong("every") * 1000; val end = SystemClock.elapsedRealtime() + a.getLong("seconds") * 1000; var n = 0; val home = a.getString("pkg")
        while (!stop) { val left = end - SystemClock.elapsedRealtime(); if (left <= 0) break; show("Scrolling, ${if (left > 90_000) "${left / 60_000 + 1} min" else "${left / 1000} s"} left"); Thread.sleep(minOf(every, left)); if (stop || SystemClock.elapsedRealtime() >= end) break
            val at = runCatching { b.ui().optString("pkg") }.getOrDefault(home); if (at != home && at.isNotEmpty()) return "Stopped after $n times, because the person went to another app."; b.swipe(a); n++ }
        return "Scrolled $n times."
    }
    private fun clock(a: JSONObject): String { val i = if (a.getString("act") == "timer") Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, a.getInt("seconds")) else Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, a.getInt("hour")).putExtra(AlarmClock.EXTRA_MINUTES, a.getInt("minute"))
        try { startActivity(i.putExtra(AlarmClock.EXTRA_MESSAGE, a.getString("text")).putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) { throw EngineError("No clock app on this phone can do that") }; return "" }
    private fun link(a: JSONObject): String { val l = a.getString("link"); val u = if (a.getBoolean("web")) l else "https://duckduckgo.com/?q=" + Uri.encode(l); startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); Thread.sleep(1200); return "" }
    private fun phone(a: JSONObject, b: Body?): String { val v = a.getInt("value"); when (val w = a.getString("what")) {
        "volume" -> getSystemService(android.media.AudioManager::class.java).run { setStreamVolume(3, getStreamMaxVolume(3) * v / 100, 1) }
        "flashlight" -> getSystemService(android.hardware.camera2.CameraManager::class.java).run { val id = cameraIdList.firstOrNull { getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } ?: throw EngineError("This phone has no flashlight"); setTorchMode(id, v > 0) }
        else -> (b ?: throw EngineError("The person has not let you use this phone yet")).switch(w, v) }; return "" }

    private fun net(s: JSONObject): JSONObject {
        show("Thinking"); val wait = s.optLong("wait"); if (wait > 0) Thread.sleep(wait)
        val (code, text, after) = Net.ask(s) { line = it }; line = null; if (stop) throw InterruptedException()
        return Native.obj("atla.heard", "status" to code, "text" to text, "after" to after, "screen" to screen())
    }
    /** Shows a card and waits. Nothing happens without an answer. */
    private fun person(s: JSONObject): JSONObject {
        said.clear(); val kind = s.getString("do"); val t = when (kind) { "confirm" -> s.getString("title") + "?" ; else -> s.getString("text") }
        val why = s.optString("why").let { if (kind != "confirm" || it.isEmpty()) "" else if (it == "do this") "This step may be hard to undo." else "This would $it." }
        Talk.add("atla", t); show("Waiting for you"); Native.ui.post { if (!stop) skin.question(kind, t, why, s.optJSONArray("choices")?.strings() ?: emptyList()) }; if (loud()) voice().speak(t)
        val (yes, text) = said.take(); Native.ui.post { skin.hide() }; if (kind == "ask" && yes) Talk.add("me", text); Thread.sleep(if (body == null) 0 else 350)
        return ask("answer", text, yes = yes)
    }
    private fun end(t: String, ok: Boolean) { Talk.add("atla", t); val over = body != null; Native.ui.post { if (over && !Pop.shown) skin.answer(t); if (ok && loud()) voice().speak(t) } }
    private fun loud() = P.s("a_speak").let { it == "always" || it == "when_I_speak" && spoken }
    private fun voice() = voice ?: Voice(this).also { voice = it }
    fun idle() { if (!working) rest() }

    /** Timers, lights, apps and other simple things are done at once, without an AI. True if it was one of those. */
    private fun quick(text: String): Boolean {
        val bat = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.getIntExtra("level", -1) ?: -1; val now = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
        val q = Native.ask("atla.quick", "text" to text, "apps" to launchers(), "now" to now, "battery" to bat) as? JSONObject ?: return false
        if (q.getString("do") == "done") { end(q.getString("text"), true); return true }
        show(q.getString("label")); val r = runCatching { if (q.getString("act") == "open" && body == null) { startActivity(Intent(Intent.ACTION_MAIN).setComponent(ComponentName.unflattenFromString(q.getString("app"))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); "" } else act(q) }
        end(r.fold({ q.getString("done") }, { "That did not work: ${it.message ?: "Android said no"}" }), r.isSuccess); return true
    }
    /** A hot phone gets a breather between steps, before Android slows everything down by itself. */
    private fun cool() { if (Build.VERSION.SDK_INT < 29 || !P.b("a_cool")) return; val h = getSystemService(PowerManager::class.java).currentThermalStatus; if (h >= 2) { show("The phone is warm, going slower"); Thread.sleep(if (h >= 3) 4000L else 1500L) } }
    private fun launchers() = JSONArray(packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0).map { JSONObject().put("name", it.loadLabel(packageManager).toString()).put("pkg", it.activityInfo.packageName).put("go", ComponentName(it.activityInfo.packageName, it.activityInfo.name).flattenToString()) })
    private fun setup(s: String): JSONObject {
        val l = launchers()
        val about = "language ${java.util.Locale.getDefault().displayLanguage}, ${if (Grip.here) "Atlarilic OS" else "Android ${Build.VERSION.RELEASE}"}." + P.s("a_about").let { if (it.isEmpty()) "" else " About the person: $it" }
        return JSONObject().put("service", s).put("url", if (s == "own") P.s("a_url") else "").put("key", Keys.get(s)).put("model", P.data("model.$s") ?: "").put("effort", P.s("a_think")).put("steps", P.i("a_steps")).put("scripts", org.json.JSONArray(scripts())).put("ask_all", P.b("a_ask_all")).put("notes", JSONArray(Notes.all())).put("about", about).put("apps", l)
    }
    companion object {
        @Volatile var now: Atla? = null; @Volatile var working = false
        /** The talk goes on with the next question, until the person starts over. */
        @Volatile private var begun = false
        fun service() = when (P.s("a_service")) { "My_server" -> "own"; "On_this_phone" -> "local"; else -> P.s("a_service").lowercase() }
        fun send(c: Context, text: String, spoken: Boolean, shown: String? = null) { c.startForegroundService(Intent(c, Atla::class.java).setAction("say").putExtra("text", text).putExtra("spoken", spoken).putExtra("shown", shown)) }
        fun tell(c: Context, what: String) { if (what == "new") begun = false; if (now != null) c.startForegroundService(Intent(c, Atla::class.java).setAction(what)) else if (what == "new") Talk.lines.clear() }
        /** What is still missing before Atla can answer, or nothing. */
        fun lacks(c: Context): String? = when (val s = service()) { "local" -> if (Near.model(c) == null) "Atla needs Gemma 4 on this phone, or a key for another AI." else null; "own" -> if (P.s("a_url").isEmpty()) "Atla needs the address of your server." else null; else -> if (Keys.has(s)) null else "Atla needs a key for ${nice(P.s("a_service"))}." }
    }
}

object Notes { fun all(): List<String> = JSONArray(P.data("notes") ?: "[]").strings(); fun add(s: String) = P.save("notes", JSONArray((all() + s).takeLast(60)).toString()); fun drop(s: String) = P.save("notes", JSONArray(all() - s).toString()) }

/** Carries a prepared question to the chosen service and back. It follows no redirects, so a key goes only where it belongs. */
object Net {
    fun ask(s: JSONObject, open: (HttpURLConnection) -> Unit = {}): Triple<Int, String, Long> {
        val u = URL(s.getString("url")).openConnection() as HttpURLConnection; open(u)
        return try { u.instanceFollowRedirects = false; u.connectTimeout = 20_000; u.readTimeout = 180_000; val h = s.getJSONObject("headers"); h.keys().forEach { u.setRequestProperty(it, h.getString(it)) }
            if (s.has("body")) { u.requestMethod = "POST"; u.doOutput = true; u.setRequestProperty("Content-Type", "application/json"); val b = s.getString("body").toByteArray(); u.setFixedLengthStreamingMode(b.size); u.outputStream.use { it.write(b) } }
            val c = u.responseCode; val t = (if (c in 200..299) u.inputStream else u.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""; Triple(c, t, u.getHeaderField("Retry-After")?.trim()?.toLongOrNull() ?: 0) } catch (e: java.io.IOException) { Triple(0, "", 0) } finally { u.disconnect() }
    }
}

/** Gemma 4 on the phone itself. */
object Near {
    val brain get() = Models.offers.first { it.file.startsWith("gemma-4") }
    fun model(c: Context) = java.io.File(Models.dir(c), brain.file).takeIf { it.exists() }
    fun eyes(c: Context) = java.io.File(Models.dir(c), Models.EYES).takeIf { it.exists() }?.path ?: ""
    fun ready(c: Context, say: (String) -> Unit) { val f = model(c) ?: throw EngineError("Get Gemma 4 in AI Chat first, or choose another AI for Atla"); if (Models.now == f.name && Models.ctx >= 8192) return; say("Waking up the AI on this phone"); Models.load(c, f, 8192); P.save("model", f.name) }
}
