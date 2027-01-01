package com.expstudio.atlarilic.shore

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.provider.Settings
import android.widget.LinearLayout
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject

/** One of Android's own settings, from features/android.tsv. */
class Sys(c: List<String>) {
    val group = c[0]; val title = c[1]; val kind = c[2]; val space = c[3]; val key = c[4]; val default = c[5]; val note = c[7]; val words = c[8]
    val choices = if ('=' in c[6]) c[6].split(',').map { it.substringBefore('=') to it.substringAfter('=') } else emptyList()
    val range = c[6].split("..").let { if (it.size == 2) it[0].toInt()..it[1].toInt() else 0..1 }

    fun now(c: Context): String = Phone.get(c, space, key) ?: default
    val finds by lazy { "$title $group $words".lowercase() }
}

/** Reads and changes Android's settings. Changes go through Crew, which may change them all. */
object Phone {
    lateinit var all: List<Sys>; private set
    fun load(c: Context) { if (!::all.isInitialized) all = c.assets.open("android.tsv").bufferedReader().readLines().drop(1).filter { it.isNotBlank() }.map { Sys(it.split('\t')) } }
    val groups get() = all.map { it.group }.distinct()
    private val ICONS = mapOf("Screen" to R.drawable.ic_sun, "Lock screen" to R.drawable.ic_lock, "Sound and vibration" to R.drawable.ic_wave, "Notifications" to R.drawable.ic_bell, "Internet and devices" to R.drawable.ic_network, "Battery and background" to R.drawable.ic_power, "Speed" to R.drawable.ic_chip, "Windows and gestures" to R.drawable.ic_window, "Keyboard and pointer" to R.drawable.ic_edit, "Seeing, hearing and touch" to R.drawable.ic_eye, "Privacy and security" to R.drawable.ic_shield, "Date and language" to R.drawable.ic_clock, "Apps and accounts" to R.drawable.ic_grid, "For developers" to R.drawable.ic_bug)
    fun icon(g: String) = ICONS[g] ?: R.drawable.ic_sliders

    fun get(c: Context, space: String, key: String): String? = runCatching { val r = c.contentResolver; when (space) { "system" -> Settings.System.getString(r, key); "secure" -> Settings.Secure.getString(r, key); else -> Settings.Global.getString(r, key) } }.getOrNull()
    /** Off the main thread only. */
    fun put(c: Context, space: String, key: String, v: String?) {
        if (!Allow.ours(c)) { val r = c.contentResolver
            if (space == "system" && !Allow.open(space, key)) throw EngineError("Android lets only Atlarilic OS change this")
            if (space == "system" && !Allow.settings(c)) { Native.ui.post { Allow.askSettings(c) }; throw EngineError("Android wants your yes first") }
            runCatching { when (space) { "system" -> Settings.System.putString(r, key, v); "secure" -> Settings.Secure.putString(r, key, v); else -> Settings.Global.putString(r, key, v) } }.onFailure { throw EngineError("Android lets only Atlarilic OS change this") }; return }
        runCatching { Grip.ask("setting", "space" to space, "key" to key, "value" to v); return }.onFailure { e ->
            val r = c.contentResolver
            runCatching { when (space) { "secure" -> Settings.Secure.putString(r, key, v); "global" -> Settings.Global.putString(r, key, v); else -> throw e } }.onFailure { throw EngineError(e.message ?: "Android did not allow that") }
        }
    }
    fun page(action: String): Intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply { if (action == "android.settings.SETTINGS") setPackage("com.android.settings") }
    fun opens(c: Context, i: Intent) = c.packageManager.resolveActivity(i, 0) != null

