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
            head("This phone"); for (g in Phone.groups) row(g, Phone.all.count { it.group == g }.let { count(it, "setting") }, Phone.icon(g)) { phone.group(g) }
            head("Home screen"); row("Looks and home screen", count(own.size, "option"), R.drawable.ic_image) { looks() }
            head("System")
            row("System updates", if (Updates.mine.isEmpty()) "" else "Version ${Updates.mine}", R.drawable.ic_refresh) { updates() }
            row("Move to another phone", "Take your contacts, messages and apps with you, also to other systems", R.drawable.ic_send) { move() }
            packageManager.getInstalledApplications(android.content.pm.PackageManager.MATCH_UNINSTALLED_PACKAGES).firstOrNull { it.packageName.startsWith(PYCMD) && it.flags and android.content.pm.ApplicationInfo.FLAG_INSTALLED == 0 }?.let { p -> row("Bring PyCmd back", "You removed it", R.drawable.ic_code) { Native.run({ Grip.ask("app.back", "app" to p.packageName) }, { note(it) }) { note("PyCmd is back"); refresh() } } }
            row("Hidden settings", "Everything Android remembers, by its inner name", R.drawable.ic_database) { phone.raw() }
            row("Android's own pages", "All the settings that came with Android", R.drawable.ic_window) { phone.more() }
            row("Restart or switch off", icon = R.drawable.ic_power) { choose("Restart or switch off", listOf("Restart", "Switch off")) { i -> Native.run({ Grip.ask(if (i == 0) "power.restart" else "power.off") }, { note(it) }) {} } }
        }
    }
    private fun go(k: String) = when (k) { "updates" -> updates(); "move" -> move(); "raw" -> phone.raw(); "debug" -> Debug(this).open(); "looks" -> looks(); else -> phone.more() }
    private val PLACES = listOf(Triple("System updates", "new version upgrade ota", "updates"), Triple("Move to another phone", "backup export leave iphone switch restore", "move"), Triple("Hidden settings", "raw all advanced", "raw"), Triple("Debugging", "log logcat crash memory cpu bug", "debug"), Triple("Looks and home screen", "theme wallpaper icons launcher", "looks"), Triple("Android's own pages", "settings classic", "more"))

    private fun looks() = open("Looks and home screen") {
        head("Looks"); val now = P.data("look")
        row("Ready-made looks", now ?: "Eight to start from", R.drawable.ic_image) { choose("Looks", Looks.all.map { it.name }, now) { Looks.use(Looks.all[it]); again() } }
        row("Surprise me", "A random look that stays readable", R.drawable.ic_star) { Looks.surprise(); again() }
        row("Choose a wallpaper photo", icon = R.drawable.ic_image) { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 5) }
        head("Options"); settings(this, ::changed)
        head("Apps")
        row("Hidden apps", count(Apps.list.count { it.hidden }, "app"), R.drawable.ic_eye) { Act2.pick(this@Helm, "Hidden apps", Apps.list.filter { it.hidden }.map { it.id }.toSet()) { s -> Apps.list.forEach { Apps.setOver(it.id, "hide", if (it.id in s) "1" else null) }; refresh() } }
        row("Apps allowed during focus", count(Focus.apps().count { it.isNotEmpty() }, "app"), R.drawable.ic_moon) { Act2.pick(this@Helm, "Allowed during focus", Focus.apps()) { P.save("focus", it.joinToString("\n")); refresh() } }
        row("Apps shown in kid mode", count(Apps.kids().count { it.isNotEmpty() }, "app"), R.drawable.ic_lock) { Act2.pick(this@Helm, "Shown in kid mode", Apps.kids()) { P.save("kids", it.joinToString("\n")); refresh() } }
        head("Permissions")
        row("Make this the home app", icon = R.drawable.ic_check) { homeRole(this@Helm) }
        row("Gestures and side panel", if (Hands.now != null) "On" else "Off", R.drawable.ic_app) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        row("Notification badges", if (Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true) "On" else "Off", R.drawable.ic_bell) { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        head("Backup")
        row("Save my setup to a file", icon = R.drawable.ic_download) { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, "atlarilic-setup.json"), 6) }
        row("Load a setup", icon = R.drawable.ic_undo) { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 7) }
        row("Share my look", "Sends the options as text", R.drawable.ic_share) { val o = JSONObject(); P.all.filter { it.app == "shore" && it.type != "act" && it.key != "pin" && it.key != "glance_name" }.forEach { f -> P.sp.getString(f.key, null)?.let { v -> o.put(f.key, v) } }; startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, o.toString()), "Share my look")) }
        row("Paste a look", icon = R.drawable.ic_copy) { ask("Paste a look", "Text from Share my look", ok = "Use it") { t -> runCatching { val o = JSONObject(t); val c = JSONObject(); o.keys().forEach { k -> if (!k.startsWith("data.") && k != "pin") c.put(k, o.getString(k)) }; P.import(c) }.onSuccess { again() }.onFailure { note("That is not a look") } } }
        row("Reset every option", "Your apps and pages stay where they are", R.drawable.ic_refresh, tint = Pearl.look.danger) { confirm("Reset every option?", "All ${P.sp.all.keys.count { !it.startsWith("data.") }} changed options go back to normal. Pages, folders and app names stay.", "Reset options") { P.all.filter { it.app == "shore" }.forEach { P.reset(it.key) }; again() } }
    }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); if (i.getStringExtra("page") == "updates") updates() }
    override fun onCreate(b: android.os.Bundle?) { Phone.load(this); super.onCreate(b); Apps.load(this); Board.load(); Updates.plan(this); if (intent.getStringExtra("page") == "updates") updates(); intent.getStringExtra("find")?.let { k -> Phone.all.find { it.key == k }?.let { phone.group(it.group) } }; intent.getStringExtra("group")?.let { g -> open(g) { P.all.filter { it.app == "shore" && it.group == g && it.type != "act" }.forEach { settingRow(this, it, ::changed) } } } }
    private val themed = setOf("theme", "night_from", "night_to", "accent", "accent_all", "accent_wall", "tint", "contrast", "radius", "shimmer", "shimmer_width", "tilt", "press", "text_scale", "font", "bold", "motion", "bounce", "haptics")
    private fun changed(k: String) { P.save("look", null); if (k in themed) window.decorView.post { again() } else if (k == "kids" && P.b("kids") && P.s("pin").isEmpty()) ask("Choose a PIN for leaving kid mode", "PIN", secret = true) { P.set("pin", it) } }
    private fun again() { Theme.apply(this); Pearl.window(this); contentResolver.notifyChange(Pearl.THEME, null); refresh() }
    @Deprecated("Deprecated in Java") override fun onActivityResult(q: Int, r: Int, d: Intent?) {
        val u = d?.data ?: return; if (r != RESULT_OK) return
        runCatching { when (q) {
            5 -> { contentResolver.openInputStream(u)!!.use { i -> File(filesDir, "wall").outputStream().use { i.copyTo(it) } }; P.set("wall", "photo"); P.save("wallAt", "${System.currentTimeMillis()}"); note("Wallpaper set") }
            6 -> { contentResolver.openOutputStream(u)!!.use { it.write(P.export().apply { remove("pin") }.toString(1).toByteArray()) }; note("Setup saved") }
            7 -> { P.import(JSONObject(contentResolver.openInputStream(u)!!.use { String(it.readBytes()) }).apply { remove("pin") }); note("Setup loaded"); again() }
        } }.onFailure { note("That file could not be used") }
    }
    companion object { fun homeRole(a: Activity) { if (Build.VERSION.SDK_INT >= 29) { val m = a.getSystemService(RoleManager::class.java); if (m.isRoleHeld(RoleManager.ROLE_HOME)) Toast(a) else @Suppress("DEPRECATION") a.startActivityForResult(m.createRequestRoleIntent(RoleManager.ROLE_HOME), 9) } else a.startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
        private fun Toast(a: Activity) = android.widget.Toast.makeText(a, "This already is your home app", 0).show() }
}

