package com.expstudio.atlarilic.reef

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.*
import android.content.*
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import com.expstudio.atlarilic.kit.*
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class Pick(l: List<String>) { val group = l[0]; val pkg = l[1]; val name = l[2]; val what = l[3]; val ticked = l[4] == "yes"; val from = l[5]; val rule = l[6]; val mb = l[7].toInt(); val keys = l[8].split(',').toSet() }

/** Gets the apps people tick on first start, straight from where their makers publish them, and keeps them new.
 *  Every app is pinned to its maker's key: a file signed by anyone else is thrown away, wherever it came from. */
object Shop {
    val state = ConcurrentHashMap<String, String>()
    val waits = ConcurrentHashMap<Int, CompletableFuture<String>>()
    @Volatile var busy = false; private set
    private var all: List<Pick>? = null
    private val arm = Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("arm64") == true
    fun list(c: Context) = all ?: c.assets.open("apps.tsv").use { String(it.readBytes()) }.lines().filter { it.isNotBlank() && it[0] != '#' }.map { Pick(it.split('\t')) }.filter { it.rule != "arm" || arm }.also { all = it }
    fun info(c: Context, p: String): PackageInfo? = runCatching { c.packageManager.getPackageInfo(p, 0) }.getOrNull()
    val wanted: Set<String> get() = P.data("wanted")?.split(' ')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
    @Synchronized private fun want(f: (Set<String>) -> Set<String>) = P.save("wanted", f(wanted).joinToString(" ").ifEmpty { null })

    /** Null when downloading is fine now, otherwise what is missing. */
    fun missing(c: Context): String? { val m = c.getSystemService(ConnectivityManager::class.java); val n = m.getNetworkCapabilities(m.activeNetwork) ?: return "Waiting for internet"
        return if (!n.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) "Waiting for internet" else if (P.b("apps_wifi") && m.isActiveNetworkMetered) "Waiting for Wi-Fi" else null }

    private fun open(u: String): HttpURLConnection {
        if (!u.startsWith("https://")) throw EngineError("The address is not secure")
        val c = URL(u).openConnection() as HttpURLConnection; c.connectTimeout = 20_000; c.readTimeout = 45_000; c.setRequestProperty("User-Agent", "Atlarilic")
        if (c.responseCode != 200) throw EngineError("The site answered ${c.responseCode}"); return c
    }
    private fun json(u: String) = JSONObject(open(u).inputStream.use { String(it.readBytes()) })
    /** The newest version: its number (0 if the site does not say) and where the file is. */
    private fun newest(p: Pick): Pair<Long, String> = when (p.from) {
        "fdroid" -> { val o = json("https://f-droid.org/api/v1/packages/${p.pkg}"); val top = o.getLong("suggestedVersionCode"); val v = if (p.rule.isEmpty() || p.rule == "arm") top else { val (m, a, x) = p.rule.split(':').map { it.toLong() }; val rest = if (arm) a else x
                o.getJSONArray("packages").objects().map { it.getLong("versionCode") }.filter { it % m == rest && it / m <= top / m }.maxOrNull() ?: throw EngineError("There is no version for this phone") }
            v to "https://f-droid.org/repo/${p.pkg}_$v.apk" }
        "signal" -> json("https://updates.signal.org/android/latest.json").let { it.getLong("versionCode") to it.getString("url") }
        else -> 0L to p.from
    }
    private fun number(i: PackageInfo?): Long = i?.longVersionCode ?: 0

