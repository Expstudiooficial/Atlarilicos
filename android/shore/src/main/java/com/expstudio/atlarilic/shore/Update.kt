package com.expstudio.atlarilic.shore

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import com.expstudio.atlarilic.kit.*
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import kotlin.concurrent.thread

/** New versions of Atlarilic OS: finds them, gets them in the background, and restarts into them when the user says so. */
object Updates {
    const val PAGE = "https://github.com/Expstudiooficial/Atlarilicos/releases"
    private const val API = "https://api.github.com/repos/Expstudiooficial/Atlarilicos/releases/latest"
    private fun prop(k: String): String = runCatching { @Suppress("PrivateApi") Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, k) as String }.getOrDefault("")
    val mine: String get() = prop("ro.atlarilic.version")
    /** Where the program on the PC listens, and the word it knows this phone by. Empty on a real phone. */
    private val host by lazy { prop("ro.boot.atlarilic").split('.').takeIf { it.size == 2 } }
    val onPc get() = host != null
    fun newer(a: String, b: String): Boolean { fun n(s: String) = s.trimStart('v').split('.').map { it.toIntOrNull() ?: 0 }.let { it + List(3) { 0 } }
        val (x, y) = n(a) to n(b); for (i in 0..2) if (x[i] != y[i]) return x[i] > y[i]; return false }

    class New(val version: String, val notes: String, val url: String, val size: Long, val sum: String)
    fun known(): New? = P.data("new")?.let { val o = JSONObject(it); New(o.getString("v"), o.getString("n"), o.optString("u"), o.optLong("s"), o.optString("h")) }?.takeIf { newer(it.version, mine) }
    private fun get(u: String, top: Int): String = (URL(u).openConnection() as HttpURLConnection).run { connectTimeout = 15000; readTimeout = 20000; setRequestProperty("Accept", "application/vnd.github+json"); if (responseCode != 200) throw EngineError(if (responseCode == 404) "No version is published yet" else "GitHub answered $responseCode"); inputStream.use { i -> val b = ByteArray(top); var n = 0; while (n < top) { val r = i.read(b, n, top - n); if (r < 0) break; n += r }; String(b, 0, n) } }
    /** Asks GitHub for the newest version. Off the main thread. */
    fun look(): New? {
        val o = JSONObject(get(API, 1 shl 20)); val v = o.getString("tag_name").trimStart('v'); P.save("looked", "${System.currentTimeMillis()}"); if (mine.isEmpty() || !newer(v, mine)) { P.save("new", null); return null }
        val a = o.getJSONArray("assets").objects().find { it.getString("name").endsWith("arm64.img.xz") }
        P.save("new", JSONObject().put("v", v).put("n", o.optString("body").take(6000)).put("u", a?.getString("browser_download_url") ?: "").put("s", a?.optLong("size") ?: 0).put("h", a?.optString("digest")?.removePrefix("sha256:") ?: "").toString()); return known()
    }
    /** One question to the PC program. */
    fun pc(q: String, wait: Int = 8000): JSONObject { val (port, word) = host ?: throw EngineError("This phone does not run on a PC"); return Socket().use { s -> s.connect(InetSocketAddress("10.0.2.2", port.toInt()), 4000); s.soTimeout = wait; s.getOutputStream().write("$word $q\n".toByteArray()); JSONObject(s.getInputStream().bufferedReader().readLine() ?: throw EngineError("The PC program did not answer")) }.also { if (it.has("error") && !it.has("state")) throw EngineError(it.getString("error")) } }

    fun plan(c: Context) {
        val m = c.getSystemService(JobScheduler::class.java); if (m.getPendingJob(1) != null) return
        m.schedule(JobInfo.Builder(1, ComponentName(c, Watch::class.java)).setPeriodic(6 * 3_600_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
    }
    fun chan(c: Context, id: String, name: String, level: Int) = c.getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(id, name, level))
    private fun act(c: Context, a: String, n: Int) = PendingIntent.getBroadcast(c, n, Intent(c, Tap::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun page(c: Context) = PendingIntent.getActivity(c, 40, Intent(c, Helm::class.java).putExtra("page", "updates"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    fun tell(c: Context, n: New) {
        chan(c, "updates", "System updates", NotificationManager.IMPORTANCE_DEFAULT); val b = Notification.Builder(c, "updates").setSmallIcon(R.drawable.mark_shore).setContentTitle("Atlarilic OS ${n.version} is here").setContentText("It downloads in the background. You choose when to restart.").setContentIntent(page(c)).setAutoCancel(true)
        b.addAction(Notification.Action.Builder(null, "Update", act(c, "get", 41)).build()).addAction(Notification.Action.Builder(null, "Remind me later", act(c, "later", 42)).build()); c.getSystemService(NotificationManager::class.java).notify(4, b.build())
    }
    fun ready(c: Context, v: String) {
        P.save("ready_v", v); chan(c, "ready", "Updates that are ready", NotificationManager.IMPORTANCE_HIGH)
        val i = Intent(c, Ready::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); val p = PendingIntent.getActivity(c, 43, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        c.getSystemService(NotificationManager::class.java).notify(4, Notification.Builder(c, "ready").setSmallIcon(R.drawable.mark_shore).setContentTitle("Atlarilic OS $v is ready").setContentText("Restart when it suits you. It takes about as long as switching on.").setContentIntent(p).setAutoCancel(true).build())
        runCatching { c.startActivity(i) }
    }
    fun start(c: Context) { c.getSystemService(NotificationManager::class.java).cancel(4); if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(Intent(c, Getting::class.java)) }
    fun restart() { pc("restart"); Grip.ask("power.off") }
}
/** Looks every six hours. */
class Watch : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        P.init(this); thread {
            runCatching { KeepAll.apps(this) }
            runCatching { if (P.b("up_look")) Updates.look()?.let { n ->
                val later = P.data("later")?.toLongOrNull() ?: 0; if (Getting.on || P.data("ready_v") == n.version || System.currentTimeMillis() < later) return@let
                val free = getSystemService(ConnectivityManager::class.java).run { getNetworkCapabilities(activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true }
                if (P.b("up_get") && Updates.onPc && free) Updates.start(this) else Updates.tell(this, n) } }
            jobFinished(p, false) }
        return true
    }
    override fun onStopJob(p: JobParameters) = true
}
class Tap : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { P.init(c); c.getSystemService(NotificationManager::class.java).cancel(4); if (i.action == "timer") Count.done(c) else if (i.action == "drink") Glass.remind(c) else if (i.action == "glass") Glass.more(c) else if (i.action == "later") P.save("later", "${System.currentTimeMillis() + 86_400_000L}") else if (i.action == "get") Updates.start(c) else if (i.action == Intent.ACTION_BOOT_COMPLETED) { P.save("ready_v", null); Updates.plan(c); Glass.plan(c); if (Count.on) Count.start(c, Count.end - System.currentTimeMillis(), Count.full) } } }

/** Gets the new version while the phone goes on as usual. */
class Getting : Service() {
    companion object { @Volatile var on = false; @Volatile var line = ""; @Volatile var part = 0f; @Volatile var error = "" }
    override fun onBind(i: Intent?): IBinder? = null
    private fun note(): Notification { Updates.chan(this, "getting", "Getting an update", NotificationManager.IMPORTANCE_LOW); return Notification.Builder(this, "getting").setSmallIcon(R.drawable.mark_shore).setContentTitle(line.ifEmpty { "Getting the new version" }).setProgress(100, (part * 100).toInt(), part == 0f).setOngoing(true).setContentIntent(PendingIntent.getActivity(this, 40, Intent(this, Helm::class.java).putExtra("page", "updates"), PendingIntent.FLAG_IMMUTABLE)).build() }
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        P.init(this); if (Build.VERSION.SDK_INT >= 34) startForeground(5, note(), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(5, note()); if (on) return START_NOT_STICKY
        on = true; error = ""; line = ""; part = 0f; val v = Updates.known()?.version ?: ""
        thread {
            val r = runCatching { if (Updates.onPc) pc() else phone() }; on = false; r.onFailure { error = it.message ?: "The update stopped" }
            stopForeground(STOP_FOREGROUND_REMOVE); if (r.isSuccess) Updates.ready(this, v) else notify(this, 4, "The update stopped", "$error. Tap to try again.", R.drawable.mark_shore, Helm::class.java); stopSelf()
        }
        return START_NOT_STICKY
    }
    private fun show() = getSystemService(NotificationManager::class.java).notify(5, note())
    private fun pc() { var s = Updates.pc("get"); while (true) { when (s.getString("state")) { "ready" -> return; "failed" -> throw EngineError(s.getString("error")); "idle" -> throw EngineError("Stopped") }
        line = s.getString("line"); part = s.getDouble("part").toFloat(); show(); Thread.sleep(1500); s = Updates.pc("status") } }
    /** A phone cannot replace the system it is running from, so here the file is fetched and checked, ready to be put on with a computer. */
    private fun phone() {
        val n = Updates.known() ?: throw EngineError("There is no new version"); if (n.url.isEmpty() || n.sum.length != 64) throw EngineError("This version has no file for phones"); line = "Downloading Atlarilic OS ${n.version}"
        val d = File(getExternalFilesDir(null), "updates").apply { mkdirs() }; val f = File(d, "atlarilic-${n.version}-arm64.img.xz"); val t = File(d, f.name + ".part")
        if (!f.exists()) { if (t.length() < n.size) { val c = URL(n.url).openConnection() as HttpURLConnection; c.connectTimeout = 15000; c.readTimeout = 30000; if (t.exists()) c.setRequestProperty("Range", "bytes=${t.length()}-")
            java.io.FileOutputStream(t, c.responseCode == 206).use { o -> c.inputStream.use { i -> val b = ByteArray(1 shl 18); var at = if (c.responseCode == 206) t.length() else 0L; var said = 0L; while (true) { val k = i.read(b); if (k < 0) break; o.write(b, 0, k); at += k; part = at.toFloat() / n.size; if (System.currentTimeMillis() - said > 1000) { said = System.currentTimeMillis(); show() } } } } }
            line = "Checking the file"; show(); val h = java.security.MessageDigest.getInstance("SHA-256"); t.inputStream().use { i -> val b = ByteArray(1 shl 18); while (true) { val k = i.read(b); if (k < 0) break; h.update(b, 0, k) } }
            if (h.digest().joinToString("") { "%02x".format(it) } != n.sum) { t.delete(); throw EngineError("The file arrived damaged") }; t.renameTo(f) }
        P.save("file", f.path)
    }
}
/** The popup when everything is ready. */
class Ready : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); P.init(this); Pearl.load(this); val v = P.data("ready_v") ?: return finish()
        if (!Updates.onPc) { startActivity(Intent(this, Helm::class.java).putExtra("page", "updates")); return finish() }
        sheet("Atlarilic OS $v is ready") { d -> text("Your apps, files and settings stay as they are. Save what you are working on, then restart.")
            button("Restart now", icon = R.drawable.ic_refresh) { d.setCancelable(false); Native.run({ Updates.restart() }, { android.widget.Toast.makeText(this@Ready, it, android.widget.Toast.LENGTH_LONG).show(); d.dismiss() }) {} }
            button("Later", false) { P.save("later", "${System.currentTimeMillis() + 86_400_000L}"); d.dismiss() } }.setOnDismissListener { finish() }
    }
}
/** Its page in Control. */
fun Helm.updates() = open("System updates") {
    val v = Updates.mine; if (v.isEmpty()) { text("This phone does not run Atlarilic OS, so there is nothing to update."); return@open }
    val n = Updates.known(); val ready = P.data("ready_v")?.takeIf { n != null && it == n.version }
    ring(v, if (n == null && P.data("looked") != null) "is the newest" else "is in use", 1f, if (n == null) Pearl.look.good else Pearl.look.accent)
    if (Getting.on) { text(Getting.line.ifEmpty { "Starting" }, Pearl.look.ink); bar(Getting.part); if (Updates.onPc) button("Stop", false) { Native.run({ Updates.pc("cancel") }, {}) {} }; window.decorView.postDelayed({ if (!isFinishing && stack.last().title == "System updates") refresh() }, 1500) }
    else if (ready != null && Updates.onPc) button("Restart into $ready", icon = R.drawable.ic_refresh) { startActivity(Intent(this@updates, Ready::class.java)) }
    else if (ready != null) { text("Version $ready is downloaded and checked: ${P.data("file")}\n\nA phone cannot replace the system it runs from. Copy the file to a computer and put it on the way you did the first time, without the step that erases the phone.", Pearl.look.ink); row("How to do it", icon = R.drawable.ic_globe) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Expstudiooficial/Atlarilicos#put-it-on-a-phone"))) } }
    else if (n != null) button("Get ${n.version}", icon = R.drawable.ic_download) { Getting.error = ""; Updates.start(this@updates); window.decorView.postDelayed({ refresh() }, 600) }
    if (Getting.error.isNotEmpty()) text(Getting.error, Pearl.look.danger)
    if (n != null) { head("What is new in ${n.version}"); text(n.notes.replace(Regex("[*`#]"), "").trim().ifEmpty { "No notes" }) }
    row("Look now", P.data("looked")?.toLongOrNull()?.let { "Last looked " + day(it / 1000) } ?: "Not looked yet", R.drawable.ic_search) { note("Looking"); Native.run({ Updates.look() }, { note(it) }) { note(if (it == null) "You have the newest version" else "Version ${it.version} is here"); refresh() } }
    P.all.filter { it.app == "shore" && it.group == "System updates" }.forEach { settingRow(this, it) {} }
    row("All versions", icon = R.drawable.ic_globe) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updates.PAGE))) }
}