    /** Every screen of Android's own settings that may be opened from outside, by name. */
    fun pages(c: Context): List<Pair<String, ComponentName>> = runCatching {
        val p = c.packageManager; val i = p.getPackageInfo("com.android.settings", PackageManager.GET_ACTIVITIES); val app = i.applicationInfo?.loadLabel(p)?.toString() ?: "Settings"
        i.activities.orEmpty().filter { it.exported && it.enabled && (it.permission == null || c.checkSelfPermission(it.permission) == 0) }.map { it.loadLabel(p).toString().trim() to ComponentName(it.packageName, it.name) }.filter { it.first.isNotEmpty() && it.first != app && !it.first.contains('.') }.distinctBy { it.first }.sortedBy { it.first.lowercase() }
    }.getOrDefault(emptyList())
}

/** The switch that stops Android from ending apps behind your back. */
object KeepAll {
    private val SET = listOf(Triple("global", "settings_enable_monitor_phantom_procs", "false"), Triple("global", "cached_apps_freezer", "disabled"), Triple("global", "app_standby_enabled", "0"), Triple("global", "adaptive_battery_management_enabled", "0"), Triple("global", "always_finish_activities", "0"), Triple("global", "low_power", "0"))
    private val FLAGS = listOf("max_cached_processes" to "512", "max_phantom_processes" to "2147483647", "max_empty_time_millis" to "86400000")
    val on get() = P.data("keep") != null
    private fun mine(c: Context) = c.packageManager.getInstalledApplications(0).filter { it.flags and 1 == 0 && it.enabled }.map { it.packageName }
    fun turn(c: Context, yes: Boolean) {
        if (yes) {
            val old = JSONObject(); for ((s, k, _) in SET) old.put("$s $k", Phone.get(c, s, k) ?: JSONObject.NULL); if (!on) P.save("keep", JSONObject().put("old", old).put("apps", JSONArray()).toString())
            for ((s, k, v) in SET) Phone.put(c, s, k, v); for ((k, v) in FLAGS) Grip.ask("flag", "space" to "activity_manager", "key" to k, "value" to v); apps(c)
        } else {
            val o = JSONObject(P.data("keep") ?: return); val old = o.getJSONObject("old"); for ((s, k, _) in SET) Phone.put(c, s, k, if (old.isNull("$s $k")) null else old.getString("$s $k")); for ((k, _) in FLAGS) Grip.ask("flag", "space" to "activity_manager", "key" to k, "value" to null)
            o.getJSONArray("apps").strings().forEach { a -> runCatching { Grip.ask("idle", "app" to a, "on" to false) }; for (op in OPS) runCatching { Grip.ask("op", "app" to a, "op" to op, "mode" to "default") } }; P.save("keep", null)
        }
    }
    private val OPS = listOf("RUN_IN_BACKGROUND", "RUN_ANY_IN_BACKGROUND")
    /** Also run now and then for apps installed later. */
    fun apps(c: Context) { val o = JSONObject(P.data("keep") ?: return); val done = o.getJSONArray("apps").strings().toMutableSet(); for (a in mine(c) - done) { runCatching { Grip.ask("idle", "app" to a, "on" to true); for (op in OPS) Grip.ask("op", "app" to a, "op" to op, "mode" to "allow") }.onSuccess { done += a } }; if (on) P.save("keep", o.put("apps", JSONArray(done.toList())).toString()) }
}

/** The pages about the phone itself. Control shows them. */
class PhonePages(private val s: Helm) {
    private val warm = "Never"
    private fun put(i: Sys, v: String?, then: () -> Unit = {}) = Native.run({ Phone.put(s, i.space, i.key, v) }, { s.note(it); s.refresh() }) { then() }

