package com.expstudio.atlarilic.shore

import android.accessibilityservice.AccessibilityService
import android.content.*
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.PixelFormat
import android.net.Uri
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.widget.*
import com.expstudio.atlarilic.kit.*
import java.time.LocalTime

/** Shares the look, and nothing else, with the other Atlarilic apps. */
class Theme : ContentProvider() {
    override fun onCreate() = true
    override fun query(u: Uri, a: Array<String>?, b: String?, c: Array<String>?, d: String?): Cursor { P.init(context!!); return MatrixCursor(arrayOf("k", "v")).apply { map(context!!).forEach { (k, v) -> addRow(arrayOf(k, v)) } } }
    override fun getType(u: Uri): String? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, a: String?, b: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, a: String?, b: Array<String>?) = 0
    companion object {
        fun night(c: Context): Boolean = if (P.s("theme") == "timed") { val h = LocalTime.now().hour; val (a, b) = P.i("night_from") to P.i("night_to"); if (a <= b) h in a until b else h >= a || h < b } else c.resources.configuration.uiMode and 0x30 == 0x20
        fun map(c: Context) = mapOf("theme" to P.s("theme"), "night" to "${night(c)}", "accent" to P.s("accent"), "tint" to "${P.i("tint")}", "contrast" to "${P.i("contrast")}", "radius" to "${P.i("radius")}", "shimmer" to "${P.i("shimmer")}", "shimmer_width" to "${P.i("shimmer_width")}", "tilt" to "${P.b("tilt")}", "press" to "${P.i("press")}", "text_scale" to "${P.i("text_scale")}", "font" to P.s("font"), "bold" to "${P.b("bold")}", "motion" to "${P.i("motion")}", "bounce" to "${P.i("bounce")}", "haptics" to P.s("haptics"),
            "water" to "${P.b("water")}", "water_waves" to "${P.i("water_waves")}", "water_thick" to "${P.i("water_thick")}", "water_shine" to "${P.i("water_shine")}", "water_ripple" to "${P.b("water_ripple")}", "water_lean" to "${P.b("water_lean")}", "water_sound" to "${P.b("water_sound")}", "water_calm" to "${P.b("water_calm")}")
        /** Hands the accent to Android's own colour engine, so quick settings, dialogs and other apps match. */
        private fun system(c: Context) {
            if (!P.b("accent_all") || c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != 0) return
            val a = P.s("accent").removePrefix("#").uppercase(); val k = "theme_customization_overlay_packages"; val r = c.contentResolver
            runCatching {
                val o = org.json.JSONObject(android.provider.Settings.Secure.getString(r, k) ?: "{}"); val t = "android.theme.customization."; if (o.optString(t + "system_palette") == a) return
                o.put(t + "system_palette", a).put(t + "accent_color", a).put(t + "color_source", "preset"); if (!o.has(t + "theme_style")) o.put(t + "theme_style", "TONAL_SPOT")
                android.provider.Settings.Secure.putString(r, k, o.toString())
            }
        }
        fun apply(c: Context) {
            if (P.b("accent_wall") && android.os.Build.VERSION.SDK_INT >= 27) runCatching { android.app.WallpaperManager.getInstance(c).getWallpaperColors(1)?.primaryColor?.toArgb()?.let { P.set("accent", "#%06X".format(it and 0xffffff)) } }
            Pearl.apply(map(c), c); system(c)
        }
    }
}

/** Counts for the badges, and the messages the water panel shows. They stay in memory and go nowhere. */
class Badges : NotificationListenerService() {
    /** One message as the panel shows it. */
    class Note(val key: String, val pkg: String, val title: String, val text: String, val go: android.app.PendingIntent?, val goes: Boolean, val clears: Boolean) { val id get() = key + title + text }
    /** What is there now, the newest first. Messages that stay on by themselves, such as music, are left to Android. */
    fun notes(): List<Note> = runCatching { activeNotifications.filter { it.isClearable && it.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY == 0 }.sortedByDescending { it.postTime }.map { s -> val e = s.notification.extras
        Note(s.key, s.packageName, e.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString().orEmpty(), (e.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(android.app.Notification.EXTRA_TEXT))?.toString().orEmpty(), s.notification.contentIntent, s.notification.flags and android.app.Notification.FLAG_AUTO_CANCEL != 0, s.isClearable) }.filter { it.title.isNotEmpty() || it.text.isNotEmpty() } }.getOrDefault(emptyList())
    fun gone(key: String) { runCatching { cancelNotification(key) } }
    fun clear() { runCatching { cancelAllNotifications() } }
    override fun onListenerConnected() { now = this; tally() }
    override fun onListenerDisconnected() { now = null }
    override fun onNotificationPosted(n: StatusBarNotification?) = tally()
    override fun onNotificationRemoved(n: StatusBarNotification?) = tally()
    private fun tally() { val m = runCatching { activeNotifications.filter { it.isClearable && it.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY == 0 }.groupingBy { it.packageName }.eachCount() }.getOrDefault(emptyMap()); Native.ui.post { if (m != Apps.badges) { Apps.badges = m; Home.shown?.window?.decorView?.let { inv(it) } } } }
    private fun inv(v: View) { v.invalidate(); if (v is ViewGroup) for (i in 0 until v.childCount) inv(v.getChildAt(i)) }
    companion object { var now: Badges? = null; private set }
}

