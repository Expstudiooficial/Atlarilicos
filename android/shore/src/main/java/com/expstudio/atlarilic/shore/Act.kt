package com.expstudio.atlarilic.shore

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import com.expstudio.atlarilic.kit.*

/** Opening apps, alone, floating or together. */
object Open {
    private var cascade = 0
    private fun floating(c: Context, k: Int): Bundle {
        val m = c.resources.displayMetrics; val w = m.widthPixels * P.i("float_w") / 100; val h = m.heightPixels * P.i("float_h") / 100
        val step = if (P.b("float_cascade")) c.dp(26) * (k % 6) else 0; val x = ((m.widthPixels - w) / 2 + step - c.dp(40)).coerceIn(0, m.widthPixels - w); val y = ((m.heightPixels - h) / 3 + step).coerceIn(0, m.heightPixels - h)
        return freeform(Rect(x, y, x + w, y + h))
    }
    /** 5 is Android's freeform window mode. Systems without it ignore the request and open full screen. */
    private fun freeform(r: Rect, screen: Int = -1): Bundle = ActivityOptions.makeBasic().setLaunchBounds(r).apply { if (screen >= 0) launchDisplayId = screen }.toBundle().apply { putInt("android.activity.windowingMode", 5) }
    fun app(c: Context, a: App, float: Boolean = P.b("float_on"), bounds: Rect? = null, adjacent: Boolean = false, screen: Int = -1) {
        val lim = Apps.over(a.id, "limit")?.toIntOrNull(); val day = java.time.LocalDate.now().toString()
        if (lim != null) { val (d, n) = (P.data("opens.${a.id}") ?: "$day 0").split(' '); val k = if (d == day) n.toInt() else 0; if (k >= lim) { android.widget.Toast.makeText(c, "You have opened ${a.name} $lim times today. That was your limit.", 1).show(); return }; P.save("opens.${a.id}", "$day ${k + 1}") }
        if (Focus.on() && a.id !in Focus.apps()) { android.widget.Toast.makeText(c, "${a.name} is resting until ${P.i("focus_to")}:00", 1).show(); return }
        val i = Apps.startIntent(c, a); if (adjacent) i.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        val go = { Apps.used(a.id); runCatching { val o = if (bounds != null) freeform(bounds, screen) else if (float) floating(c, cascade++) else null; if (a.cut != null) c.getSystemService(android.content.pm.LauncherApps::class.java).startShortcut(a.cut, null, o) else c.startActivity(i, o) }.onFailure { android.widget.Toast.makeText(c, "${a.name} could not be opened", 0).show() }; Unit }
        if (a.locked && P.s("pin").isNotEmpty() && c !is Activity) android.widget.Toast.makeText(c, "${a.name} is locked. Open it from the home screen.", 1).show()
        else if (a.locked && P.s("pin").isNotEmpty() && c is Activity) c.ask("Enter your PIN to open ${a.name}", "PIN", ok = "Open", secret = true) { if (it == P.s("pin")) go() else android.widget.Toast.makeText(c, "Wrong PIN", 0).show() } else go()
    }
    /** Several apps at once: side by side, in a grid, or cascading. */
    fun group(c: Context, apps: List<App>) {
        val m = c.resources.displayMetrics; val (w, h) = m.widthPixels to m.heightPixels
        when (P.s("pair_layout")) {
            "split" -> { apps.firstOrNull()?.let { app(c, it, false) }; apps.getOrNull(1)?.let { b -> Native.ui.postDelayed({ app(c, b, false, adjacent = true) }, 700) } }
            "cascade" -> apps.forEach { app(c, it, true) }
            else -> { val n = apps.size; val cols = if (w > h || n > 2) 2 else 1; val rows = (n + cols - 1) / cols; val top = c.dp(40); apps.forEachIndexed { i, a -> val x = i % cols * w / cols; val y = top + i / cols * (h - top) / rows; app(c, a, true, Rect(x, y, x + w / cols, y + (h - top) / rows)) } }
        }
    }
}
object Focus {
    fun on(): Boolean { if (!P.b("focus")) return false; val h = java.time.LocalTime.now().hour; val (a, b) = P.i("focus_from") to P.i("focus_to"); return if (a <= b) h in a until b else h >= a || h < b }
    fun apps(): Set<String> = (P.data("focus")?.split('\n') ?: emptyList()).toSet()
}