    fun group(g: String) = s.open(g) { val (here, there) = Phone.all.filter { it.group == g }.partition { Allow.works(s, it) }; for (i in here) item(this, i)
        val rest = there.filter { it.kind != "part" }; if (rest.isNotEmpty()) { head("Android keeps these to itself"); for (i in rest) item(this, i) } }
    fun item(c: Col, i: Sys) = with(c) {
        if (!Allow.works(s, i)) { if (i.kind != "part") row(i.title, "Opens Android's own page", R.drawable.ic_window) { Allow.go(s, Allow.page(i.group)) }; return@with }
        val now = i.now(s)
        when (i.kind) {
            "bool" -> switch(i.title, i.note, now == "1" || now == "true") { put(i, if (now == "true" || now == "false" || i.key == "settings_enable_monitor_phantom_procs") "$it" else if (it) "1" else "0") }
            "flip" -> switch(i.title, i.note, now != "1") { put(i, if (it) "0" else "1") }
            "int" -> slider(i.title, now.toFloatOrNull()?.toInt()?.coerceIn(i.range) ?: i.range.first, i.range) { put(i, "$it") }.also { if (i.note.isNotEmpty()) text(i.note) }
            "pick" -> { val at = i.choices.find { it.first == now || it.first.toFloatOrNull() != null && it.first.toFloatOrNull() == now.toFloatOrNull() }?.second ?: now.ifEmpty { "Not set" }; row(i.title, if (i.note.isEmpty()) at else "$at. ${i.note}") { s.choose(i.title, i.choices.map { it.second }, at) { n -> put(i, i.choices[n].first) { s.refresh() } } } }
            "text" -> row(i.title, now.ifEmpty { i.note }) { s.ask(i.title, i.note, now) { t -> put(i, t.trim().ifEmpty { null }) { s.refresh() } } }
            "timeout" -> timeout(this, i)
            "night" -> switch(i.title, i.note, s.resources.configuration.uiMode and 0x30 == 0x20) { v -> Native.run({ Grip.ask("night", "on" to v) }, { s.note(it) }) {} }
            "page" -> { val p = Phone.page(i.key); if (Phone.opens(s, p)) row(i.title, icon = R.drawable.ic_window) { runCatching { s.startActivity(p) }.onFailure { s.note("This phone does not have that page") } } }
            "part" -> when (i.key) { "volumes" -> volumes(); "tones" -> tones(); "keep" -> keep(); "speed" -> speed(); "debug" -> row("Debugging", "Logs, crashes, what runs, memory and more", R.drawable.ic_bug) { Debug(s).open() } }
        }
        Unit
    }

