package com.expstudio.atlarilic.beacon

import android.content.Intent
import android.net.Uri
import android.os.*
import android.provider.Settings
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

private val ICONS = mapOf("site" to R.drawable.ic_globe, "proxy" to R.drawable.ic_split, "tcp" to R.drawable.ic_network, "dns" to R.drawable.ic_shield, "db" to R.drawable.ic_database, "inbox" to R.drawable.ic_bell, "redirect" to R.drawable.ic_send, "dashboard" to R.drawable.ic_grid)
private val PORTS = mapOf("site" to 8080, "proxy" to 8000, "tcp" to 9000, "dns" to 5353, "db" to 8081, "inbox" to 8082, "redirect" to 8083, "dashboard" to 8084)
private const val LIST = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"

class Main : Screen() {
    private var cfg = JSONObject()
    override fun onCreate(b: Bundle?) { Setup.init(this); cfg = Setup.load(); super.onCreate(b); if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 2) }
    private fun keep() { Setup.save(cfg); if (Setup.on) Setup.poke(this); Native.ui.postDelayed({ if (!isFinishing) refresh() }, 500) }
    private fun arr(k: String) = cfg.getJSONArray(k)
    override fun home() = Page("Beacon") {
        val s = runCatching { Native.obj("beacon.status") }.getOrNull(); val run = s?.getJSONArray("services")?.objects() ?: emptyList(); val l = Pearl.look; val on = Setup.on
        ring(when { !on -> "Off"; Run.why != null -> "Paused"; else -> "${run.size}" }, when { !on -> "servers are stopped"; Run.why != null -> Run.why!!.removePrefix("Paused: "); else -> if (run.size == 1) "server running" else "servers running" }, if (on && Run.why == null) 1f else 0f, if (Run.problems.isEmpty()) l.accent else l.warn)
        button(if (on) "Stop everything" else "Start", !on, R.drawable.ic_power) { Setup.switch(this@Main, !on); Native.ui.postDelayed(::refresh, 700) }
        head("Servers")
        val all = arr("services").objects(); if (all.isEmpty()) text("Add a server and any phone or computer on your network can reach it.")
        for (x in all) { val id = x.getString("id"); val r = run.firstOrNull { it.getString("id") == id }; val bad = Run.problems[id]
            row(x.getString("name"), when { bad != null -> bad; r != null -> "${r.optString("address")}  ·  ${"%,d".format(r.getLong("hits"))} requests" + (r.optJSONObject("dns")?.let { "  ·  ${it.getLong("blocked")} blocked" } ?: ""); x.optBoolean("on") -> "Port ${x.getInt("port")}, waiting to start"; else -> "Port ${x.getInt("port")}, off" }, ICONS[x.getString("kind")] ?: 0, tint = if (bad != null) l.danger else if (r != null) l.good else l.muted) { edit(id) } }
        button("Add a server", false, R.drawable.ic_plus) { sheet("What kind?") { d -> acts("Service", { ICONS[it.drop(2)] ?: 0 }, ::about) { d.dismiss(); add(it) } } }
        s?.getJSONObject("watches")?.let { w -> if (w.length() > 0) { head("Watched servers"); for (k in w.keys()) w.getJSONObject(k).let { v -> row(k, if (v.optBoolean("up")) "Up, answers in ${v.optDouble("ms").toInt()} ms" else "Down", R.drawable.ic_eye, tint = if (v.optBoolean("up")) l.good else l.danger, f = null) } } }
        head("Tools"); acts("Tools", { when (it) { "n_log" -> R.drawable.ic_clock; "n_inbox" -> R.drawable.ic_bell; "n_block" -> R.drawable.ic_shield; "n_export" -> R.drawable.ic_copy; "n_import" -> R.drawable.ic_download; "n_backup" -> R.drawable.ic_archive; "n_watch" -> R.drawable.ic_eye; "n_wake" -> R.drawable.ic_power; else -> R.drawable.ic_network } }) { tool(it) }
        head("Options"); settings(this) { if (Setup.on) Setup.poke(this@Main) }
        if (!getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) row("Let Beacon run all day", "Android pauses apps to save battery. Servers need an exception.", R.drawable.ic_power, tint = l.warn) { runCatching { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) } }
    }
    private fun about(k: String) = when (k) { "k_site" -> "Serve pages, or share a folder with uploads and WebDAV"; "k_proxy" -> "One address for several servers, with load sharing"; "k_tcp" -> "Pass a port through to another device"; "k_dns" -> "Point your router here and ads disappear on every device"; "k_db" -> "Store and read JSON over HTTP"; "k_inbox" -> "Catch and read requests from other services"; "k_redirect" -> "Send visitors to another address"; else -> "A page showing how everything is doing" }
    private fun add(k: String) {
        val kind = when (k) { "k_site" -> "site"; "k_proxy" -> "proxy"; "k_tcp" -> "tcp"; "k_dns" -> "dns"; "k_db" -> "db"; "k_inbox" -> "inbox"; "k_redirect" -> "redirect"; "k_dashboard" -> "dashboard"; else -> error("No code for $k") }
        var port = PORTS[kind]!!; while (arr("services").objects().any { it.getInt("port") == port }) port++; val id = "s" + java.lang.Long.toString(System.currentTimeMillis(), 36)
        val o = JSONObject().put("id", id).put("name", P.def(k).title).put("kind", kind).put("port", port).put("on", kind !in listOf("proxy", "tcp", "redirect")).put("lan", false).put("browse", true).put("rules", JSONObject())
        if (kind == "site") { val f = File(Environment.getExternalStorageDirectory(), "Website"); o.put("root", f.path); if (canFiles(this) && !f.exists()) { f.mkdirs(); File(f, "index.html").writeText("<!doctype html><meta charset=utf-8><meta name=viewport content=\"width=device-width\"><title>Hello</title><h1>Your phone is serving this page</h1><p>Put your own files in the Website folder.</p>") } }
        arr("services").put(o); keep(); edit(id)
    }
    private fun strs(o: JSONObject, k: String) = o.optJSONArray(k)?.strings() ?: emptyList()
    private fun words(t: String) = JSONArray(t.split(',', '\n', ' ').map { it.trim() }.filter { it.isNotEmpty() })
    private fun edit(id: String) { open(arr("services").objects().first { it.getString("id") == id }.getString("name")) {
        val o = arr("services").objects().firstOrNull { it.getString("id") == id } ?: return@open; val kind = o.getString("kind"); val rules = o.optJSONObject("rules") ?: JSONObject().also { o.put("rules", it) }
        switch("On", "", o.optBoolean("on")) { if (it && kind in listOf("proxy", "tcp", "redirect") && strs(o, "to").isEmpty()) { note("Say where to send traffic first"); refresh() } else { o.put("on", it); keep() } }
        Run.problems[id]?.let { text(it, Pearl.look.danger) }
        if (o.optBoolean("lan") && kind in listOf("db", "inbox") && rules.optString("password").isEmpty()) text("Anyone on your network can use this. Consider a password.", Pearl.look.warn)
        if (o.optBoolean("lan") && o.optBoolean("write") && rules.optString("password").isEmpty()) text("Anyone on your network can change these files. Set a password.", Pearl.look.danger)
        val web = kind != "tcp" && kind != "dns"
        val show = { k: String -> when (k) { "o_login", "o_rate" -> web; "o_root", "o_write", "o_browse", "o_spa" -> kind == "site"; "o_cors" -> kind == "site" || kind == "db"; "o_to" -> kind in listOf("proxy", "tcp", "redirect", "dns"); "o_hosts", "o_pass" -> kind == "dns"; else -> true } }
        val bools = mapOf("o_lan" to "lan", "o_write" to "write", "o_browse" to "browse", "o_spa" to "spa", "o_cors" to "cors")
        for (x in P.all.filter { it.app == "beacon" && it.group == "Option" && show(it.key) }) {
            bools[x.key]?.let { f -> switch(x.title, "", o.optBoolean(f)) { v -> o.put(f, v); keep() }; return@let true } ?: row(x.title, value(o, rules, x.key, kind)) { set(o, rules, x.key) }
        }
        if (o.optBoolean("on") && web) { val port = o.getInt("port"); button("Open in the browser", false, R.drawable.ic_globe) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:$port/"))) } } }
        button("Remove this server", false, R.drawable.ic_trash) { confirm("Remove ${o.getString("name")}?", "Its settings go. Files it served stay.", "Remove") { cfg.put("services", JSONArray(arr("services").objects().filter { it.getString("id") != id })); back(); keep() } }
    } }
    private fun value(o: JSONObject, r: JSONObject, k: String, kind: String): String = when (k) {
        "o_name" -> o.getString("name"); "o_port" -> "${o.getInt("port")}" + if (kind == "dns") ". Most routers expect 53, which only system apps may use." else ""; "o_login" -> if (r.optString("password").isEmpty()) "None" else "Set for ${r.optString("user")}"
        "o_allow" -> strs(r, "allow").joinToString(", ").ifEmpty { "Everyone who can reach it" }; "o_deny" -> strs(r, "deny").joinToString(", ").ifEmpty { "Nobody blocked" }; "o_rate" -> r.optInt("rate").let { if (it == 0) "No limit" else "$it" }
        "o_root" -> o.optString("root"); "o_to" -> strs(o, "to").joinToString(", ").ifEmpty { if (kind == "dns") "1.1.1.1 and 9.9.9.9" else "Not set" }; "o_hosts" -> o.optJSONObject("hosts")?.let { h -> h.keys().asSequence().joinToString(", ") { "$it = ${h.getString(it)}" } }?.ifEmpty { null } ?: "None"; "o_pass" -> strs(o, "allow").joinToString(", ").ifEmpty { "None" }; else -> ""
    }
    private fun set(o: JSONObject, r: JSONObject, k: String) { val t = P.def(k).title; when (k) {
        "o_name" -> ask(t, t, o.getString("name")) { o.put("name", it.ifBlank { "Server" }); keep() }
        "o_port" -> ask(t, "1024 to 65535", "${o.getInt("port")}") { v -> val n = v.trim().toIntOrNull(); if (n == null || n !in 1..65535) note("Use a number from 1024 to 65535") else { o.put("port", n); keep() } }
        "o_login" -> sheet("Password") { d -> val u = field("User name", r.optString("user").ifEmpty { "me" }); val p = field("Password", secret = true); button("Save") { if (p.text.length < 6) note("Use at least 6 characters") else Native.run({ Native.ask("beacon.hash", "password" to p.text.toString()) }, ::note) { r.put("user", u.text.toString().trim()).put("password", it); d.dismiss(); keep() } }; if (r.optString("password").isNotEmpty()) button("Remove the password", false) { r.remove("password"); r.remove("user"); d.dismiss(); keep() } }
        "o_allow" -> ask(t, "lan, 192.168.1.20 or 10.0.0.0/8", strs(r, "allow").joinToString(", ")) { r.put("allow", words(it)); keep() }
        "o_deny" -> ask(t, "Addresses or ranges", strs(r, "deny").joinToString(", ")) { r.put("deny", words(it)); keep() }
        "o_rate" -> ask(t, "0 for no limit", "${r.optInt("rate")}") { r.put("rate", (it.trim().toIntOrNull() ?: 0).coerceAtLeast(0)); keep() }
        "o_root" -> if (!canFiles(this)) sheet(t) { d -> text("Beacon needs file access to share a folder."); button("Allow file access") { d.dismiss(); askFiles() } } else ask(t, "/storage/emulated/0/Website", o.optString("root")) { if (File(it.trim()).isDirectory) { o.put("root", it.trim()); keep() } else note("That folder does not exist") }
        "o_to" -> ask(t, if (o.getString("kind") == "redirect") "https://example.com" else "192.168.1.10:3000", strs(o, "to").joinToString(", ")) { o.put("to", words(it)); keep() }
        "o_hosts" -> ask(t, "nas.home=192.168.1.5, tv.home=192.168.1.9", o.optJSONObject("hosts")?.let { h -> h.keys().asSequence().joinToString(", ") { "$it=${h.getString(it)}" } } ?: "") { v -> val h = JSONObject(); v.split(',').map { it.split('=') }.filter { it.size == 2 }.forEach { h.put(it[0].trim().lowercase(), it[1].trim()) }; if (h.keys().asSequence().any { !Regex("[0-9a-fA-F.:]+").matches(h.getString(it)) }) note("Use names and addresses like nas.home=192.168.1.5") else { o.put("hosts", h); keep() } }
        "o_pass" -> ask(t, "example.com, shop.example", strs(o, "allow").joinToString(", ")) { o.put("allow", words(it.lowercase())); keep() }
        else -> error("No code for $k")
    } }
    private fun <T> work(t: String, f: () -> T, done: Col.(T) -> Unit) { note(t); Native.run(f, ::note) { r -> if (!isFinishing) sheet(t) { done(r) } } }
    private fun tool(k: String) { val t = P.def(k).title; when (k) {
        "n_log" -> open(t) { val l = Native.arr("beacon.log").objects(); if (l.isEmpty()) text("Requests show up here."); for (x in l.take(150)) row(x.getString("what"), "${x.getInt("code")}  ·  ${day(x.getLong("time"))}" + x.getString("from").let { if (it.isEmpty()) "" else "  ·  $it" }, 0, f = null) }
        "n_inbox" -> open(t) { val l = Native.arr("beacon.inbox").objects(); if (l.isEmpty()) text("Requests sent to a webhook inbox show up here."); for (x in l.take(100)) row("${x.getString("method")} ${x.getString("path")}", "${day(x.getLong("time"))}  ·  ${x.getString("from")}", R.drawable.ic_bell) { sheet("Request") { put(label(x.getString("body").ifEmpty { "No body" }, 14f).apply { setTextIsSelectable(true) }); button("Copy") { copy(x.toString(1)) } } } }
        "n_ping" -> ask(t, "example.com or 192.168.1.1:80", ok = "Check") { h -> val (a, p) = h.trim().substringBeforeLast(':') to (h.trim().substringAfterLast(':', "443").toIntOrNull() ?: 443); work("Reaching $a", { (Native.ask("beacon.ping", "host" to a, "port" to p) as Number).toDouble() }) { ms -> text("Answered in %.0f ms on port %d".format(ms, p), Pearl.look.ink) } }
        "n_lookup" -> ask(t, "example.com", ok = "Look up") { h -> work(h.trim(), { Native.arr("beacon.lookup", "host" to h.trim()).strings() }) { l -> l.forEach { a -> row(a) { copy(a) } } } }
        "n_ports" -> ask(t, "192.168.1.1", ok = "Check") { h -> work("Ports on ${h.trim()}", { Native.arr("beacon.ports", "host" to h.trim()).objects() }) { l -> if (l.isEmpty()) text("No common port is open."); l.forEach { row("${it.getInt("port")}", it.getString("name"), f = null) } } }
        "n_devices" -> work("Devices nearby", { Native.arr("beacon.devices").objects() }) { l -> l.forEach { row(it.getString("ip"), if (it.getBoolean("me")) "This phone" else "Tap to copy") { copy(it.getString("ip")) } } }
        "n_wake" -> ask(t, "Its network card address, like AA:BB:CC:DD:EE:FF", P.data("mac") ?: "", "Wake") { m -> P.save("mac", m.trim()); Native.run({ Native.ask("beacon.wake", "mac" to m.trim()) }, ::note) { note("Wake signal sent") } }
        "n_faces" -> work(t, { val a = Native.arr("beacon.interfaces"); List(a.length()) { a.getJSONArray(it) } }) { l -> l.forEach { row(it.getString(1), it.getString(0)) { copy(it.getString(1)) } } }
        "n_watch" -> open(t) { text("Beacon checks each one and logs when it goes down or comes back."); for ((i, w) in arr("watches").objects().withIndex()) row(w.getString("name"), "${w.getString("host")}:${w.getInt("port")}, every ${w.getInt("every")} seconds. Tap to remove.", R.drawable.ic_eye) { arr("watches").remove(i); keep() }; button("Add") { sheet("Watch a server") { d -> val h = field("example.com:443"); val e = field("Seconds between checks", "60"); button("Add") { val a = h.text.toString().trim(); if (a.isEmpty()) return@button; arr("watches").put(JSONObject().put("name", a.substringBeforeLast(':')).put("host", a.substringBeforeLast(':')).put("port", a.substringAfterLast(':', "443").toIntOrNull() ?: 443).put("every", (e.text.toString().toIntOrNull() ?: 60).coerceAtLeast(10))); d.dismiss(); keep() } } } }
        "n_backup" -> open(t) { if (!canFiles(this@Main)) { needFiles(this@Main, "Beacon needs file access to make backups."); return@open }; text("Packs a folder into a ZIP on a schedule and keeps the newest few."); for ((i, w) in arr("backups").objects().withIndex()) row(w.getString("name"), "${w.getString("from")}\nto ${w.getString("to")}, every ${w.getInt("every") / 3600} hours, keeps ${w.getInt("keep")}. Tap to remove.", R.drawable.ic_archive) { arr("backups").remove(i); keep() }
            button("Add") { sheet("Scheduled backup") { d -> val r = Environment.getExternalStorageDirectory().path; val n = field("Name", "Pictures"); val f = field("Folder to back up", "$r/DCIM"); val o = field("Where to keep it", "$r/Backups"); val e = field("Hours between backups", "24"); val q = field("How many to keep", "5"); button("Add") { if (!File(f.text.toString()).isDirectory) note("That folder does not exist") else { arr("backups").put(JSONObject().put("name", n.text.toString().replace('/', '_').ifBlank { "Backup" }).put("from", f.text.toString()).put("to", o.text.toString()).put("every", (e.text.toString().toIntOrNull() ?: 24).coerceAtLeast(1) * 3600).put("keep", (q.text.toString().toIntOrNull() ?: 5).coerceAtLeast(1))); d.dismiss(); keep() } } } } }
        "n_block" -> { note("Getting the list"); Native.run({ val u = URL(LIST).openConnection() as HttpURLConnection; u.connectTimeout = 20_000; u.readTimeout = 60_000; if (u.responseCode != 200) throw EngineError("The list site answered ${u.responseCode}"); val b = u.inputStream.use { it.readBytes() }; val n = String(b).lineSequence().count { it.startsWith("0.0.0.0 ") }; if (n < 10_000) throw EngineError("The list looks incomplete, so the old one stays"); val f = File(filesDir, "beacon/blocklist.txt"); val t2 = File(f.path + ".new"); t2.writeBytes(b); t2.renameTo(f); n }, ::note) { note("%,d ad and tracking addresses will be blocked".format(it)); if (Setup.on) Setup.poke(this) } }
        "n_export" -> confirm(t, "This copies every server and its settings. Passwords are included only in scrambled form.", "Copy") { copy(cfg.toString(1)) }
        "n_import" -> ask(t, "Configuration text", ok = "Use it") { v -> runCatching { val o = JSONObject(v); require(o.has("services")); for (s in o.getJSONArray("services").objects()) { s.getString("id"); s.getString("name"); s.getString("kind"); s.getInt("port") }; for (x in listOf("watches", "backups")) if (!o.has(x)) o.put(x, JSONArray()); o }.onSuccess { o -> cfg = o; keep() }.onFailure { note("That is not a Beacon configuration") } }
        else -> error("No code for $k")
    } }
}
