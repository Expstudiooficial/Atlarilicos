package com.expstudio.atlarilic.reef

import android.app.PendingIntent
import android.app.job.*
import android.content.*
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import com.expstudio.atlarilic.kit.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Keeps PyCmd on its newest version. Reef does it because Reef already checks everything that gets installed. */
object PyCmd {
    private const val FEED = "https://raw.githubusercontent.com/expstudiooficial/pycmd/claude/python-mobile-cmd-android-dj1ixb/dist/latest.json"
    private const val NAME = "com.expstudio.pycmd.debug"
    fun can(c: Context) = c.checkSelfPermission("android.permission.INSTALL_PACKAGES") == PackageManager.PERMISSION_GRANTED
    fun have(c: Context): Long = runCatching { val i = c.packageManager.getPackageInfo(NAME, 0); if (android.os.Build.VERSION.SDK_INT >= 28) i.longVersionCode else @Suppress("DEPRECATION") i.versionCode.toLong() }.getOrDefault(0)
    private fun get(u: String): HttpURLConnection { if (!u.startsWith("https://")) throw EngineError("The update address is not secure"); val c = URL(u).openConnection() as HttpURLConnection; c.connectTimeout = 20_000; c.readTimeout = 60_000; if (c.responseCode != 200) throw EngineError("The PyCmd site answered ${c.responseCode}"); return c }
    /** True if a newer version was handed to Android to install. Android itself refuses it unless the signature matches. */
    fun update(c: Context): Boolean {
        val o = JSONObject(get(FEED).inputStream.use { String(it.readBytes()) }); if (o.getLong("versionCode") <= have(c)) return false
        val want = o.getString("sha256").lowercase(); val pi = c.packageManager.packageInstaller
        val id = pi.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(NAME) })
        try { pi.openSession(id).use { s ->
            val sum = MessageDigest.getInstance("SHA-256")
            get(o.getString("url")).inputStream.use { i -> s.openWrite("pycmd", 0, -1).use { w -> val b = ByteArray(1 shl 16); var n = i.read(b); while (n >= 0) { sum.update(b, 0, n); w.write(b, 0, n); n = i.read(b) }; s.fsync(w) } }
            if (sum.digest().joinToString("") { "%02x".format(it) } != want) throw EngineError("The PyCmd download was damaged, so it was not installed")
            s.commit(PendingIntent.getBroadcast(c, 0, Intent(c, Installed::class.java), PendingIntent.FLAG_UPDATE_CURRENT or if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0).intentSender)
        } } catch (e: Exception) { runCatching { pi.abandonSession(id) }; throw e }
        return true
    }
    fun plan(c: Context) {
        val js = c.getSystemService(JobScheduler::class.java); if (!P.b("pycmd_auto") && !P.b("apps_auto") || !can(c)) { js.cancel(2); return }
        if (js.getPendingJob(2) == null) js.schedule(JobInfo.Builder(2, ComponentName(c, Fresh::class.java)).setPeriodic(6 * 3_600_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build())
    }
}
class Fresh : JobService() {
    @Volatile private var on = true
    override fun onStartJob(j: JobParameters): Boolean { P.init(this); Native.run({ Shop.fresh(this) { on }; if (P.b("pycmd_auto")) PyCmd.update(this) }, { jobFinished(j, true) }) { jobFinished(j, false) }; return true }
    override fun onStopJob(j: JobParameters): Boolean { on = false; return true }
}
class Installed : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        P.init(c); val s = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (s == PackageInstaller.STATUS_PENDING_USER_ACTION) { @Suppress("DEPRECATION") i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { runCatching { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }; return }
        P.save("pycmd", if (s == PackageInstaller.STATUS_SUCCESS) null else i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Android refused the update")
    }
}