/** Everything a gesture can do. */
object Act {
    /** Opens Atla over whatever is there. It lives in AI Chat. */
    fun atla(c: Context) { runCatching { c.startActivity(Intent("com.expstudio.atlarilic.ATLA").setPackage("com.expstudio.atlarilic.fathom").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { android.widget.Toast.makeText(c, "AI Chat is not installed", 1).show() } }
    fun run(h: Home, k: String) {
        when (k) {
            "a_flow" -> Hands.now?.flow() ?: h.flow()
            "a_note" -> h.sticky(null)
            "a_undo" -> if (Board.undo()) { h.build(); h.note("Undone") } else h.note("There is nothing to undo")
            "a_none" -> {}
            "a_drawer" -> h.drawer(false)
            "a_search" -> h.drawer(true)
            "a_helm" -> h.startActivity(Intent(h, Helm::class.java))
            "a_home_page" -> h.goHome()
            "a_notifications" -> hands(h, AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) { shade(h, "expandNotificationsPanel") }
            "a_quick" -> hands(h, AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS) { shade(h, "expandSettingsPanel") }
            "a_recents" -> hands(h, AccessibilityService.GLOBAL_ACTION_RECENTS)
            "a_lock" -> hands(h, AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            "a_screenshot" -> hands(h, AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
            "a_power" -> hands(h, AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
            "a_volume" -> h.getSystemService(AudioManager::class.java).adjustSuggestedStreamVolume(AudioManager.ADJUST_SAME, AudioManager.STREAM_MUSIC, AudioManager.FLAG_SHOW_UI)
            "a_dark" -> { P.set("theme", if (Pearl.look.dark) "light" else "dark"); h.restyle() }
            "a_surprise" -> { Looks.surprise(); h.restyle() }
            "a_next_look" -> { Looks.next(); h.restyle() }
            "a_last_app" -> Apps.recent(1).firstOrNull()?.let { Open.app(h, it) }
            "a_atla" -> atla(h)
            "a_fathom" -> Apps.byPkg("com.expstudio.atlarilic.fathom")?.let { Open.app(h, it) } ?: h.note("AI Chat is not installed")
            "a_console" -> Apps.list.firstOrNull { "pycmd" in it.pkg }?.let { Open.app(h, it) } ?: h.note("PyCmd is not installed")
            "a_float_last" -> Apps.recent(1).firstOrNull()?.let { Open.app(h, it, true) }
            "a_lock_board" -> { P.set("lock_board", !P.b("lock_board")); h.note(if (P.b("lock_board")) "Home screen locked" else "Home screen unlocked") }
            "a_wifi" -> h.startActivity(Intent(if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS))
            else -> Quick.tap(h, k)
        }
    }
    private fun hands(h: Home, action: Int, other: (() -> Boolean)? = null) {
        if (Hands.now?.performGlobalAction(action) == true || other?.invoke() == true) return
        h.confirm("Turn on Atlarilic gestures", "Android only lets an accessibility service do this. Find Atlarilic gestures in the list and switch it on. It cannot read your screen.", "Open settings") { h.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
    }
    @android.annotation.SuppressLint("WrongConstant", "PrivateApi")
    private fun shade(h: Home, m: String) = runCatching { Class.forName("android.app.StatusBarManager").getMethod(m).invoke(h.getSystemService("statusbar")) }.isSuccess
}

/** Ready-made looks, and random ones that still pass the contrast rules. */
object Looks {
    class L(val name: String, vararg val set: Pair<String, Any>)
    val all = listOf(
        L("Water", "theme" to "auto", "accent" to "#0F74BD", "wall" to "water", "wall_color" to "#E6F4FC", "wall_color2" to "#8CC6EC", "icon_shape" to "pebble", "icon_skin" to "original", "glance_style" to "big", "tint" to 40, "water" to true),
        L("Water drops", "theme" to "light", "accent" to "#0B7FA8", "wall" to "water", "wall_color" to "#E9F8FA", "wall_color2" to "#7FD0DE", "icon_shape" to "circle", "icon_skin" to "water", "glance_style" to "water", "tint" to 55, "water" to true),
        L("Midnight sea", "theme" to "dark", "accent" to "#2C8FE0", "wall" to "water", "wall_color" to "#BFE0F5", "wall_color2" to "#2F7FC0", "icon_shape" to "squircle", "icon_skin" to "original", "glance_style" to "water", "tint" to 60, "water" to true),
        L("Pearl", "water" to false, "theme" to "auto", "accent" to "#0B6E78", "wall" to "pearl", "icon_shape" to "pebble", "icon_skin" to "original", "glance_style" to "big", "tint" to 0),
        L("Paper", "theme" to "light", "accent" to "#10243A", "wall" to "solid", "wall_color" to "#F4F1EA", "icon_shape" to "rounded", "icon_skin" to "pearl", "glance_style" to "words", "tint" to 0),
        L("Deep sea", "theme" to "dark", "accent" to "#1E9AA8", "wall" to "tide", "wall_color" to "#07202E", "wall_color2" to "#1E9AA8", "icon_shape" to "circle", "icon_skin" to "tinted", "glance_style" to "stack", "tint" to 60),
        L("Lagoon", "theme" to "light", "accent" to "#1E8E7A", "wall" to "tide", "wall_color" to "#E8F6F2", "wall_color2" to "#5CC2AE", "icon_shape" to "shell", "icon_skin" to "pearl", "glance_style" to "big", "tint" to 40),
        L("Night watch", "theme" to "dark", "accent" to "#E0A100", "wall" to "stars", "icon_shape" to "hexagon", "icon_skin" to "outline", "glance_style" to "minimal", "tint" to 0),
        L("Coral", "theme" to "light", "accent" to "#D9573B", "wall" to "gradient", "wall_color" to "#FFF3EC", "wall_color2" to "#FFD9C7", "icon_shape" to "flower", "icon_skin" to "original", "glance_style" to "analog", "tint" to 30),
        L("Ink", "theme" to "light", "accent" to "#111111", "wall" to "solid", "wall_color" to "#FFFFFF", "icon_shape" to "square", "icon_skin" to "mono", "glance_style" to "minimal", "tint" to 0),
        L("Harbour lights", "theme" to "dark", "accent" to "#2F6FDE", "wall" to "gradient", "wall_color" to "#0B1424", "wall_color2" to "#1E3A6B", "icon_shape" to "squircle", "icon_skin" to "original", "glance_style" to "big", "tint" to 25),
    )
    fun use(l: L) { l.set.forEach { P.set(it.first, it.second) }; P.save("look", l.name); Apps.forgetIcons() }
    fun next() = use(all[(all.indexOfFirst { it.name == P.data("look") } + 1) % all.size])
    fun surprise() {
        val r = java.util.Random(); fun hsv(s: Float, v: Float, h: Float) = "#%06X".format(android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)) and 0xffffff)
        val h = r.nextFloat() * 360; val dark = r.nextInt(3) == 0
        P.set("accent", hsv(.55f + r.nextFloat() * .4f, .45f + r.nextFloat() * .4f, h)); P.set("theme", if (dark) "dark" else "light"); P.set("tint", r.nextInt(60))
        for (k in listOf("icon_shape", "icon_skin", "glance_style", "page_fx", "wall", "folder_look", "dock_style")) { val o = P.def(k).choices.filter { it != "photo" && it != "system" }; P.set(k, o[r.nextInt(o.size)]) }
        P.set("wall_color", hsv(if (dark) .6f else .08f, if (dark) .18f else .98f, h)); P.set("wall_color2", hsv(.35f, if (dark) .5f else .88f, h + 40)); Apps.forgetIcons()
    }
}