    private fun get(c: Context, p: Pick, at: String): File {
        val f = File(c.cacheDir, "shop/${p.pkg}.apk"); f.parentFile!!.mkdirs(); val n = open(at); val total = n.contentLengthLong
        if (total > 400_000_000) throw EngineError("The file is far larger than it should be"); if (c.cacheDir.usableSpace < maxOf(total, p.mb * 1_000_000L) * 3) throw EngineError("There is not enough free space")
        n.inputStream.use { i -> f.outputStream().use { o -> val b = ByteArray(1 shl 16); var done = 0L; var k = i.read(b); while (k >= 0) { o.write(b, 0, k); done += k; if (done > 400_000_000) throw EngineError("The file is far larger than it should be"); if (total > 0) state[p.pkg] = "Loading ${done * 100 / total}%"; k = i.read(b) }; if (total > 0 && done != total) throw java.io.IOException("cut off") } }
        return f
    }
    @Suppress("DEPRECATION") private fun check(c: Context, p: Pick, f: File): PackageInfo {
        val i = c.packageManager.getPackageArchiveInfo(f.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: throw EngineError("The file is damaged")
        if (i.packageName != p.pkg) throw EngineError("This is a different app"); val s = i.signingInfo ?: throw EngineError("The file is not signed")
        val by = (s.apkContentsSigners.orEmpty().toList() + if (s.hasMultipleSigners()) emptyList() else s.signingCertificateHistory.orEmpty().toList()).map { x -> MessageDigest.getInstance("SHA-256").digest(x.toByteArray()).joinToString("") { "%02x".format(it) } }
        if (by.none { it in p.keys }) throw EngineError("Its maker's signature does not match, so it was not installed"); return i
    }
    private fun install(c: Context, p: Pick, f: File) {
        val pi = c.packageManager.packageInstaller; val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(p.pkg); setInstallReason(PackageManager.INSTALL_REASON_USER); setSize(f.length()) }); val w = CompletableFuture<String>(); waits[id] = w
        try {
            pi.openSession(id).use { s -> f.inputStream().use { i -> s.openWrite("app", 0, f.length()).use { o -> i.copyTo(o, 1 shl 16); s.fsync(o) } }
                s.commit(PendingIntent.getBroadcast(c, id, Intent(c, Added::class.java), PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0).intentSender) }
            val r = w.get(6, TimeUnit.MINUTES); if (r.isNotEmpty()) throw EngineError(r)
        } catch (e: Exception) { runCatching { pi.abandonSession(id) }; throw e } finally { waits.remove(id) }
    }
    private fun one(c: Context, p: Pick, onlyNewer: Boolean) {
        val (v, at) = newest(p); val have = info(c, p.pkg); if (have != null && (v == 0L || v <= number(have))) return
        state[p.pkg] = "Loading"; val f = get(c, p, at)
        try { val i = check(c, p, f); if (onlyNewer && number(i) <= number(have)) return; state[p.pkg] = "Installing"; install(c, p, f) } finally { f.delete() }
    }
    /** Gets everything that is wanted. Returns how many arrived, and what is still missing if it has to wait. */
    fun work(c: Context, say: (String) -> Unit, go: () -> Boolean = { true }): Pair<Int, String?> {
        synchronized(this) { if (busy) return 0 to null; busy = true }
        val known = list(c).map { it.pkg }.toSet(); want { it intersect known }; var n = 0
        try { while (go()) {
            val p = list(c).firstOrNull { it.pkg in wanted } ?: return n to null; missing(c)?.let { return n to it }
            say(p.name)
            try { one(c, p, false); n++; state[p.pkg] = "Installed"; want { it - p.pkg } }
            catch (e: java.io.IOException) { state[p.pkg] = "Waiting"; val m = missing(c); val k = (tries[p.pkg] ?: 0) + 1; tries[p.pkg] = k; if (m != null) return n to m; if (k >= 3) { state[p.pkg] = "The download stopped. Try again later"; want { it - p.pkg } } else Thread.sleep(3000L * k) }
            catch (e: Exception) { state[p.pkg] = (e as? EngineError)?.message ?: "Android did not take it"; want { it - p.pkg } }
        } } finally { busy = false }
        return n to "Waiting"
    }
    private val tries = ConcurrentHashMap<String, Int>()
    fun add(c: Context, s: Set<String>) { for (p in s) { state[p] = "Waiting"; tries.remove(p) }; want { it + s }; c.startForegroundService(Intent(c, Shopping::class.java)) }
    fun later(c: Context) { if (wanted.isEmpty()) return; c.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(3, ComponentName(c, Resume::class.java)).setRequiredNetworkType(if (P.b("apps_wifi")) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()) }
    /** Once a day: newer versions of the apps that came from here. Apps from elsewhere are left alone. */
    fun fresh(c: Context, go: () -> Boolean) {
        if (!P.b("apps_auto") || !PyCmd.can(c) || missing(c) != null || System.currentTimeMillis() - (P.data("freshAt")?.toLongOrNull() ?: 0) < 20 * 3_600_000L) return
        for (p in list(c)) { if (!go()) return; if (info(c, p.pkg) == null || p.from.startsWith("https") || !ours(c, p.pkg)) continue; runCatching { one(c, p, true) }; state.remove(p.pkg) }
        P.save("freshAt", "${System.currentTimeMillis()}")
    }
    private fun ours(c: Context, p: String) = runCatching { if (Build.VERSION.SDK_INT >= 30) c.packageManager.getInstallSourceInfo(p).installingPackageName else @Suppress("DEPRECATION") c.packageManager.getInstallerPackageName(p) }.getOrNull() == c.packageName
}

