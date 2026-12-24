package com.expstudio.atlarilic.aluminium

import android.app.*
import android.content.*
import android.content.pm.*
import android.graphics.*
import android.graphics.drawable.Icon
import android.os.*
import android.webkit.*
import com.expstudio.atlarilic.kit.*
import java.io.File

/** Another window with tabs of its own. */
class Window : Main() { override val keeps get() = false }

/** A website that was made into an app: no tabs, a thin bar, a place of its own among the recent apps. */
class App : Main() {
    override val keeps get() = false; override val alone get() = true
    override fun take(i: Intent?): Boolean { val u = i?.dataString?.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) } ?: return tabs.isNotEmpty(); if (tabs.isEmpty()) add(Tab(this, u), true); return true }
}

/** Private tabs, in a process whose cookies, cache and storage go when it ends. */
class Private : Main() {
    override val keeps get() = false
    override fun onCreate(b: Bundle?) { P.init(this); if (!P.b("private_shot")) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE); super.onCreate(b); if (Build.VERSION.SDK_INT >= 30) window.insetsController?.setSystemBarsAppearance(0, 24)
        val k = getSystemService(KeyguardManager::class.java); if (P.b("lock_private") && k.isDeviceSecure) { root.visibility = android.view.View.INVISIBLE; @Suppress("DEPRECATION") result(k.createConfirmDeviceCredentialIntent("Private tabs", "Unlock to see them")) { r, _ -> if (r == RESULT_OK) root.visibility = android.view.View.VISIBLE else finishAndRemoveTask() } } }
    override fun onDestroy() { val end = isFinishing; super.onDestroy(); if (end) { CookieManager.getInstance().removeAllCookies(null); WebStorage.getInstance().deleteAllData(); Handler(mainLooper).postDelayed({ Process.killProcess(Process.myPid()) }, 300) } }
    companion object { fun open(c: Context, u: String?) = c.startActivity(Intent(c, Private::class.java).setAction(GO).putExtra("u", u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Keeps sound going while the browser is not on the screen. */
class Play : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        if (i?.action == "pause") { Main.front?.let { it.video("pause"); it.hush() }; stopSelf(); return START_NOT_STICKY }
        val m = getSystemService(NotificationManager::class.java); m.createNotificationChannel(NotificationChannel("sound", "Sound in the background", NotificationManager.IMPORTANCE_LOW)); val stop = PendingIntent.getService(this, 1, Intent(this, Play::class.java).setAction("pause"), 67108864)
        val n = Notification.Builder(this, "sound").setSmallIcon(R.drawable.ic_audio).setContentTitle(i?.getStringExtra("t") ?: "Aluminium").setContentText("Plays in the background").setOngoing(true).setContentIntent(PendingIntent.getActivity(this, 2, Intent(this, Main::class.java), 67108864)).addAction(Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stop), "Stop", stop).build()).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(9, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(9, n); return START_NOT_STICKY
    }
    companion object { fun start(c: Context, t: String) { if (!Start.hidden) runCatching { c.startForegroundService(Intent(c, Play::class.java).putExtra("t", t)) } }
        fun stop(c: Context) { c.stopService(Intent(c, Play::class.java)) } }
}

/** Puts the website on the home screen as an app. */
fun Main.install(t: Tab) { val u = t.url; val s = getSystemService(ShortcutManager::class.java); if (!s.isRequestPinShortcutSupported) return quiet("This home screen does not take apps from websites")
    t.js("(function(){var l=[].slice.call(document.querySelectorAll('link[rel~=apple-touch-icon],link[rel=apple-touch-icon-precomposed],link[rel~=icon][sizes]'));l.sort(function(a,b){return (parseInt(b.sizes)||120)-(parseInt(a.sizes)||120)});return l.length?l[0].href:''})()") { r -> val i = plain(r); Native.run({ runCatching { if (!i.startsWith("https://")) null else (java.net.URL(i).openConnection() as java.net.HttpURLConnection).run { connectTimeout = 6000; readTimeout = 6000; inputStream.use { it.readNBytes2(2_000_000) } }.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }.getOrNull() }) { b ->
        val p = b ?: t.icon; val icon = Bitmap.createBitmap(324, 324, Bitmap.Config.ARGB_8888); val c = Canvas(icon); c.drawColor(-1); if (p != null) { val e = if (p.width >= 96) 60 else 108; c.drawBitmap(p, null, Rect(e, e, 324 - e, 324 - e), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)) } else c.drawText(short(u).take(1).uppercase(), 162f, 204f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Pearl.look.accent; textSize = 130f; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD })
        ask("Make it an app", "Name", t.title.split(" - ", " | ", " – ", ": ").first().take(24).ifEmpty { short(u) }, "Put it on the home screen") { n -> val k = ShortcutInfo.Builder(this, "app-" + Integer.toHexString(u.hashCode())).setShortLabel(n.trim().ifEmpty { short(u) }).setIcon(Icon.createWithAdaptiveBitmap(icon)).setIntent(Intent(this, App::class.java).setAction(Intent.ACTION_VIEW).setData(android.net.Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).build(); runCatching { s.requestPinShortcut(k, null) }.onFailure { quiet("The home screen did not take it") } } } } }
/** Reads at most `n` bytes. */
fun java.io.InputStream.readNBytes2(n: Int): ByteArray { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(16384); while (o.size() < n) { val k = read(b); if (k < 0) break; o.write(b, 0, k) }; return o.toByteArray() }

/** Forgets what the user picked. */
object Clear {
    fun run(c: Context, what: Set<String>, since: Long, done: () -> Unit) {
        if ("cookies" in what) { CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush(); WebStorage.getInstance().deleteAllData() }
        if ("cache" in what) { WebView(c).apply { clearCache(true); destroy() }; File(c.cacheDir, "icons").deleteRecursively(); File(c.cacheDir, "lend").deleteRecursively() }
        if ("tabs" in what) { P.save("tabs", null); File(c.filesDir, "tabs").deleteRecursively() }
        if ("sites" in what) { val e = P.sp.edit(); P.sp.all.keys.filter { it.startsWith("data.site.") }.forEach { e.remove(it) }; e.apply(); GeolocationPermissions.getInstance().clearAll() }
        if ("kept" in what) { File(c.filesDir, "pages").deleteRecursively(); P.save("kept", null) }
        Native.run({ if ("history" in what) Native.ask("aluminium.clear", "since" to since) }) { done() }
    }
}
