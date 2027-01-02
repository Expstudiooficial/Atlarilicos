package com.expstudio.atlarilic.shore

import android.app.Activity
import android.app.role.RoleManager
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.View
import android.widget.TextView
import com.expstudio.atlarilic.kit.*
import org.json.JSONObject
import java.io.File

/** Control: everything that can be changed on this phone, in one place and searchable. */
class Helm : Screen() {
    internal val phone by lazy { PhonePages(this) }
    private fun move() { val i = Intent().setClassName("com.expstudio.atlarilic.harbor", "com.expstudio.atlarilic.harbor.Move").putExtra("setup", P.export().apply { remove("pin") }.toString(1)); runCatching { startActivity(i) }.onFailure { note("This needs the app Files") } }
    override fun home() = Page("Control") {
        val own = P.all.filter { it.app == "shore" && it.type != "act" }
        val q = field("Search ${own.size + Phone.all.size} settings"); val hits = put(Col(context)) { setPadding(0, 0, 0, 0) }; val rest = put(Col(context)) { setPadding(0, 0, 0, 0) }
        q.addTextChangedListener(After { t -> val w = t.trim().lowercase().split(' ').filter { it.isNotEmpty() }; hits.removeAllViews(); rest.visibility = if (t.trim().length > 1) View.GONE else View.VISIBLE
            if (t.trim().length > 1) { val a = Phone.all.filter { i -> i.kind != "part" && w.all { it in i.finds } }.sortedBy { !it.title.lowercase().contains(w[0]) }; val b = own.filter { f -> w.all { it in (f.title + " " + f.group).lowercase() } }
                PLACES.filter { p -> w.all { it in (p.first + " " + p.second).lowercase() } }.forEach { (n, _, k) -> hits.row(n, icon = R.drawable.ic_sliders) { go(k) } }
                a.take(14).forEach { phone.item(hits, it) }; b.take(8).forEach { settingRow(hits, it, ::changed) }; if (hits.childCount == 0) { hits.text("Nothing here has that name."); hits.row("Look through the hidden settings", icon = R.drawable.ic_search) { phone.raw() } } } })
        with(rest) {
            val n = Updates.known(); if (n != null) row("Atlarilic OS ${n.version} is here", "Tap to see what is new", R.drawable.ic_download, tint = Pearl.look.good) { updates() }
            val ours = Allow.ours(this@Helm); if (!ours) row("Make everything work here", Allow.count(this@Helm), R.drawable.ic_drop) { allow() }
            head("This phone"); for (g in Phone.groups.filter { g -> ours || Phone.all.any { it.group == g && it.kind != "part" && (it.kind != "page" || Phone.opens(this@Helm, Phone.page(it.key))) } }) row(g, Phone.all.count { it.group == g }.let { count(it, "setting") }, Phone.icon(g)) { phone.group(g) }
            head("Home screen"); row("Water panel", "Brightness, volume, music and switches", R.drawable.ic_drop) { startActivity(Panel.intent(this@Helm)) }; row("Looks and home screen", count(own.size, "option"), R.drawable.ic_image) { looks() }
            head("System")
            Check.missing(this@Helm).let { m -> row("Check that everything works", if (m == 0) "Everything is allowed" else "${count(m, "thing")} to allow", if (m == 0) R.drawable.ic_check else R.drawable.ic_warn, tint = if (m == 0) Pearl.look.accent else Pearl.look.warn) { check() } }
            row("Atlarium", "Browser, mail, maps, chats and more", R.drawable.ic_download) { shop() }
            Google.state(this@Helm)?.let { row("Google services", if (it) "On" else "Off", R.drawable.ic_globe) { google() } }
            if (!ours) row("New versions", "Try Atlarilic and the whole system", R.drawable.ic_refresh) { Allow.go(this@Helm, Intent(Intent.ACTION_VIEW, android.net.Uri.parse(Updates.PAGE))) } else row("System updates", if (Updates.mine.isEmpty()) "" else "Version ${Updates.mine}", R.drawable.ic_refresh) { updates() }
            if (ours) row("Phone as a computer", "With a monitor, a TV or a mouse", R.drawable.ic_window) { computer() }
            if (ours) row("Windows programs", if (P.b("exe")) "On (experimental)" else "Off (experimental)", R.drawable.ic_window) { exe() }
            row("Move to another phone", "Take your contacts, messages and apps with you, also to other systems", R.drawable.ic_send) { move() }
            packageManager.getInstalledApplications(0).filter { mayGo(it.packageName) && !it.enabled }.forEach { p -> val n = if (p.packageName == MAKER) "Maker" else "PyCmd"; row("Bring $n back", "You removed it", R.drawable.ic_app) { Native.run({ Grip.ask("app.back", "app" to p.packageName) }, { note(it) }) { note("$n is back"); refresh() } } }
            if (ours) row("Hidden settings", "Everything Android remembers, by its inner name", R.drawable.ic_database) { phone.raw() }
            row("Android's own pages", "All the settings that came with Android", R.drawable.ic_window) { phone.more() }
            row("Restart or switch off", icon = R.drawable.ic_power) { if (!ours) { if (Hands.now?.performGlobalAction(6) != true) Allow.askHands(this@Helm) } else choose("Restart or switch off", listOf("Restart", "Switch off")) { i -> Native.run({ Grip.ask(if (i == 0) "power.restart" else "power.off") }, { note(it) }) {} } }
        }
    }
    private fun allow() = open("Make everything work here") { text("This phone runs another Android, and that one asks before an app may do more. Switch on what you like, or everything, one after the other. You can take each of them back here at any time."); Allow.rows(this, this@Helm, ::refresh)
        head("With a computer"); row("Open the deeper settings", if (Allow.deep(this@Helm)) "Open. Night light, grey screen and many more work now" else "One command on a computer, for people who know adb. Tap to copy it", if (Allow.deep(this@Helm)) R.drawable.ic_check else R.drawable.ic_copy) { if (!Allow.deep(this@Helm)) copy("adb shell pm grant com.expstudio.atlarilic.shore android.permission.WRITE_SECURE_SETTINGS") } }
    /** Opens Android's list of sounds. */
    fun tone(kind: Int, now: android.net.Uri?) { if (!Allow.ours(this) && !Allow.settings(this)) return Allow.askSettings(this); toning = kind; runCatching { @Suppress("DEPRECATION") startActivityForResult(Intent(android.media.RingtoneManager.ACTION_RINGTONE_PICKER).putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_TYPE, kind).putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, false).putExtra(android.media.RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, now), 8) }.onFailure { note("This phone has no list of sounds") } }
    private var toning = 1
    private fun shop() { runCatching { startActivity(Intent().setClassName("com.expstudio.atlarilic.reef", "com.expstudio.atlarilic.reef.Starter")) }.onFailure { note("This needs the app Antivirus") } }
    /** On other phones Google's own services belong to the phone, and our switch would do nothing. */
    private fun theirs() = open("Google services") {
        val store = packageManager.getLaunchIntentForPackage("com.android.vending"); val here = runCatching { packageManager.getApplicationInfo(Google.GMS, 0).enabled }.getOrDefault(false)
        text(if (here) "This phone came with Google's own services and they are on. Atlarilic leaves them as they are, so apps, messages and payments through Google work as before." else "This phone has no Google services. Apps that need them may not work.")
        if (store != null) row("Google Play", "Apps, and the ways you pay", R.drawable.ic_app) { runCatching { startActivity(store) }.onFailure { note("That page did not open") } }
        if (here) row("Google account", "Accounts on this phone", R.drawable.ic_sliders) { runCatching { startActivity(Intent(Settings.ACTION_SYNC_SETTINGS)) }.onFailure { note("That page did not open") } }
        text("The free replacement for Google's services, microG, is only in the whole Atlarilic OS.")
    }
    private fun google() = if (!Google.free) theirs() else open("Google services") { val on = Google.state(this@Helm) ?: false; text(Google.WHAT)
        switch("Google services", if (on) "Google knows a number of this phone" else "This phone does not talk to Google", on) { v -> Native.run({ Grip.ask("google", "on" to v) }, ::note) { note(if (v) "On. Restart apps that missed it." else "Off"); refresh() } }
        if (on) { row("Google account", "Sign in for apps that want one. The phone itself never needs it", R.drawable.ic_app) { runCatching { startActivity(Intent(Settings.ACTION_ADD_ACCOUNT).putExtra(Settings.EXTRA_ACCOUNT_TYPES, arrayOf("com.google"))) }.onFailure { note("That page did not open") } }
            row("All its settings", "Push messages, place, self-check", R.drawable.ic_grid) { runCatching { startActivity(Intent("com.google.android.gms.settings.GOOGLE_SETTINGS").setPackage(Google.GMS)) }.recoverCatching { startActivity(Intent(Intent.ACTION_MAIN).setClassName(Google.GMS, "org.microg.gms.ui.SettingsActivity")) }.onFailure { note("That page did not open") } } }
        head("What does not work"); text("Google checks some apps, mostly banks, payments and a few games, for a phone it has approved itself. Those may refuse to start here. Paying in shops by holding the phone to the till does not work.") }
    private fun sites() = open("Websites as apps") {
        text("A website you add here sits between your apps and opens in the browser."); button("Add a website", icon = R.drawable.ic_plus) { ask("Address", "example.com", ok = "Next") { a -> val u = Sites.address(a); if (u == null) note("That is not a web address") else ask("Name", "Name", android.net.Uri.parse(u).host.orEmpty().removePrefix("www.").substringBefore('.').replaceFirstChar { it.uppercase() }, ok = "Add") { n -> Sites.add(this@Helm, Site(n.trim().ifEmpty { "Website" }, u, Pearl.look.accent)); refresh() } } }
        val mine = Sites.mine(); for (s in mine.filter { m -> Sites.known.none { it.url == m.url } }) row(s.name, s.url, R.drawable.ic_globe) { confirm("Remove ${s.name}?", "Only the icon goes. The website stays as it is.", "Remove") { Sites.remove(this@Helm, s.url); refresh() } }
        head("Often used"); for (s in Sites.known) switch(s.name, android.net.Uri.parse(s.url).host.orEmpty(), Sites.has(s)) { v -> if (v) Sites.add(this@Helm, s) else Sites.remove(this@Helm, s.url) }
    }
    private fun go(k: String) = when (k) { "apps" -> shop(); "google" -> google(); "sites" -> sites(); "updates" -> updates(); "computer" -> computer(); "exe" -> exe(); "move" -> move(); "raw" -> phone.raw(); "debug" -> Debug(this).open(); "looks" -> looks(); else -> phone.more() }
    private val PLACES = listOf(Triple("Google services", "microg play services google account push messages maps sign in", "google"), Triple("Atlarium", "store get apps install google play shop aurora browser mail gmail checklist", "apps"), Triple("Websites as apps", "gmail youtube maps web shortcut", "sites"), Triple("System updates", "new version upgrade ota", "updates"), Triple("Phone as a computer", "desktop dex monitor tv hdmi mouse keyboard touchpad windows taskbar", "computer"), Triple("Windows programs", "exe windows pc wine program game emulator experimental", "exe"), Triple("Move to another phone", "backup export leave iphone switch restore", "move"), Triple("Hidden settings", "raw all advanced", "raw"), Triple("Debugging", "log logcat crash memory cpu bug", "debug"), Triple("Looks and home screen", "theme wallpaper icons launcher", "looks"), Triple("Android's own pages", "settings classic", "more"))

    /** The one switch that has to be found before Windows programs run on this phone. */
    private fun exe() = open("Windows programs") {
        text("The app PC Apps opens Windows programs (.exe) right on the phone, with buttons on the screen that you can move. This is an experiment: small and older programs work best, big new games mostly do not.")
        switch("Open Windows programs", "Programs run in a sandbox and see none of your files", P.b("exe")) { v -> P.set("exe", v); changed("exe"); refresh() }
        if (P.b("exe")) button("Open PC Apps", icon = R.drawable.ic_window) { Native.run({ Phone.put(this@Helm, "global", "atlarilic_exe", "1") }, ::note) { packageManager.getLaunchIntentForPackage(EXE)?.let(::startActivity) ?: note("PC Apps is missing") } }
    }
    private fun looks() = open("Looks and home screen") {
        head("Looks"); val now = P.data("look")
        row("Ready-made looks", now ?: "${Looks.all.size} to start from", R.drawable.ic_image) { choose("Looks", Looks.all.map { it.name }, now) { Looks.use(Looks.all[it]); again() } }
        row("Surprise me", "A random look that stays readable", R.drawable.ic_star) { Looks.surprise(); again() }
        row("Save this look as a file", "Colours, water, motion, wallpaper and icons, to share or keep", R.drawable.ic_download) { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, "${(P.data("look") ?: "my look").lowercase().replace(' ', '-')}.atlarilic-look.json"), 10) }
        row("Open a look file", "Only the look changes, nothing else", R.drawable.ic_image) { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 11) }
        row("Choose a wallpaper photo", icon = R.drawable.ic_image) { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 5) }
        row(P.def("flow_tiles").title, count(Quick.chosen().size, "button"), R.drawable.ic_drop) { sheet(P.def("flow_tiles").title) { d -> val on = Quick.chosen().map { it.key }.toMutableSet(); for (t in Quick.all) switch(Quick.name(t.key), "", t.key in on) { if (it) on.add(t.key) else on.remove(t.key); P.save("flow_tiles", on.joinToString(",")) }; button("Done") { d.dismiss(); refresh() } } }
        row("Timer", "A bowl that runs dry", R.drawable.ic_clock) { Tools.open(this@Helm, "timer") }; row("Spirit level", "Is the shelf straight?", R.drawable.ic_level) { Tools.open(this@Helm, "level") }
        head("Options"); settings(this, ::changed)
        head("Apps")
        row("Websites as apps", count(Sites.mine().size, "website"), R.drawable.ic_globe) { sites() }
        row("Hidden apps", count(Apps.list.count { it.hidden }, "app"), R.drawable.ic_eye) { Act2.pick(this@Helm, "Hidden apps", Apps.list.filter { it.hidden }.map { it.id }.toSet()) { s -> Apps.list.forEach { Apps.setOver(it.id, "hide", if (it.id in s) "1" else null) }; refresh() } }
        row("Apps allowed during focus", count(Focus.apps().count { it.isNotEmpty() }, "app"), R.drawable.ic_moon) { Act2.pick(this@Helm, "Allowed during focus", Focus.apps()) { P.save("focus", it.joinToString("\n")); refresh() } }
        row("Apps shown in kid mode", count(Apps.kids().count { it.isNotEmpty() }, "app"), R.drawable.ic_lock) { Act2.pick(this@Helm, "Shown in kid mode", Apps.kids()) { P.save("kids", it.joinToString("\n")); refresh() } }
        head("Permissions")
        row("Make this the home app", icon = R.drawable.ic_check) { homeRole(this@Helm) }
        row("Gestures and side panel", if (Hands.now != null) "On" else "Off", R.drawable.ic_app) { Allow.askHands(this@Helm) }
        row("Notification badges", if (Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true) "On" else "Off", R.drawable.ic_bell) { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        head("Backup")
        row("Save my setup to a file", icon = R.drawable.ic_download) { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, "atlarilic-setup.json"), 6) }
        row("Load a setup", icon = R.drawable.ic_undo) { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 7) }
        row("Share my look", "Sends the options as text", R.drawable.ic_share) { val o = JSONObject(); P.all.filter { it.app == "shore" && it.type != "act" && it.key != "pin" && it.key != "glance_name" }.forEach { f -> P.sp.getString(f.key, null)?.let { v -> o.put(f.key, v) } }; startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, o.toString()), "Share my look")) }
        row("Paste a look", icon = R.drawable.ic_copy) { ask("Paste a look", "Text from Share my look", ok = "Use it") { t -> runCatching { val o = JSONObject(t); val c = JSONObject(); o.keys().forEach { k -> if (!k.startsWith("data.") && k != "pin") c.put(k, o.getString(k)) }; P.import(c) }.onSuccess { again() }.onFailure { note("That is not a look") } } }
        row("Reset every option", "Your apps and pages stay where they are", R.drawable.ic_refresh, tint = Pearl.look.danger) { confirm("Reset every option?", "All ${P.sp.all.keys.count { !it.startsWith("data.") }} changed options go back to normal. Pages, folders and app names stay.", "Reset options") { P.all.filter { it.app == "shore" }.forEach { P.reset(it.key) }; again() } }
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (i.getStringExtra("page") == "updates") updates(); if (i.getStringExtra("page") == "exe") exe(); if (i.getStringExtra("page") == "home") Allow.home(this); if (i.getStringExtra("page") == "allow") allow() }
    override fun onCreate(b: android.os.Bundle?) { Phone.load(this); super.onCreate(b); Apps.load(this); Board.load(); Updates.plan(this); if (intent.getStringExtra("page") == "updates") updates(); if (intent.getStringExtra("page") == "computer") computer(); if (intent.getStringExtra("page") == "exe") exe(); if (b == null && intent.getStringExtra("page") == "home") Allow.home(this); if (intent.getStringExtra("page") == "allow") allow(); intent.getStringExtra("find")?.let { k -> Phone.all.find { it.key == k }?.let { phone.group(it.group) } }; intent.getStringExtra("group")?.let { g -> open(g) { P.all.filter { it.app == "shore" && it.group == g && it.type != "act" }.forEach { settingRow(this, it, ::changed) } } } }
    private val themed = setOf("theme", "night_from", "night_to", "accent", "accent_all", "accent_wall", "tint", "contrast", "radius", "shimmer", "shimmer_width", "tilt", "press", "text_scale", "font", "bold", "motion", "bounce", "haptics", "water", "water_waves", "water_thick", "water_shine", "water_ripple", "water_lean", "water_sound", "water_calm")
    override fun onResume() { super.onResume(); window.decorView.postDelayed({ if (!isDestroyed && hasWindowFocus()) Allow.next(this) }, 450) }
    private fun changed(k: String) { if (k.startsWith("glass_")) Hands.now?.film(); if (k == "flow_pull") { val h = Hands.now; if (h != null) h.pull() else if (P.s(k) != "none") Allow.askHands(this) }; if (k == "drink") Glass.plan(this); if (k == "exe") { val v = if (P.b("exe")) "1" else "0"; Native.run({ Phone.put(this, "global", "atlarilic_exe", v) }, ::note) {}; return }; P.save("look", null); if (k in themed) window.decorView.post { again() } else if (k == "kids" && P.b("kids") && P.s("pin").isEmpty()) ask("Choose a PIN for leaving kid mode", "PIN", secret = true) { P.set("pin", it) } }
    private fun again() { Theme.apply(this); Pearl.window(this); contentResolver.notifyChange(Pearl.THEME, null); refresh() }
    @Deprecated("Deprecated in Java") override fun onActivityResult(q: Int, r: Int, d: Intent?) {
        if (q == 9) { Allow.answered(this, r == RESULT_OK); return refresh() }
        if (q == 8 && r == RESULT_OK) { @Suppress("DEPRECATION") val t = d?.getParcelableExtra<android.net.Uri>(android.media.RingtoneManager.EXTRA_RINGTONE_PICKED_URI); return Native.run({ if (Allow.ours(this)) Phone.put(this, "system", when (toning) { 1 -> "ringtone"; 2 -> "notification_sound"; else -> "alarm_alert" }, t?.toString()) else android.media.RingtoneManager.setActualDefaultRingtoneUri(this, toning, t) }, ::note) { refresh() } }
        val u = d?.data ?: return; if (r != RESULT_OK) return
        runCatching { when (q) {
            5 -> { contentResolver.openInputStream(u)!!.use { i -> File(filesDir, "wall").outputStream().use { i.copyTo(it) } }; P.set("wall", "photo"); P.save("wallAt", "${System.currentTimeMillis()}"); note("Wallpaper set") }
            6 -> { contentResolver.openOutputStream(u)!!.use { it.write(P.export().apply { remove("pin") }.toString(1).toByteArray()) }; note("Setup saved") }
            10 -> { val o = JSONObject(); lookKeys().forEach { f -> o.put(f.key, P.sp.getString(f.key, null) ?: f.default) }; contentResolver.openOutputStream(u)!!.use { it.write(JSONObject().put("atlarilic_look", 1).put("name", P.data("look") ?: "My look").put("set", o).toString(1).toByteArray()) }; note("Look saved") }
            11 -> { val f = JSONObject(contentResolver.openInputStream(u)!!.use { String(it.readBytes().also { b -> require(b.size < 1_000_000) }) }); val o = f.getJSONObject("set"); val ok = lookKeys().associateBy { it.key }; var n = 0
                // Only options of the look, and only values that fit them: a file cannot change anything else.
                o.keys().forEach { k -> val d = ok[k] ?: return@forEach; val v = o.getString(k); if (fits(d, v)) { P.set(k, v); n++ } }; P.save("look", f.optString("name").take(40).ifEmpty { null }); Apps.forgetIcons(); note(if (n == 0) "That file has no look in it" else "Look loaded"); again() }
            7 -> { P.import(JSONObject(contentResolver.openInputStream(u)!!.use { String(it.readBytes()) }).apply { remove("pin") }); note("Setup loaded"); again() }
        } }.onFailure { note("That file could not be used") }
    }
    private fun lookKeys() = P.all.filter { it.app == "shore" && it.type != "act" && it.group in setOf("Colour and surface", "Water", "Text and motion", "Wallpaper", "Icons", "Clock and facts") && it.key != "glance_name" }
    private fun fits(d: Feature, v: String) = runCatching { when (d.type) { "bool" -> v == "true" || v == "false"; "int" -> v.toIntOrNull()?.let { it in d.range } == true; "pick" -> v in d.choices && !(d.key == "wall" && v == "photo"); "color" -> Regex("#[0-9A-Fa-f]{6,8}").matches(v); else -> v.length < 200 } }.getOrDefault(false)
    companion object { fun homeRole(a: Activity) = Allow.home(a) }
}

