package com.expstudio.atlarilic.reef

import android.app.job.*
import android.content.*
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Environment
import com.expstudio.atlarilic.kit.*
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object Guard {
    fun db(c: Context) = File(c.filesDir, "db").apply { mkdirs() }.path
    fun vault(c: Context) = File(c.filesDir, "vault").path
    fun apps(c: Context): List<ApplicationInfo> = c.packageManager.getInstalledApplications(0).filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 || it.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP != 0 }
    fun roots(c: Context, full: Boolean): List<String> { val s = Environment.getExternalStorageDirectory().path; val a = apps(c).mapNotNull { File(it.sourceDir).parent }; return a + if (full) listOf(s) + (File("/storage").listFiles()?.filter { it.name.contains('-') }?.map { it.path } ?: emptyList()) else listOf("$s/Download", "$s/Documents").filter { File(it).exists() } }
    /** Malicious always blocks. Suspicious blocks only if asked to. */
    fun blocks(r: JSONObject) = r.getString("level") == "malicious" || P.b("block_risky") && r.getString("level") == "suspicious"
    /** The newest Android samples known to abuse.ch, by fingerprint. */
    fun update(c: Context): Int {
        val key = P.s("feed_key"); if (key.isEmpty()) throw EngineError("Get a free key at auth.abuse.ch and paste it in Protection options first")
        val u = URL("https://mb-api.abuse.ch/api/v1/").openConnection() as HttpURLConnection
        u.connectTimeout = 20_000; u.readTimeout = 60_000; u.doOutput = true; u.setRequestProperty("Auth-Key", key)
        u.outputStream.use { it.write("query=get_file_type&file_type=apk&limit=1000".toByteArray()) }
        if (u.responseCode != 200) throw EngineError(if (u.responseCode in listOf(401, 403)) "abuse.ch did not accept the key" else "abuse.ch answered ${u.responseCode}")
        val o = JSONObject(u.inputStream.use { String(it.readBytes()) }); if (o.optString("query_status") != "ok") throw EngineError("abuse.ch said ${o.optString("query_status")}")
        val now = o.getJSONArray("data").objects().map { it.getString("sha256_hash") }.filter { it.length == 64 && it.all { c -> c in "0123456789abcdef" } }
        val f = File(db(c), "abuse.sha256"); val all = LinkedHashSet(if (f.exists()) f.readLines() else emptyList()).apply { addAll(now) }
        val t = File(f.path + ".new"); t.writeText(all.joinToString("\n")); if (!t.renameTo(f)) throw EngineError("The list could not be saved")
        Native.ask("reef.load", "db" to db(c)); P.save("updated", "${System.currentTimeMillis() / 1000}"); return all.size
    }
    fun plan(c: Context) { val js = c.getSystemService(JobScheduler::class.java); if (!P.b("daily")) { js.cancel(1); return }; if (js.getPendingJob(1) == null) js.schedule(JobInfo.Builder(1, ComponentName(c, Daily::class.java)).setPeriodic(6 * 3_600_000L).setRequiresCharging(P.b("daily_charging")).setPersisted(true).build()) }
    fun keep(list: List<JSONObject>, bytes: Long, files: Long) { P.save("last", JSONObject().put("when", System.currentTimeMillis() / 1000).put("bytes", bytes).put("files", files).put("found", org.json.JSONArray(list)).toString()) }
}

/** Android asks this before any app is installed. No answer within the time limit means Android decides alone. */
class Gate : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getIntExtra(PackageManager.EXTRA_VERIFICATION_ID, -1); val path = i.data?.path; val pending = goAsync(); P.init(c)
        fun say(ok: Boolean) { runCatching { c.packageManager.verifyPendingInstall(id, if (ok) PackageManager.VERIFICATION_ALLOW else PackageManager.VERIFICATION_REJECT) }; pending.finish() }
        if (!P.b("install_check") || path == null) return say(true)
        Native.run({ val f = File(path); (if (f.isDirectory) f.walk().filter { it.isFile && it.name.endsWith(".apk") }.toList() else listOf(f)).map { Native.obj("reef.scan", "db" to Guard.db(c), "path" to it.path) }.filter { it.getString("level") != "clean" } }, { say(true); notify(c, 3, "An app could not be checked", "Antivirus could not read it: $it", R.drawable.mark_reef, Main::class.java) }) { bad ->
            val stop = bad.any(Guard::blocks); say(!stop); val r = bad.firstOrNull() ?: return@run; val n = r.getString("package").ifEmpty { "An app" }
            notify(c, r.getString("sha256").hashCode(), if (stop) "Blocked $n" else "$n looks risky", r.getJSONArray("why").strings().take(3).joinToString(". "), R.drawable.mark_reef, Main::class.java)
        }
    }
}
class Start : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { P.init(c); Guard.plan(c); PyCmd.plan(c) } }
class Daily : JobService() {
    @Volatile private var off = false
    override fun onStartJob(j: JobParameters): Boolean {
        P.init(this); val today = java.time.LocalDate.now().toString(); if (P.data("day") == today || java.time.LocalTime.now().hour < P.i("daily_hour")) return false
        Native.run({
            if (P.s("feed_key").isNotEmpty()) runCatching { Guard.update(this) }
            Native.ask("reef.start", "db" to Guard.db(this), "roots" to Guard.roots(this, true)); var r: JSONObject
            do { Thread.sleep(500); r = Native.obj("reef.progress", "stop" to off) } while (!r.getBoolean("finished"))
            if (off) throw EngineError("stopped"); r
        }, { jobFinished(j, true) }) { r ->
            val bad = r.getJSONArray("reports").objects(); Guard.keep(bad, r.getLong("bytes"), r.getLong("done")); P.save("day", today)
            val known = bad.filter { it.getString("level") == "malicious" }; var moved = 0
            if (P.b("auto_vault")) for (b in known) if (!b.getString("path").startsWith("/data/")) if (runCatching { Native.ask("reef.quarantine", "db" to Guard.db(this), "vault" to Guard.vault(this), "path" to b.getString("path")) }.isSuccess) moved++
            if (bad.isNotEmpty()) notify(this, 1, "Antivirus found ${count(bad.size, "thing")} to look at", if (moved > 0) "${count(moved, "file")} moved to quarantine." else "Tap to see them.", R.drawable.mark_reef, Main::class.java) else if (!P.b("quiet")) notify(this, 1, "Nothing harmful found", "${r.getLong("done")} files checked.", R.drawable.mark_reef, Main::class.java)
            jobFinished(j, false)
        }
        return true
    }
    override fun onStopJob(j: JobParameters): Boolean { off = true; return true }
}