class Added : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE); val w = Shop.waits[i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)] ?: return
        when (s) { PackageInstaller.STATUS_SUCCESS -> w.complete(""); PackageInstaller.STATUS_PENDING_USER_ACTION -> w.complete("Android asks for permission first. Only Atlarilic OS can install by itself")
            PackageInstaller.STATUS_FAILURE_STORAGE -> w.complete("There is not enough free space"); PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> w.complete("It does not fit this phone"); PackageInstaller.STATUS_FAILURE_BLOCKED, PackageInstaller.STATUS_FAILURE_ABORTED -> w.complete("Antivirus stopped it"); PackageInstaller.STATUS_FAILURE_CONFLICT -> w.complete("Another version is installed. Remove that one first"); else -> w.complete("Android did not take it") }
    }
}

/** Runs while apps are being fetched, so leaving the page does not stop it. */
class Shopping : Service() {
    override fun onBind(i: Intent?) = null
    private fun line(t: String): Notification { val m = getSystemService(NotificationManager::class.java); m.createNotificationChannel(NotificationChannel("shop", "Getting apps", NotificationManager.IMPORTANCE_LOW))
        return Notification.Builder(this, "shop").setSmallIcon(R.drawable.ic_download).setContentTitle(t).setOngoing(true).setContentIntent(PendingIntent.getActivity(this, 8, Intent(this, Starter::class.java), PendingIntent.FLAG_IMMUTABLE)).build() }
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        P.init(this); if (Build.VERSION.SDK_INT >= 29) startForeground(8, line("Getting your apps"), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(8, line("Getting your apps"))
        if (Shop.busy) return START_NOT_STICKY
        Native.run({ Shop.work(this, { t -> getSystemService(NotificationManager::class.java).notify(8, line("Getting $t")) }) }, { stopSelf() }) { (n, wait) -> stopForeground(STOP_FOREGROUND_REMOVE); if (wait != null) Shop.later(this); if (n > 0 && Shop.wanted.isEmpty()) notify(this, 9, if (n == 1) "Your app is ready" else "Your $n apps are ready", "You find them with all your other apps.", R.drawable.ic_check, Starter::class.java); stopSelf() }
        return START_NOT_STICKY
    }
}
/** Goes on when there is internet again. */
class Resume : JobService() {
    @Volatile private var on = true
    override fun onStartJob(j: JobParameters): Boolean { P.init(this); Native.run({ Shop.work(this, {}) { on } }, { jobFinished(j, true) }) { (_, wait) -> jobFinished(j, wait != null) }; return true }
    override fun onStopJob(j: JobParameters): Boolean { on = false; return true }
}