/** System actions, and the side panel that opens apps in floating windows from anywhere. */
class Hands : AccessibilityService() {
    private var handle: View? = null; private var open: View? = null; private val wm by lazy { getSystemService(WindowManager::class.java) }
    val mouse by lazy { Mouse(this) }
    override fun onServiceConnected() { now = this; P.init(this); Theme.apply(this); Apps.load(this); panel(); film(); pull(); registerReceiver(lock, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_USER_PRESENT) }); mouse.listen(); PcMode.mend(); PcMode.listen(applicationContext); registerReceiver(power, IntentFilter(Intent.ACTION_POWER_CONNECTED).apply { addAction(Intent.ACTION_BATTERY_CHANGED) }) }
    override fun onUnbind(i: Intent?): Boolean { now = null; runCatching { unregisterReceiver(power) }; runCatching { unregisterReceiver(lock) }; top?.let { runCatching { wm.removeView(it) } }; top = null; stay(false); film?.let { runCatching { wm.removeView(it) } }; film = null; flow?.let { runCatching { wm.removeView(it) } }; flow = null; runCatching { mouse.stop() }; Arrow.hide(); shut(); handle?.let { wm.removeView(it) }; handle = null; return false }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    private fun shut() { open?.let { runCatching { wm.removeView(it) } }; open = null }
    private fun lp(w: Int, h: Int, g: Int, y: Int, flags: Int) = WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply { gravity = g; this.y = y }
    private var flow: View? = null; private var lamp: View? = null; val awake get() = lamp != null
    /** The water panel over whatever is open. */
    fun flow() {
        shut(); if (flow != null) return; val v = Flow(this, true) { flow?.let { runCatching { wm.removeView(it) } }; flow = null }
        // The whole screen with both bars of Android, so nothing behind it can be touched by accident.
        val p = lp(-1, -1, Gravity.TOP, 0, WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or if (android.os.Build.VERSION.SDK_INT >= 31) WindowManager.LayoutParams.FLAG_BLUR_BEHIND else 0).apply { if (android.os.Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES; if (android.os.Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0; flags = flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv(); if (android.os.Build.VERSION.SDK_INT >= 31) blurBehindRadius = dp(22); title = "Water panel" }
        if (runCatching { wm.addView(v, p) }.isSuccess) flow = v
    }
    private var top: View? = null
    private val lock = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_SCREEN_OFF) { flow?.let { runCatching { wm.removeView(it) } }; flow = null }; pull() } }
    override fun onConfigurationChanged(n: android.content.res.Configuration) { super.onConfigurationChanged(n); pull() }
    /** A clear strip over the status bar: pulling it down opens the water panel in place of Android's. It is away while the phone is locked, and on a phone held sideways, where games and films need the edge. */
    @android.annotation.SuppressLint("ClickableViewAccessibility", "InternalInsetResource", "DiscouragedApi")
    fun pull() {
        top?.let { runCatching { wm.removeView(it) } }; top = null; val how = P.s("flow_pull")
        if (how == "none" || getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked || getSystemService(android.os.PowerManager::class.java)?.isInteractive == false) return
        val bar = resources.getIdentifier("status_bar_height", "dimen", "android").let { if (it > 0) resources.getDimensionPixelSize(it) else dp(24) }; val m = android.graphics.Point().also { @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(it) }
        if (m.x > m.y && resources.configuration.smallestScreenWidthDp < 600) return
        val p = lp(if (how == "all") m.x else m.x / 2, maxOf(bar, dp(20)), Gravity.TOP or Gravity.RIGHT, 0, WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN).apply { title = "Pull for the water panel"; if (android.os.Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES; if (android.os.Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0 }
        val v = View(this); v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO; var y = 0f; var done = false
        v.setOnTouchListener { _, e -> when (e.actionMasked) { 0 -> { y = e.rawY; done = false }; 2 -> if (!done && e.rawY - y > dp(12)) { done = true; flow() } }; true }
        if (runCatching { wm.addView(v, p) }.isSuccess) top = v
    }
    /** A window of one dot that keeps the screen on. */
    fun stay(on: Boolean) { lamp?.let { runCatching { wm.removeView(it) } }; lamp = null; if (on) { val v = View(this); if (runCatching { wm.addView(v, lp(1, 1, Gravity.TOP or Gravity.LEFT, 0, WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)) }.isSuccess) lamp = v } }
    private var film: View? = null
    /** Puts the coloured glass over the screen, or takes it away. */
    fun film() { film?.let { runCatching { wm.removeView(it) } }; film = null; if (!Allow.has("warm") && !Allow.has("dim")) return
        val m = android.graphics.Point().also { @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(it) }; val k = maxOf(m.x, m.y)
        val v = Film(this); if (runCatching { wm.addView(v, lp(k, k, Gravity.TOP or Gravity.LEFT, 0, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN).apply { title = "Coloured glass"; if (android.os.Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES; if (android.os.Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0 }) }.isSuccess) film = v }
    private var told = false
    private val power = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_POWER_CONNECTED) { if (P.b("charge_show")) fill(); return }
        val n = i.getIntExtra("level", 0) * 100 / maxOf(1, i.getIntExtra("scale", 100)); val want = P.i("charge_tell"); if (i.getIntExtra("plugged", 0) == 0) told = false
        else if (want > 0 && n >= want && !told) { told = true; notify(c, 64, "The battery is at $n%", "You wanted to know. Taking the charger out now keeps the battery young.", R.drawable.ic_battery, Helm::class.java) }
    } }
    /** The charger went in: a bowl fills up to where the battery is. Touches go through it. */
    private fun fill() {
        if (getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(0)?.state != Display.STATE_ON) return
        val n = Quick.power(this); val r = Ring(this, "$n%", "charging", 0f, Pearl.look.good)
        if (runCatching { wm.addView(r, lp(dp(230), dp(230), Gravity.CENTER, 0, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)) }.isFailure) return
        r.alpha = 0f; r.animate().alpha(1f).setDuration(200).start(); r.postDelayed({ r.set("$n%", "charging", n / 100f) }, 150); r.postDelayed({ r.animate().alpha(0f).setDuration(300).withEndAction { runCatching { wm.removeView(r) } }.start() }, 2600)
    }
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    fun panel() {
        shut(); handle?.let { runCatching { wm.removeView(it) } }; handle = null
        if (!P.b("panel")) return
        val left = P.s("panel_side") == "left"; val g = (if (left) Gravity.LEFT else Gravity.RIGHT) or Gravity.TOP; val y = resources.displayMetrics.heightPixels * P.i("panel_y") / 100
        val v = FrameLayout(this).apply { contentDescription = "Open the side panel"; addView(View(context).apply { background = pearl(Pearl.look.accent, 6, false); alpha = P.i("panel_alpha") / 100f }, FrameLayout.LayoutParams(dp(5), -1, if (left) Gravity.LEFT else Gravity.RIGHT)) }
        var x = 0f; v.setOnTouchListener { _, e -> if (e.actionMasked == 0) x = e.rawX else if (e.actionMasked == 2 && kotlin.math.abs(e.rawX - x) > dp(14) && open == null) show(g, y, left); true }; v.setOnClickListener { show(g, y, left) }
        // Android sometimes connects this service twice in a row, and the first connection is already dead. The second one draws it.
        if (runCatching { wm.addView(v, lp(dp(18), dp(P.i("panel_size")), g, y, 0)) }.isSuccess) handle = v
    }
    private fun show(g: Int, y: Int, left: Boolean) {
        val l = Pearl.look; Apps.load(this); val px = dp(48)
        val apps = when (P.s("panel_apps")) { "often" -> Apps.often(8); "dock" -> { Board.load(); Board.dock.flatMap { it.ids }.mapNotNull { Apps[it] } } else -> Apps.recent(8) }.ifEmpty { Apps.visible().take(8) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = pearl(l.surface, 28); setPadding(dp(8), dp(12), dp(8), dp(12)) }
        if (P.b("flow")) col.addView(iconButton(R.drawable.ic_drop, "Water panel") { flow() }, LinearLayout.LayoutParams(px, px).apply { setMargins(dp(4), dp(2), dp(4), dp(6)) })
        for (a in apps) col.addView(ImageView(this).apply { setImageBitmap(Apps.icon(context, a, px)); contentDescription = a.name; setOnClickListener { shut(); Open.app(this@Hands, a, true) } }, LinearLayout.LayoutParams(px, px).apply { setMargins(dp(4), dp(6), dp(4), dp(6)) })
        val h = (px + dp(12)) * (apps.size + if (P.b("flow")) 1 else 0) + dp(24); val top = y.coerceAtMost(resources.displayMetrics.heightPixels - h - dp(40)).coerceAtLeast(dp(40))
        val v = object : FrameLayout(this) { override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) shut(); return true } }.apply { addView(col) }
        wm.addView(v, lp(-2, -2, g, top, WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)); open = v
        if (l.motion > 0) { col.translationX = dpf(if (left) -80 else 80); col.animate().translationX(0f).setDuration(Pearl.ms(220)).setInterpolator(Pearl.spring()).start() }
    }
    companion object { var now: Hands? = null }
}
