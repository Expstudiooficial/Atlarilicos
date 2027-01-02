package com.expstudio.atlarilic.beacon

import android.app.*
import android.content.*
import android.net.Uri
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.os.*
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import com.expstudio.atlarilic.kit.*
import org.json.JSONObject
import java.io.File

/** AtlaDrop: the engine is in crates/ferry. This part starts it, hands it files and puts what comes in where people find it. */
object Ferry {
    fun name(c: Context) = P.s("drop_name").ifBlank { runCatching { Settings.Global.getString(c.contentResolver, "device_name") }.getOrNull() ?: Build.MODEL }
    fun start(c: Context) { P.init(c); Native.ask("drop.start", "name" to name(c), "inbox" to File(c.filesDir, "drop").path) }
    fun state(): JSONObject = Native.obj("drop.state")
    /** Opens each item for the engine, which takes the file over. */
    fun files(c: Context, uris: List<Uri>) = uris.mapNotNull { u -> runCatching {
        var name = u.lastPathSegment ?: "file"; var size = -1L
        c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { q -> if (q.moveToFirst()) { q.getString(0)?.let { name = it }; if (!q.isNull(1)) size = q.getLong(1) } }
        mapOf("name" to name, "size" to size, "mime" to (c.contentResolver.getType(u) ?: ""), "fd" to c.contentResolver.openFileDescriptor(u, "r")!!.detachFd())
    }.getOrNull() }
    /** A received file goes to Downloads/AtlaDrop, where Files and every other app can see it. */
    fun keep(c: Context, f: File, mime: String): Uri? = runCatching {
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, f.name); put(MediaStore.Downloads.RELATIVE_PATH, "Download/AtlaDrop"); if (mime.isNotEmpty()) put(MediaStore.Downloads.MIME_TYPE, mime); put(MediaStore.Downloads.IS_PENDING, 1) }
            val u = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
            c.contentResolver.openOutputStream(u)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
            c.contentResolver.update(u, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null); u
        } else { @Suppress("DEPRECATION") val d = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "AtlaDrop").apply { mkdirs() }; val t = File(d, f.name); f.copyTo(t, false); Uri.fromFile(t) }
    }.getOrNull().also { f.delete() }
}

