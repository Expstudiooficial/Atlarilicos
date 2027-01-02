package com.expstudio.atlarilic.macros

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.*
import android.view.*
import android.widget.*
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject

/** A macro that is running now. */
class Run(val job: Int, val name: String, val display: Int, val own: Boolean, val since: Long) { var round = 0 }

/** Keeps macros alive, shows how to stop them, and floats the recording button over other apps. */
class Deck : Service() {
    private val wm by lazy { getSystemService(WindowManager::class.java) }; private var bubble: View? = null; private var lock: PowerManager.WakeLock? = null
    override fun onBind(i: Intent?): IBinder? = null
    override fun onCreate() { super.onCreate(); P.init(this); Pearl.load(this); now = this; getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("run", "Running macros", NotificationManager.IMPORTANCE_LOW)); show(); watch.run() }
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int { if (i?.action == "stop") stopAll { } else show(); return START_NOT_STICKY }
    override fun onDestroy() { Native.ui.removeCallbacks(watch); hide(); lock?.release(); lock = null; now = null; super.onDestroy() }
    private fun show() {
        val t = if (recording) "Recording" else runs.values.joinToString { it.name }.ifEmpty { "Ready" }
        val n = Notification.Builder(this, "run").setSmallIcon(R.drawable.mark_macros).setContentTitle(if (runs.isEmpty()) "Macros" else count(runs.size, "macro") + " running").setContentText(t).setOngoing(true).setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, Main::class.java), PendingIntent.FLAG_IMMUTABLE))
        if (runs.isNotEmpty()) n.addAction(Notification.Action.Builder(null, "Stop", PendingIntent.getService(this, 1, Intent(this, Deck::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)).build())
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n.build())
        val need = runs.isNotEmpty() && P.b("awake"); if (need && lock == null) lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "macros:run").apply { acquire() } else if (!need) { lock?.release(); lock = null }
    }
    /** Asks Crew how far everyone is, and tidies up what has finished. */
    private val watch = object : Runnable { override fun run() {
        if (runs.isEmpty() && !recording) { Native.ui.postDelayed(this, 1500); if (idle++ > 1) stopSelf(); return }; idle = 0
        Native.run({ Grip.ask("play.state") as JSONObject }) { o ->
            var changed = false
            for (r in runs.values.toList()) { val s = o.optJSONObject("${r.job}"); if (s != null) r.round = s.getInt("round"); if (s == null || !s.getBoolean("on")) { s?.getString("error")?.takeIf { it.isNotEmpty() }?.let { Toast.makeText(this@Deck, "${r.name} stopped: $it", Toast.LENGTH_LONG).show() }; end(r, r.own && P.b("bg_close")); changed = true } }
            if (changed) show(); told?.invoke()
        }
        Native.ui.postDelayed(this, 1500)
    } }
    private var idle = 0

    // --- the floating button ---
    private fun hide() { bubble?.let { runCatching { wm.removeView(it) } }; bubble = null }
    private fun lp(w: Int, h: Int, touch: Boolean) = WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or if (touch) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT)
    @SuppressLint("ClickableViewAccessibility")
    private fun pill(t: String, icon: Int, color: Int, f: () -> Unit) {
        hide(); val v = LinearLayout(this).apply { gravity = Gravity.CENTER; background = pearl(color, 24, false); setPadding(dp(18), 0, dp(18), 0); addView(iconView(icon, -1), dp(18), dp(18)); addView(label(t, 15f, -1, true).apply { setPadding(dp(10), 0, 0, 0) }); contentDescription = t }
        val p = lp(-2, dp(46), true).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(40) }; var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
        v.setOnTouchListener { _, e -> when (e.actionMasked) { 0 -> { sx = e.rawX; sy = e.rawY; ox = p.x; oy = p.y; moved = false }; 2 -> { if (kotlin.math.hypot(e.rawX - sx, e.rawY - sy) > dp(8)) moved = true; if (moved) { p.x = ox + (e.rawX - sx).toInt(); p.y = oy + (e.rawY - sy).toInt(); wm.updateViewLayout(v, p) } }; 1 -> if (!moved) f() }; true }
        wm.addView(v, p); bubble = v
    }
    /** Counts down, then records until the button is tapped. */
    private fun record(done: (JSONArray) -> Unit) {
        recording = true; show(); var n = P.i("countdown")
        fun go() { if (!recording) return; if (n > 0) { pill("Recording in $n", R.drawable.ic_clock, Pearl.look.ink) { cancel() }; n--; Native.ui.postDelayed(::go, 1000); return }
            Native.run({ Grip.ask("record") }, { cancel(); Toast.makeText(this, it, Toast.LENGTH_LONG).show() }) { pill("Stop recording", R.drawable.ic_stop, Pearl.look.danger) { hide(); Native.run({ Grip.arr("record.stop") }, { recording = false }) { recording = false; show(); done(tidy(it)) } } } }
        go()
    }
    private fun cancel() { recording = false; hide(); show() }
    /** The last touch was the Stop button, so it goes. The wait before the first touch is shortened. */
    private fun tidy(a: JSONArray): JSONArray {
        val l = List(a.length()) { a.getJSONArray(it) }; val end = l.indexOfLast { it.getInt(1) == 0 }; val keep = if (end >= 0) l.subList(0, end) else l; if (keep.isEmpty()) return JSONArray()
        val skip = (keep[0].getLong(0) - 300).coerceAtLeast(0); return JSONArray(keep.map { e -> JSONArray().apply { put(e.getLong(0) - skip); for (i in 1 until e.length()) put(e.get(i)) } })
    }
    /** Covers the screen with glass and returns the places touched, as parts of the screen. */
    @SuppressLint("ClickableViewAccessibility")
    private fun pick(text: String, n: Int, done: (List<Pair<Double, Double>>) -> Unit) {
        hide(); val got = ArrayList<Pair<Double, Double>>(); val z = android.graphics.Point().also { @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(it) }
        val v = FrameLayout(this).apply { setBackgroundColor(0x33000000); addView(label(text, 17f, -1, true).apply { gravity = Gravity.CENTER; background = pearl(Pearl.look.ink, 26, false); setPadding(dp(22), dp(14), dp(22), dp(14)) }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(90) }) }
        v.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_UP) { got.add((e.rawX / z.x).toDouble().coerceIn(0.0, 1.0) to (e.rawY / z.y).toDouble().coerceIn(0.0, 1.0)); ((v.getChildAt(0)) as TextView).text = "Now tap where it ends"; if (got.size == n) { hide(); recording = false; done(got) } }; true }
        recording = true; wm.addView(v, lp(-1, -1, true).apply { layoutInDisplayCutoutMode = 1 }); bubble = v
    }

    companion object {
        var now: Deck? = null; private set
        val runs = LinkedHashMap<Int, Run>(); var recording = false; private set; var told: (() -> Unit)? = null
        fun can(c: Context) = android.provider.Settings.canDrawOverlays(c)
        private fun up(c: Context, f: (Deck) -> Unit) { c.startForegroundService(Intent(c, Deck::class.java)); var n = 0; fun wait() { now?.let(f) ?: if (n++ < 60) Native.ui.postDelayed(::wait, 50) else Unit }; wait() }
        fun record(c: Context, done: (JSONArray) -> Unit) = up(c) { it.record(done) }
        fun pick(c: Context, text: String, n: Int, done: (List<Pair<Double, Double>>) -> Unit) = up(c) { it.pick(text, n, done) }
        private fun end(r: Run, close: Boolean) { runs.remove(r.job); if (close) Native.run({ Grip.ask("screen.close", "display" to r.display) }) {} }
        fun stop(r: Run, done: () -> Unit) = Native.run({ Grip.ask("play.stop", "id" to r.job) }, { done() }) { end(r, r.own && P.b("bg_close")); now?.show(); done() }
        fun stopAll(done: () -> Unit) { val l = runs.values.toList(); if (l.isEmpty()) return done(); l.forEach { stop(it, done) } }
        /** Opens the app if there is one, on a hidden screen if asked, and starts. */
        fun play(c: Context, m: Macro, fail: (String) -> Unit, done: (Run) -> Unit) = Native.run({
            var d = 0; var own = false; val pkg = m.app.substringBefore('/')
            if (m.back) {
                if (m.app.isEmpty()) throw EngineError("Choose an app first. A hidden screen needs something to show")
                d = Grip.arr("screens").objects().firstOrNull { s -> s.getJSONArray("tasks").objects().any { it.getString("app").startsWith("$pkg/") } }?.getInt("display") ?: Screens.new(c, m.app).also { own = true }
            } else if (m.app.isNotEmpty()) { Grip.ask("open", "app" to m.app, "display" to 0); Thread.sleep(P.i("settle") * 1000L) }
            val steps = if (P.b("heal")) m.steps else JSONArray(m.steps.toString()).also { a -> for (i in 0 until a.length()) a.getJSONObject(i).remove("mark") }
            val id = Grip.ask("play", "steps" to steps, "display" to d, "speed" to m.speed / 100.0, "loops" to m.loops, "gap" to m.gap) as Int
            Run(id, m.name, d, own, System.currentTimeMillis())
        }, fail) { r -> runs[r.job] = r; up(c) { it.show() }; if (m.until > 0) Native.ui.postDelayed({ if (runs[r.job] === r) stop(r) {} }, m.until * 60_000L); done(r) }
    }
}
/** Hidden screens. An app on one keeps running as if you were looking at it. */
object Screens {
    /** Moves the app over if it is already open, so a game keeps its place. */
    fun new(c: Context, app: String): Int {
        val m = c.resources.displayMetrics; val k = when (P.s("bg_size")) { "full" -> 1f; "small" -> .5f; else -> .75f }; val pkg = app.substringBefore('/')
        val open = Grip.arr("tasks").objects().firstOrNull { it.getInt("display") == 0 && it.getString("app").startsWith("$pkg/") }
        val real = android.graphics.Point().also { @Suppress("DEPRECATION") c.getSystemService(WindowManager::class.java).defaultDisplay.getRealSize(it) }; val wide = P.s("bg_turn") == "landscape" || P.s("bg_turn") == "auto" && games(c, pkg); val (a, b) = maxOf(real.x, real.y) to minOf(real.x, real.y); val (w, h) = if (wide) a to b else b to a
        val d = Grip.ask("screen.new", "name" to Launch.name(c, app), "w" to (w * k).toInt() / 2 * 2, "h" to (h * k).toInt() / 2 * 2, "dpi" to (m.densityDpi * k).toInt()) as Int
        if (open != null) Grip.ask("move", "task" to open.getInt("task"), "display" to d) else Grip.ask("open", "app" to app, "display" to d)
        Thread.sleep(P.i("settle") * 1000L); return d
    }
    private fun games(c: Context, p: String) = runCatching { c.packageManager.getApplicationInfo(p, 0).category == 0 }.getOrDefault(false) || "roblox" in p
}