    /** From 15 seconds to forever. Forever can really hurt a screen, so it says so first. */
    private fun timeout(c: Col, i: Sys) { val now = i.now(s).toLongOrNull() ?: 60000; val at = i.choices.find { it.first == "$now" }?.second ?: if (now >= 86_400_000) i.choices.last().second else "${now / 1000} seconds"
        c.row(i.title, at, R.drawable.ic_clock, tint = if (now >= 10_800_000) Pearl.look.warn else Pearl.look.accent) { s.choose(i.title, i.choices.map { it.second }, at) { n -> val v = i.choices[n].first
            if (v.toLong() < 3_600_000) put(i, v) { s.refresh() } else s.confirm(if (v == "2147483647") "Keep the screen on forever?" else "Keep the screen on for hours?", "If the same picture stays on too long, burn-in is about 99% certain on an OLED screen: the picture leaves a shadow that never goes away. The phone also gets warm and the battery empties quickly.\n\nTurn the brightness down, use a dark wallpaper, and switch the screen off yourself when you are done.", "I understand, keep it on") { put(i, v) { s.refresh() } } } }
    }
    private fun Col.volumes() { val a = s.getSystemService(AudioManager::class.java); for ((t, k) in listOf("Media volume" to 3, "Ring volume" to 2, "Notification volume" to 5, "Alarm volume" to 4, "Call volume" to 0)) slider(t, a.getStreamVolume(k), (if (android.os.Build.VERSION.SDK_INT >= 28) a.getStreamMinVolume(k) else 0)..a.getStreamMaxVolume(k)) { v -> runCatching { a.setStreamVolume(k, v, if (k == 3 || k == 5) 4 else 0) }.onFailure { s.note("Do not disturb is on") } } }
    private fun Col.tones() { for ((t, k) in listOf("Ringtone" to 1, "Notification sound" to 2, "Alarm sound" to 4)) { val u = runCatching { android.media.RingtoneManager.getActualDefaultRingtoneUri(s, k) }.getOrNull(); row(t, if (u == null) "Silent" else runCatching { android.media.RingtoneManager.getRingtone(s, u).getTitle(s) }.getOrDefault(""), R.drawable.ic_bell) { s.tone(k, u) } } }
    private fun Col.keep() {
        switch("Keep every app running", "Android stops ending, freezing and slowing down apps in the background", KeepAll.on) { v ->
            if (v) s.confirm("Keep every app running?", "Games, macros, servers and downloads go on while you do something else. The battery empties faster and the phone gets warmer.\n\nSome apps, such as YouTube, pause themselves when you leave them. For those, hold the app on the home screen and choose \"Keep running on a hidden screen\".", "Keep them running") { work("Changing") { KeepAll.turn(s, true) } }.setOnDismissListener { s.refresh() }
            else work("Changing back") { KeepAll.turn(s, false) } }
    }
    private fun Col.speed() {
        row("Make my apps start faster", "Prepares every installed app for this processor", R.drawable.ic_play) { val l = s.packageManager.getInstalledApplications(0).filter { it.flags and 1 == 0 }.map { it.packageName }; steps("Preparing apps", l) { Grip.ask("compile", "app" to it) } }
        row("Close what runs in the background", "Ends apps you are not using. They open again when you want them", R.drawable.ic_close) { work("Closing") { val keep = setOf("com.expstudio.pycmd.debug"); val l = Grip.arr("tasks").objects().map { it.getString("app").substringBefore('/') }.distinct().filter { it !in keep && !it.startsWith("com.expstudio.atlarilic") && runCatching { s.packageManager.getApplicationInfo(it, 0).flags and 1 == 0 }.getOrDefault(false) }; l.forEach { Grip.ask("stop", "app" to it) } } }
        row("Fast feel", "Short animations and no blur", R.drawable.ic_star) { work("Changing") { for (k in listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")) Phone.put(s, "global", k, "0.5"); Phone.put(s, "global", "disable_window_blurs", "1") } }
    }
    fun work(t: String, f: () -> Unit) { val d = s.sheet(t) { text("One moment") }; d.setCancelable(false); Native.run(f, { d.dismiss(); s.note(it); s.refresh() }) { d.dismiss(); s.refresh() } }
    private fun steps(t: String, l: List<String>, f: (String) -> Unit) {
        if (l.isEmpty()) { s.note("There are no apps of yours yet"); return }; var off = false; lateinit var line: android.widget.TextView; val d = s.sheet(t) { line = text("0 of ${l.size}") }; d.setOnDismissListener { off = true }
        Native.run({ l.forEachIndexed { n, a -> if (!off) { runCatching { f(a) }; s.runOnUiThread { line.text = "${n + 1} of ${l.size}" } } } }, { d.dismiss(); s.note(it) }) { d.dismiss(); s.note("Done") }
    }

    /** All that Android keeps, also what has no name anywhere. */
    fun raw() = s.open("All hidden settings") {
        text("Everything Android remembers, by its inner name. Changing the wrong one can break things. The value before is kept here, so you can put it back.")
        val q = field("Search by name"); val hits = put(Col(context)) { setPadding(0, 0, 0, 0) }
        row("Add one that is not listed", icon = R.drawable.ic_plus) { s.ask("Name", "space/name, like global/some_name", ok = "Next") { t -> val (a, b) = t.trim().split('/').let { if (it.size == 2 && it[0] in SPACES) it[0] to it[1] else { s.note("Start with system/, secure/ or global/"); return@ask } }; edit(a, b, null) } }
        val back = P.data("rawBack")?.let(::JSONArray)?.objects().orEmpty(); if (back.isNotEmpty()) { head("Changed here"); back.asReversed().take(20).forEach { o -> row("${o.getString("s")}/${o.getString("k")}", "Was " + o.optString("v").ifEmpty { "not set" }, R.drawable.ic_undo) { s.confirm("Put it back?", o.optString("v").ifEmpty { "It was not set before." }, "Put it back") { work("Changing") { Phone.put(s, o.getString("s"), o.getString("k"), if (o.isNull("v")) null else o.getString("v")) } } } } }
        Native.run({ SPACES.flatMap { sp -> (Grip.ask("settings", "space" to sp) as String).lines().filter { '=' in it }.map { Triple(sp, it.substringBefore('='), it.substringAfter('=')) } } }, { hits.text(it) }) { l ->
            fun show(t: String) { hits.removeAllViews(); val f = l.filter { t.isEmpty() || it.second.contains(t, true) || it.third.contains(t, true) }; hits.text(count(f.size, "setting")); f.take(if (t.isEmpty()) 60 else 150).forEach { (a, b, v) -> hits.row(b, "$a, ${if (v == "null") "not set" else v.take(120)}") { edit(a, b, v) } } }
            show(""); q.addTextChangedListener(After { show(it.trim()) })
        }
    }
    private fun edit(a: String, b: String, v: String?) = s.sheet(b) { d ->
        text("In the group $a"); val t = field("Value", if (v == "null") "" else v ?: "")
        fun set(x: String?) { d.dismiss(); val l = (P.data("rawBack")?.let(::JSONArray)?.objects().orEmpty() + JSONObject().put("s", a).put("k", b).put("v", if (v == "null") JSONObject.NULL else v ?: JSONObject.NULL)).takeLast(50); work("Changing") { Phone.put(s, a, b, x); P.save("rawBack", JSONArray(l).toString()) } }
        button("Save") { set(t.text.toString()) }; button("Remove it", false) { set(null) }
    }
    fun more() = s.open("Android's own pages") { text("Every page of the settings that came with Android."); row("Open Android's settings", icon = R.drawable.ic_sliders) { s.startActivity(Phone.page("android.settings.SETTINGS")) }; val c = this; Native.run({ Phone.pages(s) }) { l -> l.forEach { (n, k) -> c.row(n, icon = R.drawable.ic_window) { runCatching { s.startActivity(Intent().setComponent(k)) }.onFailure { s.note("That page only opens from Android itself") } } } } }
    companion object { val SPACES = listOf("system", "secure", "global") }
}
class After(val f: (String) -> Unit) : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun afterTextChanged(s: android.text.Editable) = f(s.toString()) }

/** What the phone is doing, in Android's own words, ready to copy or share. */
class Debug(private val s: Helm) {
    private val ALL = listOf(Triple("log", "System log", "What every app and Android itself write down"), Triple("crash", "Crashes", "Apps that stopped, and where"), Triple("top", "Busiest programs", "Processor and memory, right now"), Triple("processes", "Running apps", "How Android ranks them"), Triple("memory", "Memory", "Who uses how much"), Triple("frames", "Smoothness", "Slow pictures, app by app"),
        Triple("disk", "Storage", "Every part and how full it is"), Triple("battery", "Battery", ""), Triple("heat", "Temperature", ""), Triple("wakeups", "Alarms", "What wakes the phone up"), Triple("network", "Network", ""), Triple("sensors", "Sensors", ""), Triple("props", "System properties", ""))
    fun open() = s.open("Debugging") {
        text("For finding out why something goes wrong. Logs can hold private things, so look before you share one.")
        for ((k, t, u) in ALL) row(t, u, R.drawable.ic_file) { show(k, t) }
        row("Log of one app", "Pick an app and see only its lines", R.drawable.ic_search) { val l = Apps.list.sortedBy { it.name.lowercase() }; s.choose("Which app?", l.map { it.name }) { n -> show("log", l[n].name, l[n].pkg) } }
        row("Everything in one file", "For a bug report", R.drawable.ic_share) { val b = StringBuilder(); s.phone.work("Collecting") { for ((k, t, _) in ALL) { b.append("===== $t =====\n").append(runCatching { Grip.ask("look", "what" to k, "limit" to 200_000) as String }.getOrElse { it.message }).append("\n\n") }; share("atlarilic-report.txt", b.toString()) } }
        row("Empty the log", icon = R.drawable.ic_trash) { Native.run({ Grip.ask("look", "what" to "log.clear") }, { s.note(it) }) { s.note("The log is empty") } }
    }
    private fun share(n: String, t: String) { val f = java.io.File(s.cacheDir, "share").apply { mkdirs() }.resolve(n); f.writeText(t); s.runOnUiThread { s.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, Share.uri(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), n)) } }
    private fun show(k: String, t: String, app: String? = null) = s.open(t) {
        val c = this; val q = field("Show only lines with"); val out = context.label("One moment", 11.5f).apply { typeface = android.graphics.Typeface.MONOSPACE; setTextIsSelectable(true) }
        var all = ""; fun fill(w: String) { val l = all.lines().filter { w.isEmpty() || it.contains(w, true) }; out.text = l.takeLast(1200).joinToString("\n").ifEmpty { "Nothing" } }
        put(LinearLayout(context)) { for ((n, f) in listOf("Refresh" to { s.refresh() }, "Copy" to { s.copy(out.text.toString().takeLast(300_000)) }, "Share" to { share("$k.txt", all) })) addView(context.label(n, 15f, Pearl.look.accent, true).apply { setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(10)); setOnClickListener { f() } }) }
        put(android.widget.HorizontalScrollView(context)) { background = context.pearl(); setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10)); addView(out) }
        Native.run({ val r = Grip.ask("look", "what" to k) as String; if (app == null) r else { val uid = s.packageManager.getApplicationInfo(app, 0).uid; val pids = (Grip.ask("look", "what" to "ps") as String).lines().filter { it.trim().split(Regex("\\s+")).let { p -> p.size > 1 && p[0] == "$uid" } }.map { it.trim().split(Regex("\\s+"))[1] }; r.lines().filter { l -> app in l || l.split(Regex("\\s+")).getOrNull(2) in pids }.joinToString("\n") } }, { out.text = it }) { all = it; fill(""); c.requestLayout() }
        q.addTextChangedListener(After { fill(it.trim()) })
    }
}
/** Hands single files to other apps. */
class Share : android.content.ContentProvider() {
    override fun onCreate() = true
    override fun openFile(u: android.net.Uri, m: String): android.os.ParcelFileDescriptor { val f = java.io.File(java.io.File(context!!.cacheDir, "share"), u.lastPathSegment!!.substringAfterLast('/')); return android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY) }
    override fun query(u: android.net.Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): android.database.Cursor { val f = java.io.File(java.io.File(context!!.cacheDir, "share"), u.lastPathSegment!!.substringAfterLast('/')); val c = p ?: arrayOf("_display_name", "_size"); return android.database.MatrixCursor(c).apply { addRow(c.map { if (it == "_display_name") f.name else if (it == "_size") f.length() else null }) } }
    override fun getType(u: android.net.Uri) = if (u.path.orEmpty().endsWith(".zip")) "application/zip" else "text/plain"
    override fun insert(u: android.net.Uri, v: android.content.ContentValues?): android.net.Uri? = null
    override fun delete(u: android.net.Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: android.net.Uri, v: android.content.ContentValues?, s: String?, a: Array<String>?) = 0
    companion object { fun uri(f: java.io.File): android.net.Uri = android.net.Uri.parse("content://com.expstudio.atlarilic.shore.share/${f.name}") }
}