/** Keeps AtlaDrop ready while the person wants it: seen by nearby phones, ready to take files, and asking before it does. */
class DropRun : Service() {
    private var lock: WifiManager.MulticastLock? = null; private var until = 0L; private val asked = HashSet<Long>(); private var beam = false
    private val tick = object : Runnable { override fun run() { look(); Native.ui.postDelayed(this, 700) } }
    override fun onBind(i: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate(); P.init(this); val m = getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("drop", "AtlaDrop", NotificationManager.IMPORTANCE_LOW)); m.createNotificationChannel(NotificationChannel("drop_ask", "Files offered to you", NotificationManager.IMPORTANCE_HIGH))
        val n = Notification.Builder(this, "drop").setSmallIcon(R.drawable.ic_drop).setContentTitle("AtlaDrop is ready").setContentText("Nearby phones can see ${Ferry.name(this)}").setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, Drop::class.java), PendingIntent.FLAG_IMMUTABLE)).addAction(Notification.Action.Builder(null, "Stop", PendingIntent.getService(this, 1, Intent(this, DropRun::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)).build()).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(7, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(7, n)
        lock = applicationContext.getSystemService(WifiManager::class.java).createMulticastLock("atladrop").apply { setReferenceCounted(false); acquire() }
        runCatching { Ferry.start(this); Native.ask("drop.seen", "on" to true, "name" to Ferry.name(this)) }
        Native.ui.post(tick)
    }
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        when (i?.action) {
            "stop" -> { stopSelf(); return START_NOT_STICKY }
            "answer" -> { val j = i.getLongExtra("id", 0); runCatching { Native.ask("drop.answer", "id" to j, "yes" to i.getBooleanExtra("yes", false)) }; getSystemService(NotificationManager::class.java).cancel((100 + j).toInt()) }
        }
        until = System.currentTimeMillis() + P.i("drop_keep") * 60_000L; return START_NOT_STICKY
    }
    private fun look() {
        val s = runCatching { Ferry.state() }.getOrNull() ?: return; val jobs = s.getJSONArray("jobs").objects(); beam = !s.isNull("web")
        for (j in jobs) { val id = j.getLong("id"); val out = j.getBoolean("out")
            when (j.getString("state")) {
                "asking" -> if (!out && asked.add(id)) offer(j)
                "done" -> if (!out) { got(j); runCatching { Native.ask("drop.forget", "id" to id) } }
                "declined", "failed" -> if (!out) getSystemService(NotificationManager::class.java).cancel((100 + id).toInt())
            } }
        runCatching { Native.arr("drop.clips") }.getOrNull()?.let { c -> if (c.length() > 0) { val t = c.getString(c.length() - 1); getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("From the computer", t)); say("Text from the computer is on the clipboard", t.take(80)) } }
        val busy = jobs.any { it.getString("state") == "asking" || it.getString("state") == "going" } || beam
        if (busy) until = maxOf(until, System.currentTimeMillis() + 60_000) else if (System.currentTimeMillis() > until) stopSelf()
    }
    private fun what(j: JSONObject): String { val n = j.getJSONArray("items").length(); val t = !j.isNull("text") || n == 0
        return listOfNotNull(if (n > 0) "${count(n, "file")}, ${size(j.getLong("total"))}" else null, if (t && n == 0) "a text" else null).joinToString() }
    private fun offer(j: JSONObject) {
        val id = j.getLong("id"); val ans = { yes: Boolean -> PendingIntent.getService(this, (id * 2 + if (yes) 1 else 0).toInt(), Intent(this, DropRun::class.java).setAction("answer").putExtra("id", id).putExtra("yes", yes), PendingIntent.FLAG_IMMUTABLE) }
        val n = Notification.Builder(this, "drop_ask").setSmallIcon(R.drawable.ic_drop).setContentTitle("${j.getString("peer")} wants to send ${what(j)}")
            .setContentText("Check that both phones show ${j.getString("check")}").setStyle(Notification.BigTextStyle().bigText(j.getJSONArray("items").objects().take(5).joinToString("\n") { it.getString("name") } + "\nBoth phones show ${j.getString("check")}. If they do not, say no."))
            .setContentIntent(PendingIntent.getActivity(this, 2, Intent(this, Drop::class.java), PendingIntent.FLAG_IMMUTABLE)).setTimeoutAfter(120_000).setCategory(Notification.CATEGORY_MESSAGE)
            .addAction(Notification.Action.Builder(null, "Take it", ans(true)).build()).addAction(Notification.Action.Builder(null, "No", ans(false)).build()).build()
        getSystemService(NotificationManager::class.java).notify((100 + id).toInt(), n)
    }
    private fun got(j: JSONObject) {
        val files = j.getJSONArray("saved"); val items = j.getJSONArray("items").objects(); var kept = 0
        for (i in 0 until files.length()) if (Ferry.keep(this, File(files.getString(i)), items.getOrNull(i)?.optString("mime").orEmpty()) != null) kept++
        val text = j.optString("text").takeIf { !j.isNull("text") && it.isNotEmpty() }
        if (text != null && P.b("drop_clip")) getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("AtlaDrop", text))
        getSystemService(NotificationManager::class.java).cancel((100 + j.getLong("id")).toInt())
        say("Got ${listOfNotNull(if (kept > 0) count(kept, "file") else null, if (text != null) "a text" else null).joinToString(" and ")} from ${j.getString("peer")}",
            listOfNotNull(if (kept > 0) "In Downloads, folder AtlaDrop" else null, if (text != null && P.b("drop_clip")) "The text is on the clipboard" else text).joinToString(". "))
    }
    private fun say(t: String, s: String) { getSystemService(NotificationManager::class.java).notify((System.currentTimeMillis() % 100000).toInt() + 1000, Notification.Builder(this, "drop_ask").setSmallIcon(R.drawable.ic_drop).setContentTitle(t).setContentText(s).setAutoCancel(true).setContentIntent(PendingIntent.getActivity(this, 3, Intent(this, Drop::class.java), PendingIntent.FLAG_IMMUTABLE)).build()) }
    override fun onDestroy() { Native.ui.removeCallbacks(tick); runCatching { Native.ask("drop.seen", "on" to false, "name" to ""); Native.ask("drop.beam", "on" to false) }; lock?.release(); super.onDestroy() }
    companion object { fun go(c: Context) = c.startForegroundService(Intent(c, DropRun::class.java)) }
}

