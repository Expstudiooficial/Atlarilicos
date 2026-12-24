package com.expstudio.atlarilic.tide

import android.app.AppOpsManager
import android.app.job.*
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.*
import android.content.pm.ApplicationInfo
import android.graphics.*
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private val GROUPS = linkedMapOf("cache" to "App caches", "temp" to "Unfinished and temporary files", "logs" to "Logs", "leftovers" to "Left by removed apps", "installers" to "App installers", "empty" to "Empty files and folders", "duplicates" to "Duplicates", "screenshots" to "Old screenshots", "downloads" to "Old downloads", "large" to "Large files")
private val KINDS = linkedMapOf("image" to "Pictures", "video" to "Videos", "audio" to "Music and sound", "document" to "Documents", "archive" to "Archives", "app" to "App installers", "text" to "Text", "code" to "Code", "other" to "Everything else")
fun space(): Pair<Long, Long> = StatFs(Environment.getDataDirectory().path).let { it.availableBytes to it.totalBytes }

class Main : Screen() {
    private val root: String = Environment.getExternalStorageDirectory().path
    private var result: JSONObject? = null; private var found: List<JSONObject> = emptyList(); private val on = HashSet<String>()
    override fun onCreate(b: Bundle?) { super.onCreate(b); val js = getSystemService(JobScheduler::class.java); if (js.getPendingJob(1) == null) js.schedule(JobInfo.Builder(1, ComponentName(this, Watch::class.java)).setPeriodic(24 * 3_600_000L).setPersisted(true).build()); if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 2); if (canFiles(this)) Native.run({ Native.ask("tide.purge", "root" to root, "days" to P.i("trash_days")) }) {} }
    private fun opts() = mapOf("installed" to packageManager.getInstalledApplications(0).map { it.packageName }, "protect" to P.s("protect").split(',').map { it.trim().trim('/') }.filter { it.isNotEmpty() }.map { if (it.startsWith("storage/")) "/$it" else "$root/$it" }, "large_mb" to P.i("large_mb"), "old_days" to P.i("old_days"), "duplicates" to P.b("duplicates"), "min_dup_kb" to P.i("min_dup_kb"))
    private fun id(o: JSONObject) = o.getString("path"); private fun picks() = found.filter { id(it) in on }; private fun List<JSONObject>.bytes() = sumOf { it.getLong("size") }
    override fun home() = Page("Cleaner") {
        if (!canFiles(this@Main)) { needFiles(this@Main, "Cleaner looks for files that can go. It shows you everything first, and what it cleans can be undone."); return@Page }
        val (free, total) = space(); ring(size(free), "free of ${size(total)}", 1f - free.toFloat() / total, if (free * 100 / total < P.i("remind_at")) Pearl.look.warn else Pearl.look.accent)
        if (result == null) button("Scan storage", icon = R.drawable.ic_search) { tool("t_scan") }
        else {
            val p = picks(); button(if (p.isEmpty()) "Nothing is ticked" else "Clean ${size(p.bytes())}", p.isNotEmpty(), R.drawable.ic_wave) { if (p.isNotEmpty()) tool("t_clean") }; head("Found")
            if (found.isEmpty()) text("Nothing worth cleaning. Your storage is tidy.")
            for ((g, name) in GROUPS) { val x = found.filter { it.getString("group") == g }; if (x.isEmpty()) continue; val t = x.filter { id(it) in on }; row(name, "${count(x.size, "item")}, ${size(x.bytes())}" + if (t.isNotEmpty()) "  ·  ${size(t.bytes())} ticked" else "", if (t.isEmpty()) R.drawable.ic_file else R.drawable.ic_check) { open(name) { group(g) } } }
        }
        head("Tools"); acts("Tools", { when (it) { "t_scan" -> R.drawable.ic_search; "t_undo" -> R.drawable.ic_undo; "t_empty" -> R.drawable.ic_trash; "t_map" -> R.drawable.ic_grid; "t_apps", "t_unused" -> R.drawable.ic_app; "t_dups" -> R.drawable.ic_copy; else -> R.drawable.ic_wave } }, keep = { when (it) { "t_clean" -> false; "t_scan" -> result != null; "t_map", "t_kinds", "t_dups" -> result != null; else -> true } }) { tool(it) }
        head("Options"); settings(this)
    }
    private fun Col.group(g: String) {
        val x = found.filter { it.getString("group") == g }
        row(if (x.all { id(it) in on }) "Untick all" else "Tick all", "${count(x.size, "item")}, ${size(x.bytes())}", R.drawable.ic_check) { if (x.all { id(it) in on }) on.removeAll(x.map(::id).toSet()) else on.addAll(x.map(::id)); refresh() }
        for (o in x.sortedByDescending { it.getLong("size") }.take(300)) { val p = id(o); row(File(p).name, "${size(o.getLong("size"))}  ·  ${o.getString("why")}\n${(File(p).parent ?: "").removePrefix(root).ifEmpty { "Main folder" }}", if (p in on) R.drawable.ic_check else R.drawable.ic_file, tint = if (p in on) Pearl.look.accent else Pearl.look.muted) { if (!on.remove(p)) on.add(p); refresh() } }
        if (x.size > 300) text("And ${x.size - 300} smaller ones.")
    }
    private fun tool(k: String) { when (k) {
        "t_scan" -> scan()
        "t_clean" -> { val p = picks(); sheet("Clean ${size(p.bytes())}?") { d -> for ((g, n) in GROUPS) p.filter { it.getString("group") == g }.takeIf { it.isNotEmpty() }?.let { text("$n: ${count(it.size, "item")}, ${size(it.bytes())}") }; text("Everything goes to Cleaner's trash for ${count(P.i("trash_days"), "day")}, so you can undo it. Space is freed when the trash empties, or right away if you choose that."); fun go(now: Boolean) { d.dismiss(); clean(p, now) }; button("Clean, keep an undo") { go(false) }; button("Clean and free the space now", false) { go(true) } } }
        "t_undo" -> Native.run({ Native.arr("tide.trash", "root" to root).objects() }, ::note) { t -> sheet("Undo a cleanup") { d -> if (t.isEmpty()) text("There is nothing to undo."); for (b in t) { val i = b.getJSONArray("items").objects(); row("${count(i.size, "item")}, ${size(i.bytes())}", "${day(b.getLong("when"))}  ·  Tap to put back", R.drawable.ic_undo) { d.dismiss(); Native.run({ Native.ask("tide.undo", "root" to root, "id" to b.getString("id")) }, ::note) { note("Put back"); result = null; refresh() } } } } }
        "t_empty" -> confirm("Empty the trash?", "Cleaned files, and files deleted in Files, will be gone for good.", "Empty the trash") { Native.run({ (Native.ask("tide.purge", "root" to root, "days" to 0) as Number).toLong() }, ::note) { note("Freed ${size(it)}"); refresh() } }
        "t_map" -> map(result!!.getJSONObject("map"), "Storage map")
        "t_kinds" -> open("Space by kind") { val m = result!!.getJSONObject("kinds"); val all = KINDS.keys.filter { m.has(it) }.map { it to m.getJSONArray(it) }.sortedByDescending { it.second.getLong(1) }; val t = all.sumOf { it.second.getLong(1) }.coerceAtLeast(1); for ((n, v) in all) card { addView(context.label(KINDS[n]!!, 16f)); addView(context.label("${size(v.getLong(1))} in ${"%,d".format(v.getLong(0))} files", 13.5f, Pearl.look.muted)); bar(v.getLong(1).toFloat() / t) } }
        "t_apps" -> usage { open("Apps by size") { val s = getSystemService(StorageStatsManager::class.java); val l = packageManager.getInstalledApplications(0).mapNotNull { a -> runCatching { val x = s.queryStatsForPackage(a.storageUuid, a.packageName, Process.myUserHandle()); Triple(a, x.appBytes + x.dataBytes, x.cacheBytes) }.getOrNull() }.sortedByDescending { it.second }.take(60); for ((a, n, c) in l) row(a.loadLabel(packageManager).toString(), "${size(n)}, of which ${size(c)} cache", R.drawable.ic_app) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}"))) } } }
        "t_unused" -> usage { open("Apps you do not use") { val now = System.currentTimeMillis(); val u = getSystemService(UsageStatsManager::class.java).queryAndAggregateUsageStats(now - 365 * 86_400_000L, now); val l = packageManager.getInstalledPackages(0).filter { it.applicationInfo!!.flags and ApplicationInfo.FLAG_SYSTEM == 0 && now - it.firstInstallTime > 30 * 86_400_000L && now - (u[it.packageName]?.lastTimeUsed ?: 0) > 60 * 86_400_000L }; text(if (l.isEmpty()) "You have used every app you installed in the last two months." else "Not opened in two months. Tap one to uninstall it."); for (a in l) row(a.applicationInfo!!.loadLabel(packageManager).toString(), u[a.packageName]?.lastTimeUsed?.takeIf { it > 86_400_000 }?.let { "Last used ${day(it / 1000)}" } ?: "No use on record", R.drawable.ic_app) { startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${a.packageName}"))) } } }
        "t_cache" -> if (Build.VERSION.SDK_INT >= 30) runCatching { @Suppress("DEPRECATION") startActivityForResult(Intent("android.os.storage.action.CLEAR_APP_CACHE"), 8) }.onFailure { note("This phone does not offer that") } else note("This needs Android 11 or later")
        "t_dups" -> open("Duplicates") { val g = found.filter { it.getString("group") == "duplicates" }.groupBy { it.getString("keep") }; if (g.isEmpty()) text("No duplicates were found."); for ((keep, v) in g.entries.sortedByDescending { it.value.bytes() }.take(100)) { row(File(keep).name, "The copy that stays\n${(File(keep).parent ?: "").removePrefix(root)}", R.drawable.ic_lock, f = null); for (o in v) row(File(id(o)).name, "${size(o.getLong("size"))}  ·  ${(File(id(o)).parent ?: "").removePrefix(root)}", if (id(o) in on) R.drawable.ic_check else R.drawable.ic_copy) { if (!on.remove(id(o))) on.add(id(o)); refresh() } } }
        else -> error("No code for $k")
    } }
    private fun scan() {
        runCatching { Native.ask("tide.start", "root" to root, "options" to opts()) }.onFailure { return note(it.message ?: "") }
        lateinit var r: Ring; lateinit var s: android.widget.TextView; var hid = false; val d = sheet("Scanning") { r = ring("0", "files", 0f); s = text(""); button("Stop", false) { Native.ask("tide.progress", "stop" to true) } }; d.setOnDismissListener { hid = true }
        fun step() { val p = Native.obj("tide.progress"); if (!hid) { r.set("%,d".format(p.getLong("files")), "files, ${size(p.getLong("bytes"))}", 0f); s.text = p.getString("stage") }
            if (!p.getBoolean("finished")) { Native.ui.postDelayed(::step, 150); return }; if (!hid) d.dismiss(); if (!p.isNull("error")) return note(p.getString("error")); result = p.getJSONObject("result"); found = result!!.getJSONArray("found").objects(); on.clear(); on.addAll(found.filter { it.getBoolean("safe") }.map(::id)); if (!isFinishing) refresh() }
        step()
    }
    private fun clean(p: List<JSONObject>, now: Boolean) = Native.run({ val r = Native.obj("tide.clean", "root" to root, "picks" to JSONArray(p), "options" to opts()); if (now) File(root, ".atlarilic-trash/${r.getString("undo")}").takeIf { r.getString("undo").isNotEmpty() && '/' !in r.getString("undo") }?.deleteRecursively(); r }, ::note) { r ->
        val skip = r.getJSONArray("skipped"); val gone = p.map(::id).toHashSet(); for (i in 0 until skip.length()) gone.remove(skip.getJSONArray(i).getString(0)); found = found.filter { id(it) !in gone }; on.removeAll(gone); refresh()
        sheet("${count(r.getInt("count"), "item")} cleaned") { d -> ring(size(r.getLong("freed")), if (now) "freed" else "ready to free", 1f, Pearl.look.good); if (skip.length() > 0) { text("${count(skip.length(), "item")} left alone:"); for (i in 0 until minOf(8, skip.length())) text(File(skip.getJSONArray(i).getString(0)).name + " " + skip.getJSONArray(i).getString(1)) }; button("Done") { d.dismiss() } }
    }
    private fun usage(f: () -> Unit) { val ok = getSystemService(AppOpsManager::class.java).run { @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT >= 29) unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) else checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), packageName) } == AppOpsManager.MODE_ALLOWED || checkSelfPermission("android.permission.PACKAGE_USAGE_STATS") == 0; if (ok) f() else sheet("Usage access") { d -> text("Android asks you to allow this before an app may see sizes and last use of other apps."); button("Open settings") { d.dismiss(); startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } } }
    private fun map(n: JSONObject, title: String) { open(title) { put(TreeMap(context, n) { k -> map(k, k.getString("name")) }, 6, context.dp(420)); text("${size(n.getLong("size"))} in ${"%,d".format(n.getLong("files"))} files. Tap a folder to go in."); for (k in n.getJSONArray("kids").objects().filter { it.getLong("size") > 0 }.sortedByDescending { it.getLong("size") }.take(20)) row(k.getString("name"), size(k.getLong("size")), R.drawable.ic_folder) { map(k, k.getString("name")) } } }
}

