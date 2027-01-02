package com.expstudio.atlarilic.reef

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.net.Uri
import com.expstudio.atlarilic.kit.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Our own apps, one at a time from our releases page, without a new system. Each file is checked against the fingerprint GitHub lists for it, and Android checks that we signed it. */
object Ours {
    private const val API = "https://api.github.com/repos/Expstudiooficial/Atlarilicos/releases/latest"
    /** Names on the releases page, as tools/release.sh puts them there. */
    val APPS = linkedMapOf("Home-and-Control" to "shore", "Files" to "harbor", "Antivirus" to "reef", "Cleaner" to "tide", "AI-Chat" to "fathom", "Server" to "beacon", "Aluminium" to "aluminium", "Camera" to "shutter")
    class New(val title: String, val pkg: String, val version: String, val url: String, val size: Long, val sum: String)
    fun pkg(app: String) = "com.expstudio.atlarilic.$app"
    fun code(v: String) = v.trimStart('v').split('.').map { it.toLongOrNull() ?: 0 }.let { (it + listOf(0L, 0L, 0L)).take(3) }.let { it[0] * 10000 + it[1] * 100 + it[2] }
    fun have(c: Context, pkg: String): Pair<Long, String>? = runCatching { val i = c.packageManager.getPackageInfo(pkg, 0); (if (android.os.Build.VERSION.SDK_INT >= 28) i.longVersionCode else @Suppress("DEPRECATION") i.versionCode.toLong()) to (i.versionName ?: "") }.getOrNull()
    /** Updated over the built-in copy, so the built-in one can come back. */
    fun updated(c: Context, pkg: String) = runCatching { c.packageManager.getApplicationInfo(pkg, 0).flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0 }.getOrDefault(false)
    private fun get(u: String): HttpURLConnection { val c = URL(u).openConnection() as HttpURLConnection; c.connectTimeout = 20_000; c.readTimeout = 60_000; c.setRequestProperty("Accept", "application/vnd.github+json"); if (c.responseCode != 200) throw EngineError("The releases page did not answer (${c.responseCode})"); return c }
    /** Which of our apps on this phone have a newer version waiting. */
    fun look(c: Context): List<New> {
        val o = JSONObject(get(API).inputStream.use { String(it.readBytes()) }); val a = o.getJSONArray("assets").objects()
        return APPS.mapNotNull { (title, app) -> val x = a.firstOrNull { Regex("${Regex.escape(title)}-(\\d+\\.\\d+\\.\\d+)\\.apk").matches(it.getString("name")) } ?: return@mapNotNull null
            val v = x.getString("name").removePrefix("$title-").removeSuffix(".apk"); val mine = have(c, pkg(app)) ?: return@mapNotNull null
            val sum = x.optString("digest").removePrefix("sha256:"); if (code(v) <= mine.first || sum.length != 64) null else New(title.replace('-', ' '), pkg(app), v, x.getString("browser_download_url"), x.optLong("size"), sum) }
    }
    fun install(c: Context, n: New) {
        if (!n.url.startsWith("https://github.com/Expstudiooficial/") && !n.url.startsWith("https://github.com/expstudiooficial/")) throw EngineError("That file is not from our releases page")
        val pi = c.packageManager.packageInstaller; val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(n.pkg) })
        try { pi.openSession(id).use { s -> val sum = MessageDigest.getInstance("SHA-256")
            get(n.url).inputStream.use { i -> s.openWrite("app", 0, -1).use { w -> val b = ByteArray(1 shl 16); var k = i.read(b); while (k >= 0) { sum.update(b, 0, k); w.write(b, 0, k); k = i.read(b) }; s.fsync(w) } }
            if (sum.digest().joinToString("") { "%02x".format(it) } != n.sum) throw EngineError("${n.title} arrived damaged, so it was not installed")
            s.commit(PendingIntent.getBroadcast(c, id, Intent(c, OursInstalled::class.java).putExtra("app", n.title), PendingIntent.FLAG_UPDATE_CURRENT or if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0).intentSender)
        } } catch (e: Exception) { runCatching { pi.abandonSession(id) }; throw e }
    }
}
class OursInstalled : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        P.init(c); val s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE); val app = i.getStringExtra("app") ?: "The app"
        if (s == PackageInstaller.STATUS_PENDING_USER_ACTION) { @Suppress("DEPRECATION") i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { runCatching { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }; return }
        notify(c, 61, if (s == PackageInstaller.STATUS_SUCCESS) "$app is updated" else "$app was not updated", if (s == PackageInstaller.STATUS_SUCCESS) "If something is wrong, Antivirus can bring back the built-in version." else i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Android refused it", R.drawable.ic_download, Main::class.java)
    }
}

/** The page: every app of ours, what is new, and the way back. */
fun Main.ours() = open("Atlarilic apps") {
    text("Get a new version of one app without a new system. If an update does not work well, go back to the version the system came with. Your data stays.")
    val waiting = OursPage.found
    for ((title, app) in Ours.APPS) { val p = Ours.pkg(app); val h = Ours.have(this@ours, p) ?: continue; val n = waiting?.firstOrNull { it.pkg == p }
        row(title.replace('-', ' '), (if (n != null) "${h.second} now, ${n.version} is ready, ${size(n.size)}" else h.second) + if (Ours.updated(this@ours, p)) "  ·  updated" else "", if (n != null) R.drawable.ic_download else R.drawable.ic_check) {
            sheet(title.replace('-', ' ')) { d ->
                if (n != null) button("Update to ${n.version}", icon = R.drawable.ic_download) { d.dismiss(); note("Getting ${n.title}"); Native.run({ Ours.install(this@ours, n) }, ::note) { note("Installing ${n.title}") } }
                if (Ours.updated(this@ours, p)) button("Go back to the built-in version", false, R.drawable.ic_undo) { d.dismiss(); runCatching { startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$p"))) }.onFailure { note("Android did not offer it") } }
                else text("This is the version the system came with.")
            } } }
    button(if (waiting == null) "Look for new versions" else "Look again", waiting == null, R.drawable.ic_search) { note("Looking"); Native.run({ Ours.look(this@ours) }, ::note) { OursPage.found = it; if (it.isEmpty()) note("Everything is up to date"); refresh() } }
    head("If the phone does not start well"); text("Hold volume down while the phone starts. It starts in safe mode, without apps from outside, and you can take back an update here.")
}
object OursPage { var found: List<Ours.New>? = null }