/** The AtlaDrop screen: phones nearby, what is on its way, and the page for a computer. */
class Drop : Screen() {
    private var items = listOf<Uri>(); private var text: String? = null; private var p2p: WifiP2pManager? = null; private var ch: WifiP2pManager.Channel? = null; private var near = listOf<WifiP2pDevice>()
    private var shown = ""
    /** Redraws only when something you can see changed. Redrawing every second made the page blink as if it started again. */
    private val tick = object : Runnable { override fun run() { if (stack.size == 1 && !isFinishing) { val k = runCatching { look(Ferry.state()) }.getOrDefault(""); if (k != shown) refresh() }; Native.ui.postDelayed(this, 900) } }
    private fun look(s: JSONObject) = buildString {
        append(s.optString("name")); append(s.isNull("web"))
        s.getJSONArray("peers").objects().sortedBy { it.getString("addr") }.forEach { append('|').append(it.getString("name")).append(it.getString("addr")) }
        s.getJSONArray("jobs").objects().forEach { j -> append('#').append(j.getLong("id")).append(j.getString("state")).append(j.getLong("got") * 50 / j.getLong("total").coerceAtLeast(1)) }
    }
    override fun onCreate(b: Bundle?) { P.init(this); Ferry.start(this); take(intent); super.onCreate(b); DropRun.go(this); if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 2) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); take(i); DropRun.go(this); refresh() }
    override fun onResume() { super.onResume(); Native.ui.post(tick) }
    override fun onPause() { super.onPause(); Native.ui.removeCallbacks(tick) }
    @Suppress("DEPRECATION") private fun take(i: Intent) = when (i.action) {
        Intent.ACTION_SEND -> { (i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { items = listOf(it) } ?: run { text = i.getStringExtra(Intent.EXTRA_TEXT) } }
        Intent.ACTION_SEND_MULTIPLE -> items = i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        else -> {}
    }
    override fun home() = Page("AtlaDrop") {
        val s = runCatching { Ferry.state() }.getOrNull() ?: run { text("AtlaDrop could not start on this phone."); return@Page }
        shown = look(s); val peers = s.getJSONArray("peers").objects().sortedBy { it.getString("name").lowercase() + it.getString("addr") }; val jobs = s.getJSONArray("jobs").objects().reversed(); val l = Pearl.look
        ring(if (peers.isEmpty()) "…" else "${peers.size}", if (peers.isEmpty()) "looking for phones" else if (peers.size == 1) "phone nearby" else "phones nearby", if (peers.isEmpty()) .3f else 1f)
        text("This phone shows up as ${s.getString("name")}. Phones need AtlaDrop open, and the same Wi-Fi or a direct link.")
        if (items.isNotEmpty() || text != null) { head("Ready to send"); row(if (items.isNotEmpty()) count(items.size, "file") else "Text", if (items.isEmpty()) text!!.take(60) else "Pick a phone below", R.drawable.ic_send) {}; button("Clear", false) { items = emptyList(); text = null; refresh() } }
        head("Phones nearby"); if (peers.isEmpty()) text("None yet. Open AtlaDrop on the other phone.")
        for (p in peers) row(p.getString("name"), if (items.isEmpty() && text == null) "Tap to send something" else "Tap to send", R.drawable.ic_phone) { send(p) }
        for (j in jobs.take(8)) { if (j == jobs.first()) head("Transfers")
            val st = j.getString("state"); val who = j.getString("peer"); val t = j.getLong("total").coerceAtLeast(1)
            card { row(if (j.getBoolean("out")) "To $who" else "From $who", when (st) { "asking" -> if (j.getBoolean("out")) "Waiting for a yes. Both phones show ${j.getString("check")}" else "Both phones should show ${j.getString("check")}"; "going" -> "${size(j.getLong("got"))} of ${size(t)}"; "done" -> "Done"; "declined" -> "They said no"; else -> "Stopped: ${j.optString("why")}" }, R.drawable.ic_drop, tint = if (st == "failed") l.danger else l.accent) {}
                if (st == "going") bar(j.getLong("got").toFloat() / t)
                if (st == "asking" && !j.getBoolean("out")) { button("Take it") { answer(j, true) }; button("No", false) { answer(j, false) } } }
        }
        head("More"); row("Send files", icon = R.drawable.ic_file) { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 20) }
        row("Send text", icon = R.drawable.ic_text) { ask("Send text", "Text", ok = "Next") { text = it.ifBlank { null }; items = emptyList(); refresh() } }
        row("No shared Wi-Fi?", "Link two phones straight to each other", R.drawable.ic_wireless) { direct() }
        row("Beam to a computer", if (s.isNull("web")) "Swap files and text with a browser on your Wi-Fi" else "On", R.drawable.ic_window) { beam() }
        head("Options"); P.all.filter { it.app == P.app && it.group == "AtlaDrop" }.forEach { x -> settingRow(this, x) { if (it == "drop_name") runCatching { Native.ask("drop.seen", "on" to true, "name" to Ferry.name(this@Drop)) } } }
    }
    private fun answer(j: JSONObject, yes: Boolean) { startService(Intent(this, DropRun::class.java).setAction("answer").putExtra("id", j.getLong("id")).putExtra("yes", yes)); Native.ui.postDelayed(::refresh, 300) }
    private fun send(p: JSONObject) {
        if (items.isEmpty() && text == null) return note("Pick files or text first")
        val f = Ferry.files(this, items); if (f.size < items.size) note("Some files could not be opened")
        Native.run({ Native.ask("drop.send", "addr" to p.getString("addr"), "files" to f, "text" to (text ?: "")) }, ::note) { items = emptyList(); text = null; refresh() }
    }
    private fun beam() {
        val s = Ferry.state(); if (s.isNull("web")) Native.run({ Native.obj("drop.beam", "on" to true) }, ::note) { DropRun.go(this); beam() }
        else { val w = s.getJSONObject("web"); val f = Native.arr("beacon.interfaces"); val ip = List(f.length()) { f.getJSONArray(it).getString(1) }.sortedBy { if (it.startsWith("192.168.49.")) 1 else 0 }.firstOrNull { it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.") } ?: "this phone's address"
            val url = "http://$ip:${w.getInt("port")}/${w.getString("code")}"
            open("Beam to a computer") {
                text("On the computer, open this address in a browser. Anyone with the address can use it, so keep it to yourself and to your own Wi-Fi.")
                card { head(url) }; button("Copy the address", icon = R.drawable.ic_copy) { copy(url) }
                row("Send the clipboard to the computer", icon = R.drawable.ic_clip) { val t = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this@Drop)?.toString().orEmpty(); if (t.isEmpty()) note("The clipboard is empty") else { Native.ask("drop.clip", "text" to t); note("The computer can get it now") } }
                row("Let the computer download files", icon = R.drawable.ic_download) { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 21) }
                button("Turn it off", false, R.drawable.ic_power) { Native.ask("drop.beam", "on" to false); back() }
            } }
    }
    private fun direct() {
        val perm = if (Build.VERSION.SDK_INT >= 33) "android.permission.NEARBY_WIFI_DEVICES" else "android.permission.ACCESS_FINE_LOCATION"
        if (checkSelfPermission(perm) != android.content.pm.PackageManager.PERMISSION_GRANTED) { requestPermissions(arrayOf(perm), 3); return note("Allow nearby devices, then tap again") }
        val m = p2p ?: getSystemService(WifiP2pManager::class.java).also { p2p = it } ?: return note("This phone cannot link directly")
        val c = ch ?: m.initialize(this, mainLooper, null).also { ch = it }
        @Suppress("MissingPermission") m.discoverPeers(c, object : WifiP2pManager.ActionListener { override fun onSuccess() {}; override fun onFailure(r: Int) { note("Turn on Wi-Fi to link directly") } })
        open("Link directly") {
            text("Open this page on both phones. Tap the other phone here, say yes on it, and it shows up in AtlaDrop.")
            if (near.isEmpty()) text("Looking…")
            for (d in near) row(d.deviceName.ifEmpty { d.deviceAddress }, if (d.status == WifiP2pDevice.CONNECTED) "Linked" else "Tap to link", R.drawable.ic_wireless) {
                @Suppress("MissingPermission") m.connect(c, WifiP2pConfig().apply { deviceAddress = d.deviceAddress }, object : WifiP2pManager.ActionListener { override fun onSuccess() { note("Say yes on the other phone") }; override fun onFailure(r: Int) { note("It did not link. Try again") } }) }
            button("Look again", false, R.drawable.ic_refresh) { @Suppress("MissingPermission") m.requestPeers(c) { l -> near = l.deviceList.toList(); refresh() } }
        }
        Native.ui.postDelayed({ @Suppress("MissingPermission") m.requestPeers(c) { l -> near = l.deviceList.toList(); if (stack.size > 1) refresh() } }, 3000)
    }
    @Deprecated("Deprecated in Java") override fun onActivityResult(q: Int, r: Int, d: Intent?) {
        if (r != RESULT_OK || d == null) return
        val got = d.clipData?.let { c -> List(c.itemCount) { c.getItemAt(it).uri } } ?: listOfNotNull(d.data)
        when (q) { 20 -> { items = got; text = null; refresh() }
            21 -> Native.run({ Native.ask("drop.share", "files" to Ferry.files(this, got)) }, ::note) { note("The computer can download ${count(got.size, "file")} now") } }
    }
}