/** Folders as areas: twice the space, twice the area. */
class TreeMap(c: Context, n: JSONObject, private val go: (JSONObject) -> Unit) : View(c) {
    private val kids = n.getJSONArray("kids").objects().filter { it.getLong("size") > 0 }.sortedByDescending { it.getLong("size") }.take(24); private val boxes = ArrayList<Pair<RectF, JSONObject>>(); private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { contentDescription = "Storage map. The list below has the same folders." }
    override fun onSizeChanged(w: Int, h: Int, a: Int, b: Int) { boxes.clear(); split(kids, RectF(0f, 0f, w.toFloat(), h.toFloat())) }
    private fun split(l: List<JSONObject>, r: RectF) {
        if (l.isEmpty()) return; if (l.size == 1) { boxes.add(r to l[0]); return }
        val t = l.sumOf { it.getLong("size") }.toDouble(); var n = 0; var s = 0.0; while (n < l.size - 1 && (n == 0 || s + l[n].getLong("size") <= t / 2)) s += l[n++].getLong("size"); val k = (s / t).toFloat()
        val (x, y) = if (r.width() > r.height()) RectF(r.left, r.top, r.left + r.width() * k, r.bottom) to RectF(r.left + r.width() * k, r.top, r.right, r.bottom) else RectF(r.left, r.top, r.right, r.top + r.height() * k) to RectF(r.left, r.top + r.height() * k, r.right, r.bottom)
        split(l.take(n), x); split(l.drop(n), y)
    }
    override fun onDraw(c: Canvas) { val l = Pearl.look; val g = context.dpf(3); boxes.forEachIndexed { i, (r, o) -> p.color = l.rim[i % 6]; val q = RectF(r.left + g, r.top + g, r.right - g, r.bottom - g); if (q.width() < 2 || q.height() < 2) return@forEachIndexed; c.drawRoundRect(q, g * 4, g * 4, p); if (q.width() > context.dp(56) && q.height() > context.dp(38)) { p.color = l.ink; p.typeface = l.font; p.textSize = context.dpf(13); c.save(); c.clipRect(q); c.drawText(o.getString("name"), q.left + g * 3, q.top + context.dpf(20), p); p.color = l.muted; p.textSize = context.dpf(12); c.drawText(size(o.getLong("size")), q.left + g * 3, q.top + context.dpf(36), p); c.restore() } } }
    @android.annotation.SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_UP) boxes.firstOrNull { it.first.contains(e.x, e.y) }?.let { Pearl.tick(this); go(it.second) }; return true }
}
class Watch : JobService() {
    override fun onStartJob(j: JobParameters): Boolean { P.init(this); val (f, t) = space(); if (P.b("remind") && f * 100 / t < P.i("remind_at")) notify(this, 1, "Storage is running low", "${size(f)} left. Cleaner can look for files that may go.", R.drawable.mark_tide, Main::class.java); return false }
    override fun onStopJob(j: JobParameters) = false
}