/** First start: white, one thing at a time, and every step can be skipped. */
class Setup : Screen() {
    private val steps = listOf("hello", "internet", "look", "read", "home", "google", "apps", "sites", "safe", "finish", "end").filter { it != "google" || java.io.File("/system/etc/microg.xml").exists() }
    private var step = 0
    override fun onCreate(b: android.os.Bundle?) { P.init(this); Phone.load(this); step = P.data("step")?.toIntOrNull()?.coerceIn(steps.indices) ?: 0; super.onCreate(b); inFront(); Apps.load(this) }
    /** A new phone greets its user instead of showing a lock screen. As soon as there is a PIN, the lock is in front again. */
    private fun inFront(): Boolean { val free = !getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure; if (android.os.Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(free); setTurnScreenOn(free) }; return free }
    override fun onResume() { super.onResume(); val k = getSystemService(android.app.KeyguardManager::class.java); if (inFront() && k.isKeyguardLocked) k.requestDismissKeyguard(this, null); window.decorView.postDelayed({ if (!isDestroyed && hasWindowFocus()) Allow.next(this) }, 450) }
    private fun online(): Boolean { val m = getSystemService(android.net.ConnectivityManager::class.java); return m.getNetworkCapabilities(m.activeNetwork)?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true }
    private fun page(action: String, or: String = "This phone does not have that page") { runCatching { startActivity(Intent(action)) }.onFailure { note(or) } }
    private fun put(space: String, key: String, v: String) = Native.run({ Phone.put(this, space, key, v) }, ::note) { }
    override fun home() = Page("") { if (step in 1 until steps.size - 1) { bar(step / (steps.size - 1f)); space(6) }; when (steps[step]) {
        "hello" -> { space(110); mark(); big("Atlarilic OS"); text("Let's make this phone yours. It takes about three minutes. You can skip any step and change everything later in Control."); space(28); button("Get started") { next() }; row("Language", java.util.Locale.getDefault().displayName, R.drawable.ic_globe) { page(Settings.ACTION_LOCALE_SETTINGS) }; button("Skip setup", false) { done() } }
        "internet" -> { big("Go online"); val on = online(); text(if (on) "You are online." else "Pick your Wi-Fi, so apps and updates can come in. Without it everything on the phone still works."); row(if (on) "Connected" else "Choose Wi-Fi", icon = if (on) R.drawable.ic_check else R.drawable.ic_wave, tint = if (on) Pearl.look.good else Pearl.look.accent) { page(Settings.ACTION_WIFI_SETTINGS) }; if (packageManager.hasSystemFeature("android.hardware.telephony")) row("SIM and mobile data", icon = R.drawable.ic_network) { page(Settings.ACTION_NETWORK_OPERATOR_SETTINGS) }; row("Bluetooth", "Headphones, watch or keyboard", R.drawable.ic_share) { page(Settings.ACTION_BLUETOOTH_SETTINGS) }; foot() }
        "look" -> { big("Choose a look"); text("Tap one to try it on."); for (l in Looks.all) row(l.name, icon = if (P.data("look") == l.name) R.drawable.ic_check else 0) { Looks.use(l); restyle() }; row("Surprise me", icon = R.drawable.ic_star) { Looks.surprise(); P.save("look", "Surprise"); restyle() }; foot() }
        "read" -> { big("Easy to read?"); text("This changes every app at once."); val now = Settings.System.getFloat(contentResolver, "font_scale", 1f); for ((n, v) in listOf("Small text" to .85f, "Normal text" to 1f, "Large text" to 1.15f, "Larger text" to 1.3f, "Very large text" to 1.5f)) row(n, icon = if (kotlin.math.abs(now - v) < .04f) R.drawable.ic_check else 0) { put("system", "font_scale", "$v") }
            switch("Dark apps", "Easier on the eyes at night", resources.configuration.uiMode and 0x30 == 0x20) { v -> Native.run({ Grip.ask("night", "on" to v) }, ::note) {} }; switch("24-hour clock", "", android.text.format.DateFormat.is24HourFormat(this@Setup)) { v -> put("system", "time_12_24", if (v) "24" else "12") }; foot() }
        "home" -> { big("How much fits on a page?"); for ((n, s, g) in listOf(Triple("Roomy", "4 across, large icons", listOf(4, 5, 64)), Triple("Balanced", "4 across", listOf(4, 6, 56)), Triple("Dense", "5 across, small icons", listOf(5, 7, 48)))) row(n, s, if (P.i("cols") == g[0] && P.i("rows") == g[1]) R.drawable.ic_check else 0) { P.set("cols", g[0]); P.set("rows", g[1]); P.set("icon_size", g[2]); refresh() }; head("What should we call you?"); field("Your name, if you like", P.s("glance_name")).addTextChangedListener(After { t -> P.set("glance_name", t.trim()); P.set("glance_greet", t.isNotBlank()) }); foot() }
        "google" -> { big("Google services?"); text(Google.WHAT); space(8); switch("Google services", "You can change this later in Control", Google.state(this@Setup) ?: false) { v -> Native.run({ Grip.ask("google", "on" to v) }, ::note) { refresh() } }; foot() }
        "apps" -> { big("Get your apps"); text("Browser, mail, maps, video, chats and more. Tick what you want and they install by themselves while you go on here."); val shop = Intent().setClassName("com.expstudio.atlarilic.reef", "com.expstudio.atlarilic.reef.Picks").putExtra("setup", true); space(8)
            button("Open the checklist", icon = R.drawable.ic_check) { @Suppress("DEPRECATION") runCatching { startActivityForResult(shop, 4) }.onFailure { note("This needs the app Antivirus") } }; button("Go on without apps", false) { next() } }
        "sites" -> { big("Websites as apps"); text("Google, Meta and others do not let new systems include their apps. Their websites do nearly the same. Tick some to put them between your apps."); for (s in Sites.known) switch(s.name, android.net.Uri.parse(s.url).host.orEmpty(), Sites.has(s)) { v -> if (v) Sites.add(this@Setup, s) else Sites.remove(this@Setup, s.url) }; foot() }
        "safe" -> { big("Keep others out"); val locked = getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure; text(if (locked) "Your screen lock is on. It also scrambles everything on the phone." else "Without a screen lock, whoever finds this phone can read all of it."); row(if (locked) "Screen lock is on" else "Set a PIN, pattern or password", icon = if (locked) R.drawable.ic_check else R.drawable.ic_lock, tint = if (locked) Pearl.look.good else Pearl.look.accent) { page("android.app.action.SET_NEW_PASSWORD") }
            if (packageManager.hasSystemFeature("android.hardware.fingerprint")) row("Add a fingerprint", icon = R.drawable.ic_scan) { page("android.settings.FINGERPRINT_ENROLL") }; row("Emergency information", "Blood type and who to call. Helpers can read it while the phone is locked", R.drawable.ic_warn) { page("android.settings.EDIT_EMERGENCY_INFO") }; foot() }
        "finish" -> { big(if (Allow.ours(this@Setup)) "Finishing touches" else "Make it work here"); text("Android asks once for each of these. Tap one, switch it on, and come back."); Allow.rows(this, this@Setup); foot() }
        else -> { space(70); mark(); big("You're set"); text("Swipe up for all your apps. Press and hold empty space for widgets, app groups and looks. Hold an app to float it, lock it or restyle it. Swipe down with two fingers for the water panel. Apps you ticked appear as they arrive."); space(20); button("Go to my home screen") { done() } }
    } }
    private fun Col.foot() { space(6); button("Next") { next() } }
    @Deprecated("Deprecated in Java") override fun onActivityResult(q: Int, r: Int, d: Intent?) { if (q == 4 && r == RESULT_OK && steps[step] == "apps") next(); if (q == 9) { Allow.answered(this, r == RESULT_OK); refresh() } }
    private fun Col.space(n: Int) = put(View(context), 0, context.dp(n))
    private fun Col.big(t: String): TextView = put(context.label(t, 34f, Pearl.look.ink, true), 8) { letterSpacing = -.02f; setPadding(context.dp(6), 0, 0, 0) }
    private fun Col.mark() { if (Pearl.look.water) return addView(Vessel(context, R.drawable.mark_shore, "", .6f).apply { importantForAccessibility = 2; pool.splash(.2f, 1.6f); jelly() }, android.widget.LinearLayout.LayoutParams(context.dp(116), context.dp(116)).apply { bottomMargin = context.dp(18) }); addView(android.widget.ImageView(context).apply { setImageResource(R.mipmap.icon_shore); importantForAccessibility = 2 }, android.widget.LinearLayout.LayoutParams(context.dp(92), context.dp(92)).apply { bottomMargin = context.dp(18) }) }
    private fun next() = to(step + 1)
    private fun to(n: Int) { step = n; P.save("step", "$n"); stack.last().scroll = 0; render(true) }
    private fun restyle() { Theme.apply(this); Pearl.window(this); refresh() }
    private fun done() { P.save("step", null); P.save("ready", "${System.currentTimeMillis()}"); finish() }
    override fun back() { if (step > 0) to(step - 1) }
}

/** microG, the free rebuild of Google's services that comes with the system. Null where it is missing. */
object Google { const val GMS = "com.google.android.gms"
    const val WHAT = "Many apps need Google for push messages, maps and sign in. Atlarilic has a free rebuild of those services, called microG, that tells Google much less. Google still gets a number for this phone and sees which apps get push messages."
    /** Whether the free rebuild is part of this system. */
    val free get() = java.io.File("/system/etc/microg.xml").exists()
    fun state(c: android.content.Context): Boolean? = runCatching { c.packageManager.getApplicationInfo(GMS, 0) }.getOrNull()?.enabled?.takeIf { free } }
