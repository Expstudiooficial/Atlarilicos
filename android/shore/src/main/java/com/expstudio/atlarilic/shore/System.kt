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
        fun map(c: Context) = mapOf("theme" to P.s("theme"), "night" to "${night(c)}", "accent" to P.s("accent"), "tint" to "${P.i("tint")}", "contrast" to "${P.i("contrast")}", "radius" to "${P.i("radius")}", "shimmer" to "${P.i("shimmer")}", "shimmer_width" to "${P.i("shimmer_width")}", "tilt" to "${P.b("tilt")}", "press" to "${P.i("press")}", "text_scale" to "${P.i("text_scale")}", "font" to P.s("font"), "bold" to "${P.b("bold")}", "motion" to "${P.i("motion")}", "bounce" to "${P.i("bounce")}", "haptics" to P.s("haptics"))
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

/** Notification counts for badges. Counts only: no text is read or kept. */
class Badges : NotificationListenerService() {
    override fun onListenerConnected() = tally()
    override fun onNotificationPosted(n: StatusBarNotification?) = tally()
    override fun onNotificationRemoved(n: StatusBarNotification?) = tally()
    private fun tally() { val m = runCatching { activeNotifications.filter { it.isClearable && it.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY == 0 }.groupingBy { it.packageName }.eachCount() }.getOrDefault(emptyMap()); Native.ui.post { if (m != Apps.badges) { Apps.badges = m; Home.shown?.window?.decorView?.let { inv(it) } } } }
    private fun inv(v: View) { v.invalidate(); if (v is ViewGroup) for (i in 0 until v.childCount) inv(v.getChildAt(i)) }
}

/** System actions, and the side panel that opens apps in floating windows from anywhere. */
class Hands : AccessibilityService() {
    private var handle: View? = null; private var open: View? = null; private val wm by lazy { getSystemService(WindowManager::class.java) }
    val mouse by lazy { Mouse(this) }
    override fun onServiceConnected() { now = this; P.init(this); Theme.apply(this); Apps.load(this); panel(); mouse.listen(); PcMode.mend(); PcMode.listen(applicationContext) }
    override fun onUnbind(i: Intent?): Boolean { now = null; runCatching { mouse.stop() }; Arrow.hide(); shut(); handle?.let { wm.removeView(it) }; handle = null; return false }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    private fun shut() { open?.let { runCatching { wm.removeView(it) } }; open = null }
    private fun lp(w: Int, h: Int, g: Int, y: Int, flags: Int) = WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT).apply { gravity = g; this.y = y }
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
        for (a in apps) col.addView(ImageView(this).apply { setImageBitmap(Apps.icon(context, a, px)); contentDescription = a.name; setOnClickListener { shut(); Open.app(this@Hands, a, true) } }, LinearLayout.LayoutParams(px, px).apply { setMargins(dp(4), dp(6), dp(4), dp(6)) })
        val h = (px + dp(12)) * apps.size + dp(24); val top = y.coerceAtMost(resources.displayMetrics.heightPixels - h - dp(40)).coerceAtLeast(dp(40))
        val v = object : FrameLayout(this) { override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) shut(); return true } }.apply { addView(col) }
        wm.addView(v, lp(-2, -2, g, top, WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)); open = v
        if (l.motion > 0) { col.translationX = dpf(if (left) -80 else 80); col.animate().translationX(0f).setDuration(Pearl.ms(220)).setInterpolator(Pearl.spring()).start() }
    }
    companion object { var now: Hands? = null }
}
