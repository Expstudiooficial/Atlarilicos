package com.expstudio.atlarilic.reef

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import com.expstudio.atlarilic.kit.*
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class Main : Screen() {
    private val keel: JSONObject? get() = runCatching { JSONObject(File("/data/keel/status.json").readText()) }.getOrNull()
    override fun home() = Page("Antivirus") {
        val last = P.data("last")?.let { runCatching { JSONObject(it) }.getOrNull() }; val bad = last?.getJSONArray("found")?.objects()?.filter { File(it.getString("path")).exists() } ?: emptyList(); val worst = bad.any { it.getString("level") == "malicious" }; val l = Pearl.look
        ring(when { last == null -> "Not scanned"; bad.isEmpty() -> "Clean"; worst -> "Act now"; else -> "Look" }, if (last == null) "Run a quick scan" else "Checked ${day(last.getLong("when"))}", if (last == null) 0f else 1f, when { last == null -> l.muted; worst -> l.danger; bad.isNotEmpty() -> l.warn; else -> l.good })
        if (bad.isNotEmpty()) row("See what was found", count(bad.size, "result"), R.drawable.ic_bug, tint = if (worst) l.danger else l.warn) { found(bad) }
        button("Quick scan", icon = R.drawable.ic_scan) { run("r_quick") }
        head("Real-time protection"); val k = keel
        when (k?.optString("mode")) {
            "kernel" -> row("On, in the kernel", "Every program is checked before it is allowed to run, and harmful files cannot be opened.", R.drawable.ic_shield, tint = l.good, f = null)
            "watch" -> row(if (k.optBoolean("blocks")) "On, blocking in the kernel" else "On, watching files", if (k.optBoolean("blocks")) "New files are checked as they appear. The kernel then refuses to open harmful ones, for every app." else "New files are checked as they appear, and harmful ones go to quarantine.", R.drawable.ic_shield, tint = l.good, f = null)
            else -> row("Not running", "The Keel guard is part of Atlarilic OS. On other phones Antivirus scans when asked and every day.", R.drawable.ic_shield, tint = l.muted, f = null)
        }
        val gate = checkSelfPermission("android.permission.PACKAGE_VERIFICATION_AGENT") == PackageManager.PERMISSION_GRANTED
        row(if (gate && P.b("install_check")) "New apps are checked before they install" else "New apps are not checked first", if (gate) "" else "Only Atlarilic OS can give Antivirus this right.", R.drawable.ic_app, tint = if (gate && P.b("install_check")) l.good else l.muted, f = null)
        head("Scan"); acts("Scan", { when (it) { "r_file" -> R.drawable.ic_file; "r_update", "r_pycmd", "r_apps", "r_ours" -> R.drawable.ic_download; "r_vault" -> R.drawable.ic_lock; "r_events" -> R.drawable.ic_clock; else -> R.drawable.ic_scan } }, { if (it == "r_update") P.data("updated")?.let { t -> "Updated ${day(t.toLong())}" } ?: "Built-in rules only so far" else "" }, { it != "r_quick" }) { run(it) }
        head("Privacy check"); acts("Privacy check", { R.drawable.ic_eye }, ::state) { check(it) }
        head("Options"); settings(this) { if (it.startsWith("daily")) { getSystemService(android.app.job.JobScheduler::class.java).cancel(1); Guard.plan(this@Main) }; if (it == "pycmd_auto" || it == "apps_auto") PyCmd.plan(this@Main) }
    }
    override fun onCreate(b: android.os.Bundle?) { super.onCreate(b); Guard.plan(this); PyCmd.plan(this); if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 2) }

    private fun run(k: String) { when (k) {
        "r_quick" -> scan(false)
        "r_full" -> scan(true)
        "r_file" -> @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 4)
        "r_pycmd" -> { note("Looking for a newer PyCmd"); Native.run({ PyCmd.update(this) }, ::note) { note(if (it) "Installing the newest PyCmd" else "PyCmd is up to date") } }
        "r_apps" -> startActivity(Intent(this, Starter::class.java))
        "r_ours" -> ours()
        "r_update" -> { note("Updating"); Native.run({ Guard.update(this) }, ::note) { note("$it fingerprints ready"); refresh() } }
        "r_vault" -> open("Quarantine") { val v = runCatching { Native.arr("reef.vault", "vault" to Guard.vault(this@Main)).objects() }.getOrDefault(emptyList()); text(if (v.isEmpty()) "Nothing here. Files moved here are scrambled so they cannot run." else "These files are scrambled and cannot run.")
            for (i in v) row(i.getString("name"), "${size(i.getLong("size"))}  ·  ${day(i.getLong("when"))}", R.drawable.ic_lock) { sheet(i.getString("name")) { d -> text(i.getJSONArray("why").strings().joinToString("\n")); text("From ${i.getString("path")}"); val a = arrayOf("vault" to Guard.vault(this@Main), "id" to i.getString("id")); button("Delete for good") { d.dismiss(); Native.run({ Native.ask("reef.erase", *a) }, ::note) { refresh() } }; button("Put it back", false) { d.dismiss(); confirm("Put it back?", "It can run again after this.", "Put it back") { Native.run({ Native.ask("reef.restore", *a) }, ::note) { refresh() } } } } } }
        "r_events" -> open("Protection log") { val e = runCatching { File("/data/keel/events.jsonl").readLines().takeLast(200).reversed().map { JSONObject(it) } }.getOrDefault(emptyList()); if (e.isEmpty()) text(if (keel == null) "The Keel guard is not running on this phone." else "Nothing has needed attention."); for (x in e) { val v = x.optJSONObject("data") ?: JSONObject(); row(x.optString("event").replaceFirstChar { it.uppercase() }, listOf(day(x.optLong("time")), v.optString("path").ifEmpty { v.optString("program") }, v.optString("name"), v.optString("why").trim('[', ']')).filter { it.isNotEmpty() }.joinToString("\n"), R.drawable.ic_shield, f = undo(v)) } }
        else -> error("No code for $k")
    } }
    /** Keel guards its own records. Reef leaves it a note naming what the user decided. */
    private fun undo(v: JSONObject): (() -> Unit)? { val sha = v.optString("sha256"); val id = if (v.isNull("quarantined")) "" else v.optString("quarantined"); if (v.optString("level") != "malicious" || sha.length != 64) return null
        return { sheet(v.optString("name")) { d -> text(v.optString("path")); text(v.optJSONArray("why")?.strings()?.joinToString("\n") ?: ""); button("This file is safe, allow it", false) { d.dismiss(); confirm("Allow this file?", "Only do this if you know where it came from. Antivirus will stop warning about it.", "Allow it") { val ok = runCatching { File("/data/keel/ask/trust-$sha").writeText(""); if (id.isNotEmpty()) { Thread.sleep(300); File("/data/keel/ask/restore-$id").writeText("") } }.isSuccess; note(if (ok) "Allowed" else "Keel is not running"); Native.ui.postDelayed(::refresh, 800) } } } }
    }
    private fun scan(full: Boolean) {
        if (full && !canFiles(this)) { sheet("Full scan") { d -> text("A full scan reads every file on the phone. Antivirus only reads them here; nothing is sent anywhere."); button("Allow file access") { d.dismiss(); askFiles() } }; return }
        runCatching { Native.ask("reef.start", "db" to Guard.db(this), "roots" to Guard.roots(this, full)) }.onFailure { return note(it.message ?: "The scan did not start") }
        lateinit var ring: Ring; lateinit var now: android.widget.TextView; var hid = false
        val d = sheet(if (full) "Full scan" else "Quick scan") { d -> ring = ring("0", "files checked", 0f); now = text(""); button("Stop", false) { Native.ask("reef.progress", "stop" to true) } }; d.setOnDismissListener { hid = true }
        fun step() { val p = runCatching { Native.obj("reef.progress") }.getOrNull() ?: return; val t = p.getLong("total"); val n = p.getLong("done")
            if (!hid) { ring.set("%,d".format(n), if (t > 0) "of %,d files".format(t) else "files checked", if (t > 0) n.toFloat() / t else 0f); now.text = p.getString("now").substringAfterLast('/') }
            if (p.getBoolean("finished")) { val r = p.optJSONArray("reports")?.objects() ?: emptyList(); Guard.keep(r, p.getLong("bytes"), n); if (!hid) d.dismiss(); if (!isFinishing) { refresh(); if (r.isEmpty()) note("%,d files checked, nothing harmful".format(n)) else found(r) } } else Native.ui.postDelayed(::step, 150) }
        step()
    }
    private fun found(l: List<JSONObject>) = open("Found") { for (r in l.sortedByDescending { it.getString("level") == "malicious" }) { val p = r.getString("path"); val bad = r.getString("level") == "malicious"
        row(r.getString("package").ifEmpty { File(p).name }, (if (bad) "Harmful" else "Suspicious") + "  ·  " + r.getString("name"), R.drawable.ic_bug, tint = if (bad) Pearl.look.danger else Pearl.look.warn) { details(r) } } }
    private fun details(r: JSONObject) = sheet(r.getString("package").ifEmpty { File(r.getString("path")).name }) { d ->
        val p = r.getString("path"); text(r.getJSONArray("why").strings().joinToString("\n") { "•  $it" }); text(p); val pkg = r.getString("package")
        val app = pkg.isNotEmpty() && p.startsWith("/data/app") 
        if (app) button("Uninstall") { d.dismiss(); startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg"))) } else button("Move to quarantine") { Native.run({ Native.ask("reef.quarantine", "db" to Guard.db(this@Main), "vault" to Guard.vault(this@Main), "path" to p) }, ::note) { d.dismiss(); note("Moved to quarantine"); refresh() } }
        button("Copy fingerprint", false) { copy(r.getString("sha256")) }
    }
    @Deprecated("Deprecated in Java") override fun onActivityResult(q: Int, r: Int, d: Intent?) {
        val u = d?.data ?: return; val name = contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }?.substringAfterLast('/') ?: "file"
        Native.run({ val f = File(cacheDir, name); try { contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { i.copyTo(it) } }; Native.obj("reef.scan", "db" to Guard.db(this), "path" to f.path) } finally { f.delete() } }, ::note) { x -> sheet(name) { row(when (x.getString("level")) { "clean" -> "Nothing harmful found"; "malicious" -> "Harmful: ${x.getString("name")}"; else -> "Suspicious: ${x.getString("name")}" }, "", if (x.getString("level") == "clean") R.drawable.ic_check else R.drawable.ic_bug, f = null); x.getJSONArray("why").strings().forEach { text(it) }; button("Copy fingerprint", false) { copy(x.getString("sha256")) } } }
    }

    // --- privacy ---
    private val perms = mapOf("v_camera" to listOf("CAMERA"), "v_mic" to listOf("RECORD_AUDIO"), "v_location" to listOf("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION"), "v_sms" to listOf("READ_SMS", "RECEIVE_SMS"), "v_contacts" to listOf("READ_CONTACTS"), "v_calls" to listOf("READ_CALL_LOG", "READ_PHONE_STATE"))
    private val all by lazy { packageManager.getInstalledPackages(PackageManager.GET_PERMISSIONS).filter { it.applicationInfo != null && it.applicationInfo!!.flags and ApplicationInfo.FLAG_SYSTEM == 0 } }
    private fun op(o: String, perm: String) = all.filter { it.requestedPermissions?.contains("android.permission.$perm") == true && getSystemService(AppOpsManager::class.java).run { @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT >= 29) unsafeCheckOpNoThrow(o, it.applicationInfo!!.uid, it.packageName) else checkOpNoThrow(o, it.applicationInfo!!.uid, it.packageName) } == AppOpsManager.MODE_ALLOWED }.map { it.packageName }
    private fun who(k: String): List<String>? = when (k) {
        "v_overlay" -> op(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, "SYSTEM_ALERT_WINDOW")
        "v_unknown" -> op("android:request_install_packages", "REQUEST_INSTALL_PACKAGES")
        "v_access" -> (Settings.Secure.getString(contentResolver, "enabled_accessibility_services") ?: "").split(':').filter { it.isNotEmpty() }.map { it.substringBefore('/') }.distinct()
        "v_admin" -> getSystemService(DevicePolicyManager::class.java).activeAdmins?.map { it.packageName } ?: emptyList()
        else -> perms[k]?.let { ps -> all.filter { a -> ps.any { packageManager.checkPermission("android.permission.$it", a.packageName) == PackageManager.PERMISSION_GRANTED } }.map { it.packageName } }
    }
    private fun patchDays() = runCatching { ChronoUnit.DAYS.between(LocalDate.parse(Build.VERSION.SECURITY_PATCH), LocalDate.now()) }.getOrDefault(-1)
    private fun state(k: String): String = when (k) {
        "v_lock" -> if (getSystemService(KeyguardManager::class.java).isDeviceSecure) "Set" else "Not set: anyone who finds the phone can open it"
        "v_adb" -> if (Settings.Global.getInt(contentResolver, "adb_enabled", 0) == 1) "On: turn it off if you are not using it" else "Off"
        "v_patch" -> "${Build.VERSION.SECURITY_PATCH}, ${count(patchDays().toInt(), "day")} old"
        "v_store" -> { val n = all.count { installer(it.packageName) == null }; if (n == 0) "All from a store" else "${count(n, "app")} from outside a store" }
        else -> who(k)!!.let { if (it.isEmpty()) "None" else count(it.size, "app") }
    }
    @Suppress("DEPRECATION") private fun installer(p: String) = runCatching { if (Build.VERSION.SDK_INT >= 30) packageManager.getInstallSourceInfo(p).installingPackageName else packageManager.getInstallerPackageName(p) }.getOrNull()?.takeIf { "packageinstaller" !in it && it != "com.android.shell" }
    private fun check(k: String) { when (k) {
        "v_lock" -> startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
        "v_adb" -> runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
        "v_patch" -> runCatching { startActivity(Intent("android.settings.SYSTEM_UPDATE_SETTINGS")) }.onFailure { note("This phone has no update screen") }
        "v_store" -> open("Where apps came from") { for (a in all) row(a.applicationInfo!!.loadLabel(packageManager).toString(), installer(a.packageName)?.let { i -> runCatching { packageManager.getApplicationInfo(i, 0).loadLabel(packageManager).toString() }.getOrDefault(i) } ?: "Installed from a file", R.drawable.ic_app) { info(a.packageName) } }
        else -> open(P.def(k).title) { val w = who(k)!!; if (w.isEmpty()) text("No app you installed has this."); for (p in w) row(runCatching { packageManager.getApplicationInfo(p, 0).loadLabel(packageManager).toString() }.getOrDefault(p), "Tap to change what it may do", R.drawable.ic_app) { info(p) } }
    } }
    private fun info(p: String) = startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$p")))
}
