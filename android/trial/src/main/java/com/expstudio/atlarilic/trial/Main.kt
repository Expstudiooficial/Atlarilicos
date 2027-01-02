package com.expstudio.atlarilic.trial

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.expstudio.atlarilic.kit.*

/** Puts Atlarilic's apps on any Android, such as a virtual phone, so people can look before they change a real one. Nothing is downloaded: the apps are inside. */
class Main : Screen() {
    private class Part(val id: String, val name: String, val what: String) { val pkg = "com.expstudio.atlarilic.$id"; var says = "" }
    private companion object {
        val parts = listOf(Part("shore", "Home and Control", "The home screen and the settings"), Part("reef", "Antivirus and Store", "Checks apps and gets new ones"), Part("harbor", "Files", "Works like the explorer on a computer"),
            Part("aluminium", "Aluminium", "The browser"), Part("tide", "Cleaner", "Makes room"), Part("planner", "Planner", "Dates and to-dos"), Part("people", "People", "Contacts"), Part("shutter", "Camera", "Photos and level video"), Part("calls", "Calls", "The phone app"), Part("texts", "Texts", "Messages"),
            Part("fathom", "AI Chat", "With Atla, the AI that uses the phone for you"), Part("beacon", "Server", "Puts websites online"))
        var busy = false
        /** Every app of 1.6.0 or newer is new enough, except those that changed later: they name the first version with the change (1.6.1 is 10601).
         *  Add an app here when it changes, so people who have the rest only get that one again. */
        const val BASE = 10600L
        val since = mapOf("shutter" to 20000L, "fathom" to 20001L, "shore" to 20000L, "reef" to 20000L, "aluminium" to 20000L, "beacon" to 20000L)
    }
    @Suppress("DEPRECATION") private fun number(pkg: String): Long = runCatching { packageManager.getPackageInfo(pkg, 0).let { if (android.os.Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() } }.getOrDefault(-1L)
    private fun have(p: Part) = number(p.pkg) >= 0
    /** Installed and as new as the one inside, or only older by a number while nothing in it changed. */
    private fun fresh(p: Part) = number(p.pkg) >= minOf(since[p.id] ?: BASE, number(packageName))
    override fun home() = Page("Try Atlarilic") {
        val left = parts.filter { !fresh(it) }; val old = left.count { have(it) }
        text(if (left.isEmpty()) if (isHome()) "Everything is here, and Atlarilic is your home screen. Press the home button." else "Everything is here. Make it the home screen and look around."
            else if (old == left.size) "A newer ${if (old == 1) "app is" else "$old apps are"} inside. Only ${if (old == 1) "that one is" else "those are"} installed again, the rest is up to date."
            else "This puts Atlarilic's apps on this Android. Your own system stays as it is, and you can uninstall every app again.")
        if (left.isNotEmpty()) button(if (busy) "Installing..." else if (left.size == parts.size) "Install everything" else if (old == left.size) "Update ${if (old == 1) left[0].name else "$old apps"}" else "Install the other ${left.size}", icon = R.drawable.ic_download) { if (!busy) start(left) }
        if (have(parts[0])) {
            if (!isHome()) button("Make it the home screen", icon = R.drawable.ic_check) { home("home") }
            button("Replace quick settings and more", isHome(), R.drawable.ic_drop) { home("allow") }; text("One page for everything Atlarilic can stand in for: quick settings, messages, wallpaper, browser, calls and texts. Android asks you each time, and each one can be taken back.")
            if (isHome()) button("Back to my old home screen", false) { runCatching { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }.onFailure { note("Uninstall Home and Control, and the old one is back") } }
        }
        if (have(parts[0])) button("Open Home", false) { packageManager.getLaunchIntentForPackage(parts[0].pkg)?.let { startActivity(it) } ?: startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(parts[0].pkg)) }
        head("Inside"); for (p in parts) if (fresh(p)) row(p.name, "Installed", R.drawable.ic_check, tint = Pearl.look.good) { packageManager.getLaunchIntentForPackage(p.pkg)?.let { startActivity(it) } }
            else row(p.name, p.says.ifEmpty { if (have(p)) "A newer one is inside. Tap to update only this one." else "${p.what}. Tap to install only this one." }, R.drawable.ic_download) { if (!busy) start(listOf(p)) }
        head("What is missing here"); text("Code, PC Apps, Macros, the desktop for a monitor and the guard that watches files all the time are parts of the system itself. They need the real Atlarilic OS, on a computer or on a phone.")
    }
    private fun isHome() = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == parts[0].pkg
    private fun home(page: String) { runCatching { startActivity(Intent(Intent.ACTION_MAIN).setClassName(parts[0].pkg, parts[0].pkg + ".Helm").putExtra("page", page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { note("Open Control and choose Make everything work here") } }
    private fun done() { busy = false; if (!isDestroyed) refresh() }
    private fun start(l: List<Part>) {
        if (!packageManager.canRequestPackageInstalls()) { note("Allow it here once, then come back"); runCatching { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }.onFailure { note("Allow installing unknown apps in this phone's settings") }; return }
        busy = true; refresh(); val c = applicationContext
        Native.run({ for (p in l) { p.says = "Installing"; Native.ui.post { if (!isDestroyed) refresh() }
            p.says = try { Adding.install(c, p.pkg, -1) { c.assets.open("apps/${p.id}.apk") }; "" } catch (e: EngineError) { e.message ?: "It did not work" } catch (e: Exception) { "Android did not take it: ${e.message}" } } }, { done() }) { done() }
    }
}