/** The checklist. First start opens it, and Control and Antivirus do too. */
class Starter : Screen() {
    private val on by lazy { HashSet(P.data("ticks")?.split(' ') ?: Shop.list(this).filter { it.ticked }.map { it.pkg }) }
    private val lines = HashMap<String, TextView>(); private var open = false
    private fun left() = Shop.list(this).filter { it.pkg in on && Shop.info(this, it.pkg) == null && it.pkg !in Shop.wanted }
    override fun home() = Page("Get apps") {
        lines.clear(); val able = PyCmd.can(this@Starter)
        text(if (able) "Tick what you want. They come straight from their makers or from F-Droid, are checked, and install by themselves." else "Only Atlarilic OS can install these by itself.")
        lateinit var sum: TextView; fun count() { val l = left(); sum.text = when { Shop.wanted.isNotEmpty() && l.isEmpty() -> "They arrive one after another. You can leave this page."; l.isEmpty() -> "Nothing ticked"; else -> "${count(l.size, "app")}, about ${l.sumOf { it.mb }} MB" } }
        for ((g, l) in Shop.list(this@Starter).groupBy { it.group }) { head(g); for (p in l) {
            val s = Shop.state[p.pkg]; if (Shop.info(this@Starter, p.pkg) != null) row(p.name, "Installed", R.drawable.ic_check, tint = Pearl.look.good) { packageManager.getLaunchIntentForPackage(p.pkg)?.let { startActivity(it) } }
            else if (p.pkg in Shop.wanted) { val t = context.label(Shop.state[p.pkg] ?: "Waiting", 13.5f, Pearl.look.accent); lines[p.pkg] = t; row(p.name, p.what, R.drawable.ic_download, end = t, f = null) }
            else switch(p.name, (if (s != null && s != "Installed") "$s. " else "") + p.what + ", ${p.mb} MB", p.pkg in on) { v -> if (v) on += p.pkg else on -= p.pkg; P.save("ticks", on.joinToString(" ")); count() }
        } }
        head("Gmail, YouTube and WhatsApp"); text("Google and Meta do not let other systems include their apps. Mail above works with your Gmail address. First start and Control can put Gmail, YouTube and more on your home screen as websites.")
        sum = text(""); count(); if (P.b("apps_wifi") && Shop.missing(this@Starter) == "Waiting for Wi-Fi") switch("Use mobile data for this", "You are not on Wi-Fi", false) { P.set("apps_wifi", !it) }
        if (Shop.missing(this@Starter) == "Waiting for internet") text("There is no internet right now. They install as soon as there is.")
        if (able) button("Install what I ticked", icon = R.drawable.ic_download) { val l = left().map { it.pkg }.toSet(); if (l.isEmpty()) note("Tick an app first") else if (Shop.missing(this@Starter) == "Waiting for Wi-Fi") costs(l) else start(l) }
        if (intent.getBooleanExtra("setup", false)) button("Not now", false) { finish() }
    }
    private fun start(l: Set<String>) { Shop.add(this, l); if (intent.getBooleanExtra("setup", false)) { setResult(RESULT_OK); finish() } else refresh() }
    /** Without Wi-Fi the download can cost money, so the user decides, and nobody waits without knowing for what. */
    private fun costs(l: Set<String>) { sheet("You are not on Wi-Fi") { d -> text("Your apps are about ${Shop.list(this@Starter).filter { it.pkg in l }.sumOf { it.mb }} MB. Download them now, or as soon as there is Wi-Fi?")
        button("Download now") { P.set("apps_wifi", false); d.dismiss(); start(l) }; button("Wait for Wi-Fi", false) { d.dismiss(); start(l) } } }
    private val tick = object : Runnable { override fun run() { if (!open) return; val m = Shop.missing(this@Starter); for ((p, t) in lines) t.text = Shop.state[p]?.takeIf { it != "Waiting" } ?: m ?: "Waiting"; val now = Shop.wanted.hashCode(); if (now != seen) { seen = now; refresh() }; Native.ui.postDelayed(this, 600) } }
    private var seen = 0
    override fun onCreate(b: Bundle?) { super.onCreate(b); seen = Shop.wanted.hashCode(); if (Shop.wanted.isNotEmpty() && !Shop.busy) runCatching { startForegroundService(Intent(this, Shopping::class.java)) } }
    override fun onResume() { super.onResume(); open = true; tick.run() }
    override fun onPause() { open = false; super.onPause() }
}
