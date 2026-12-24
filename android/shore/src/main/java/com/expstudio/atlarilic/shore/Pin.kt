package com.expstudio.atlarilic.shore

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.pm.LauncherApps
import android.os.Bundle
import android.widget.ImageView
import com.expstudio.atlarilic.kit.*
import org.json.JSONObject

/** Another app wants to put a widget or a shortcut on the home screen. Nothing gets there without a yes. */
class Pin : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b); P.init(this); Theme.apply(this); Apps.load(this); Board.load()
        val q = getSystemService(LauncherApps::class.java).getPinItemRequest(intent); if (q == null || !q.isValid) return finish()
        if (q.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET) widget(q) else shortcut(q)
    }
    private fun ask(title: String, from: String, pic: android.graphics.drawable.Drawable?, yes: () -> Unit) { val d = sheet("Put it on the home screen?") { d -> pic?.let { p -> put(ImageView(context).apply { setImageDrawable(p); adjustViewBounds = true; contentDescription = title }, 8, dp(84)) }; row(title, "From $from") {}; button("Add it") { yes(); d.dismiss() }; button("Cancel", false) { d.dismiss() } }; d.setOnDismissListener { finish() } }
    private fun name(p: String) = runCatching { packageManager.getApplicationInfo(p, 0).loadLabel(packageManager).toString() }.getOrDefault(p)
    private fun widget(q: LauncherApps.PinItemRequest) {
        val i = q.getAppWidgetProviderInfo(this) ?: return finish(); val m = AppWidgetManager.getInstance(this)
        ask(i.loadLabel(packageManager), name(i.provider.packageName), i.loadIcon(this, 480)) {
            val h = AppWidgetHost(this, 77); val id = h.allocateAppWidgetId()
            if (!m.bindAppWidgetIdIfAllowed(id, i.provider) || !q.accept(Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, id) })) { h.deleteAppWidgetId(id); note("This widget could not be added") }
            else { val d = resources.displayMetrics; val cols = P.i("cols"); val rows = P.i("rows"); val cw = d.widthPixels / cols; val ch = d.heightPixels * 3 / 4 / rows; val shape = q.extras?.getFloat("shape", 0f) ?: 0f
                val w = if (shape > 0) cols else ((i.minWidth + cw - 1) / cw).coerceIn(1, cols); val high = if (shape > 0) (w * cw * shape / ch + .5f).toInt().coerceIn(1, rows) else ((i.minHeight + ch - 1) / ch).coerceIn(1, rows)
                Board.add(Item(JSONObject().put("t", "widget").put("wid", id).put("w", w).put("h", high)), Home.shown?.at ?: 0); note("It is on your home screen") }
        }
    }
    private fun shortcut(q: LauncherApps.PinItemRequest) { val s = q.shortcutInfo ?: return finish(); val la = getSystemService(LauncherApps::class.java)
        ask((s.shortLabel ?: s.longLabel ?: "Shortcut").toString(), name(s.`package`), runCatching { la.getShortcutIconDrawable(s, 480) }.getOrNull()) { if (q.accept()) { Apps.load(this); val id = "cut:${s.`package`}/${s.id}"; if (Board.pages.flatten().none { id in it.ids }) Board.add(Item.app(id)); note("It is on your home screen") } else note("This could not be added") } }
    private fun note(t: String) = android.widget.Toast.makeText(this, t, android.widget.Toast.LENGTH_SHORT).show()
}