/** First start: white, short, and every step can be skipped. */
class Setup : Screen() {
    private var step = 0
    override fun home() = Page("") { when (step) {
        0 -> { space(110); mark(); big("Atlarilic OS"); text("Your phone, arranged your way. Four short steps, and everything can be changed later in Control."); space(28); button("Get started") { next() }; button("Skip setup", false) { done() } }
        1 -> { big("Choose a look"); text("Tap one to try it on."); for (l in Looks.all) row(l.name, icon = if (P.data("look") == l.name) R.drawable.ic_check else 0) { Looks.use(l); restyle() }; row("Surprise me", icon = R.drawable.ic_star) { Looks.surprise(); P.save("look", "Surprise"); restyle() }; button("Next") { next() } }
        2 -> { big("How much fits on a page?"); for ((n, s, g) in listOf(Triple("Roomy", "4 across, large icons", listOf(4, 5, 64)), Triple("Balanced", "4 across", listOf(4, 6, 56)), Triple("Dense", "5 across, small icons", listOf(5, 7, 48)))) row(n, s, if (P.i("cols") == g[0] && P.i("rows") == g[1]) R.drawable.ic_check else 0) { P.set("cols", g[0]); P.set("rows", g[1]); P.set("icon_size", g[2]); refresh() }; head("What should we call you?"); field("Your name, if you like", P.s("glance_name")).addTextChangedListener(object : android.text.TextWatcher { override fun afterTextChanged(s: android.text.Editable) { P.set("glance_name", s.trim()); P.set("glance_greet", s.isNotBlank()) }; override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} }); button("Next") { next() } }
        3 -> { big("Finishing touches"); row("Use the Atlarilic home screen", icon = R.drawable.ic_check) { Helm.homeRole(this@Setup) }; row("Turn on gestures and the side panel", "Opens Android's accessibility list. Pick Atlarilic gestures.", R.drawable.ic_app) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }; row("Turn on notification badges", icon = R.drawable.ic_bell) { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }; button("Next") { next() } }
        else -> { space(70); mark(); big("You're set"); text("Swipe up for all your apps. Press and hold empty space for widgets, app groups and looks. Hold an app to float it, lock it or restyle it."); space(20); button("Go to my home screen") { done() } }
    } }
    private fun Col.space(n: Int) = put(View(context), 0, context.dp(n))
    private fun Col.big(t: String): TextView = put(context.label(t, 34f, Pearl.look.ink, true), 8) { letterSpacing = -.02f; setPadding(context.dp(6), 0, 0, 0) }
    private fun Col.mark() { addView(android.widget.ImageView(context).apply { setImageResource(R.mipmap.icon_shore); importantForAccessibility = 2 }, android.widget.LinearLayout.LayoutParams(context.dp(92), context.dp(92)).apply { bottomMargin = context.dp(18) }) }
    private fun next() { step++; stack.last().scroll = 0; render(true) }
    private fun restyle() { Theme.apply(this); Pearl.window(this); refresh() }
    private fun done() { P.save("ready", "${System.currentTimeMillis()}"); finish() }
    override fun back() { if (step > 0) { step--; render(true) } }
}
