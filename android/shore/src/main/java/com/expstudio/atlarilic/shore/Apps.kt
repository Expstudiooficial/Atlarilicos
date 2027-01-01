package com.expstudio.atlarilic.shore

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.*
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject

class App(val id: String, val info: LauncherActivityInfo?, val web: Site? = null, val cut: android.content.pm.ShortcutInfo? = null) {
    val pkg: String get() = info?.componentName?.packageName ?: cut?.`package` ?: id
    /** A website, or a place inside another app. Neither can be uninstalled, only taken off. */
    val loose get() = web != null || cut != null
    val real: String = web?.name ?: cut?.let { (it.shortLabel ?: it.longLabel ?: "Shortcut").toString() } ?: SystemApps.names[pkg] ?: info?.label.toString()
    val name: String get() = Apps.over(id, "name") ?: real
    val system: Boolean get() = info != null && info.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
    val since: Long get() = info?.firstInstallTime ?: 0
    val uses: Int get() = Apps.uses.optInt(id)
    val hidden: Boolean get() = Apps.over(id, "hide") == "1"
    val locked: Boolean get() = Apps.over(id, "lock") == "1"
}

/** Everything installed, with the user's own names, icons and habits on top. */
object Apps {
    var list: List<App> = emptyList(); private set
    private var by: Map<String, App> = emptyMap()
    var uses = JSONObject(); private set
    private var last = JSONObject()
    private var overs = JSONObject()
    private val icons = object : android.util.LruCache<String, Bitmap>(24 shl 20) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount }
    var badges: Map<String, Int> = emptyMap()

    fun load(c: Context) {
        fun j(k: String) = runCatching { JSONObject(P.data(k) ?: "{}") }.getOrDefault(JSONObject())
        uses = j("uses"); last = j("last"); overs = j("overs")
        val la = c.getSystemService(LauncherApps::class.java)
        list = la.getActivityList(null, Process.myUserHandle()).map { App(it.componentName.flattenToShortString(), it) }.filter { it.info?.componentName?.className != "com.expstudio.atlarilic.shore.Home" && it.pkg !in SystemApps.gone }.plus(Sites.mine().map { App("web:" + it.url, null, it) }).plus(cuts(la).map { App("cut:${it.`package`}/${it.id}", null, cut = it) }).sortedBy { it.name.lowercase() }
        by = list.associateBy { it.id }
    }
    /** What other apps put on this home screen with the user's yes. */
    fun cuts(la: LauncherApps, p: String? = null): List<android.content.pm.ShortcutInfo> = runCatching { if (!la.hasShortcutHostPermission()) null else la.getShortcuts(LauncherApps.ShortcutQuery().setPackage(p).setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED), Process.myUserHandle()) }.getOrNull().orEmpty()
    fun uncut(c: Context, a: App) { val la = c.getSystemService(LauncherApps::class.java); val s = a.cut ?: return; runCatching { la.pinShortcuts(s.`package`, cuts(la, s.`package`).map { it.id }.filter { it != s.id }, Process.myUserHandle()) }; load(c); Board.tidy() }
    operator fun get(id: String) = by[id]
    fun byPkg(p: String) = list.firstOrNull { it.pkg == p && it.id != STORE } ?: list.firstOrNull { it.pkg == p }
    fun over(id: String, k: String): String? = overs.optJSONObject(id)?.optString(k)?.ifEmpty { null }
    fun setOver(id: String, k: String, v: String?) { val o = overs.optJSONObject(id) ?: JSONObject().also { overs.put(id, it) }; if (v.isNullOrEmpty()) o.remove(k) else o.put(k, v); P.save("overs", overs.toString()); icons.evictAll() }
    fun used(id: String) { uses.put(id, uses.optInt(id) + 1); last.put(id, System.currentTimeMillis()); P.save("uses", uses.toString()); P.save("last", last.toString()) }
    fun lastUse(id: String) = last.optLong(id)
    fun recent(n: Int) = visible().filter { lastUse(it.id) > 0 }.sortedByDescending { lastUse(it.id) }.take(n)
    fun often(n: Int) = visible().filter { it.uses > 0 }.sortedByDescending { it.uses }.take(n)
    fun visible() = list.filter { !it.hidden && (it.pkg != EXE || P.b("exe")) && (!P.b("kids") || it.id in kids()) }
    fun kids(): Set<String> = (P.data("kids")?.split('\n') ?: emptyList()).toSet()
    fun search(q: String): Pair<List<App>, String?> {
        val r = Native.obj("shore.search", "q" to q, "limit" to 24, "apps" to visible().map { mapOf("id" to it.id, "name" to it.name, "uses" to it.uses, "also" to listOfNotNull(over(it.id, "note"), SystemApps.also[if (it.id == STORE) "store" else it.pkg.substringAfterLast('.')]).joinToString(" ")) })
        return r.getJSONArray("apps").strings().mapNotNull { by[it] } to (if (r.isNull("answer")) null else r.getString("answer"))
    }
    fun forgetIcons() = icons.evictAll()
    fun icon(c: Context, a: App, px: Int): Bitmap = icons.get("${a.id}@$px") ?: Forge.make(c, a, px).also { icons.put("${a.id}@$px", it) }
    const val OURS = "com.expstudio.atlarilic.aluminium"
    /** A page on the web. The browser the user chose opens it, and Aluminium as long as they chose none. */
    fun page(c: Context, u: String): Intent { val i = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); if (c.packageManager.resolveActivity(i, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == "android" && byPkg(OURS) != null) i.setPackage(OURS); return i }
    /** A website from the app list gets a window of its own, without tabs. */
    private fun site(c: Context, u: String) = if (byPkg(OURS) == null) page(c, u) else Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u)).setClassName(OURS, "$OURS.App").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    fun startIntent(c: Context, a: App) = if (a.web != null) site(c, a.web.url) else if (a.cut != null) Intent() else Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(ComponentName.unflattenFromString(a.id)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
}

/** A website that sits between the apps. It opens in the browser. */
class Site(val name: String, val url: String, val color: Int)
object Sites {
    /** Offered on first start. Their makers do not let other systems include the apps themselves. */
    val known = listOf(Site("Gmail", "https://mail.google.com", 0xFFD94235.toInt()), Site("YouTube", "https://m.youtube.com", 0xFFE02020.toInt()), Site("Google Maps", "https://maps.google.com", 0xFF2E8B57.toInt()), Site("Google Drive", "https://drive.google.com", 0xFF2F6FDE.toInt()), Site("Google Photos", "https://photos.google.com", 0xFFE0A100.toInt()),
        Site("Instagram", "https://www.instagram.com", 0xFFC13584.toInt()), Site("TikTok", "https://www.tiktok.com", 0xFF111111.toInt()), Site("Spotify", "https://open.spotify.com", 0xFF1E8E5A.toInt()), Site("Facebook", "https://m.facebook.com", 0xFF2A5BD7.toInt()), Site("Reddit", "https://www.reddit.com", 0xFFE4703A.toInt()), Site("Netflix", "https://www.netflix.com", 0xFF8E1B1B.toInt()), Site("Claude", "https://claude.ai", 0xFFC96442.toInt()))
    fun mine(): List<Site> = runCatching { JSONArray(P.data("sites") ?: "[]").objects().map { Site(it.getString("n"), it.getString("u"), it.getInt("c")) } }.getOrDefault(emptyList())
    private fun save(l: List<Site>) = P.save("sites", JSONArray(l.map { JSONObject().put("n", it.name).put("u", it.url).put("c", it.color) }).toString())
    fun has(s: Site) = mine().any { it.url == s.url }
    /** Adds it to the app list and to the home screen. */
    fun add(c: Context, s: Site) { if (has(s)) return; save(mine() + s); Apps.load(c); if (!Board.empty) Board.add(Item.app("web:" + s.url)) }
    fun remove(c: Context, url: String) { save(mine().filter { it.url != url }); Apps.load(c); Board.tidy(); Board.save() }
    /** What people type, as a safe address. Null when it is not one. */
    fun address(t: String): String? { val u = t.trim().let { if ("://" in it) it else "https://$it" }; val p = runCatching { android.net.Uri.parse(u) }.getOrNull() ?: return null; return if (p.scheme in listOf("https", "http") && p.host?.contains('.') == true && ' ' !in u) u else null }
    private class Letter(private val t: String, private val c: Int) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif", Typeface.BOLD) }
        override fun draw(v: Canvas) { val b = bounds; p.textSize = b.height() * .36f; v.drawText(t, b.exactCenterX(), b.exactCenterY() - (p.ascent() + p.descent()) / 2, p) }
        override fun setAlpha(a: Int) { p.alpha = a }; override fun setColorFilter(f: ColorFilter?) { p.colorFilter = f }
        override fun setTintList(t: android.content.res.ColorStateList?) { p.color = t?.defaultColor ?: c }
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
    fun icon(s: Site): Drawable { val t = s.name.trim().take(1).uppercase(); val back = android.graphics.drawable.ColorDrawable(s.color); return if (Build.VERSION.SDK_INT >= 33) AdaptiveIconDrawable(back, Letter(t, Color.WHITE), Letter(t, Color.WHITE)) else AdaptiveIconDrawable(back, Letter(t, Color.WHITE)) }
}

/** Android's own apps, made to fit in: clear names, and logos from the same family as ours. */
const val PYCMD = "com.expstudio.pycmd"; const val MAKER = "com.expstudio.maker"
/** Opens Windows programs. Stays out of sight until its switch in Control is on. */
const val EXE = "com.expstudio.atlarilic.porthole"
/** The Store is a second icon of Antivirus, which does the checking and installing. */
const val STORE = "com.expstudio.atlarilic.reef/.Starter"
/** Apps that came with the system and that people may remove and bring back. Crew keeps the same list. */
fun mayGo(pkg: String) = pkg.startsWith(PYCMD) || pkg == MAKER
object SystemApps {
    /** Replaced by Control and Files, or of no use without a SIM menu. They still open when something needs them. */
    val gone = setOf("com.android.settings", "com.android.documentsui", "com.android.stk", "com.android.dialer")
    val names = mapOf("com.android.gallery3d" to "Photos", "com.android.deskclock" to "Clock", "com.expstudio.pycmd.debug" to "PyCmd")
    val now = mapOf("org.chromium.webview_shell" to "aluminium", "com.android.dialer" to "calls", "com.android.messaging" to "texts", "com.android.calendar" to "planner", "com.android.contacts" to "people", "com.android.camera2" to "shutter")
    /** Words that also find an app, old names among them. */
    val also = mapOf("shore" to "settings options preferences helm setup", "harbor" to "harbor explorer folders storage documents downloads", "store" to "google play store atlarium app shop market install download get apps aurora", "reef" to "reef security virus shield scan", "tide" to "tide clean storage space junk", "fathom" to "fathom chatbot assistant local ai model", "calls" to "phone dialer telephone call", "texts" to "messages messaging sms chat", "planner" to "calendar dates events reminder", "people" to "contacts address book", "shutter" to "camera photo video selfie", "beacon" to "beacon web server host", "macros" to "roblox auto clicker jump record", "forge" to "forge compiler python rust c program", "porthole" to "windows exe pc wine program game", "aluminium" to "browser internet web chrome aluminum surf")
    val icons = mapOf("com.android.calendar" to R.mipmap.icon_sys_calendar, "com.android.camera2" to R.mipmap.icon_sys_camera, "com.android.contacts" to R.mipmap.icon_sys_contacts, "com.android.deskclock" to R.mipmap.icon_sys_clock, "com.android.dialer" to R.mipmap.icon_sys_phone, "com.android.gallery3d" to R.mipmap.icon_sys_photos, "com.android.messaging" to R.mipmap.icon_sys_messages, "com.android.music" to R.mipmap.icon_sys_music, "com.android.virtualization.terminal" to R.mipmap.icon_sys_terminal)
}

/** Redraws every app's icon in the user's chosen shape and skin. */
object Forge {
    private var shape = ""; private var path = Path()
    fun shapeNow(): Path { val k = P.s("icon_shape") + P.i("icon_corner"); if (k != shape) { shape = k; path = shapePath(P.s("icon_shape"), P.i("icon_corner") / 100f) }; return path }
    fun make(c: Context, a: App, px: Int): Bitmap {
        val l = Pearl.look; val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888); val cv = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val skin = Apps.over(a.id, "skin") ?: P.s("icon_skin")
        val sh = P.i("icon_shadow"); val pad = px * 0.03f + if (sh > 0) px * 0.03f else 0f
        val out = Path().also { val m = Matrix(); m.setRectToRect(RectF(0f, 0f, 1f, 1f), RectF(pad, pad, px - pad, px - pad), Matrix.ScaleToFit.FILL); shapeNow().transform(m, it) }
        val d: Drawable = (if (P.b("icon_system")) SystemApps.icons[a.pkg]?.let { c.getDrawable(it) } else null) ?: a.web?.let { Sites.icon(it) } ?: a.cut?.let { runCatching { c.getSystemService(LauncherApps::class.java).getShortcutIconDrawable(it, 480) }.getOrNull() } ?: a.info?.getIcon(0) ?: c.packageManager.defaultActivityIcon
        val own = Apps.over(a.id, "color")?.let { runCatching { Color.parseColor(it) }.getOrNull() }
        val fill = own ?: when (skin) { "pearl" -> l.raised; "tinted" -> l.soft; "water" -> Water.mix(l.accent, Color.WHITE, .55f); "mono" -> l.ink; else -> l.raised }
        val glyph = when (skin) { "tinted", "outline" -> l.accent; "water" -> 0xFF06304F.toInt(); "mono" -> l.ground; else -> l.ink }
        if (sh > 0 && skin != "outline") { p.color = fill; p.setShadowLayer(px * sh / 900f, 0f, px * sh / 1800f, 0x55000000); cv.drawPath(out, p); p.clearShadowLayer() }
        cv.save(); cv.clipPath(out)
        if (skin != "outline") cv.drawColor(fill)
        if (skin == "water") { p.shader = LinearGradient(0f, 0f, px * .2f, px.toFloat(), intArrayOf(Water.mix(fill, Color.WHITE, .55f), fill, Water.mix(fill, l.accent, .45f)), null, Shader.TileMode.CLAMP); cv.drawPaint(p); p.shader = null }
        val inset = P.i("icon_inset") / 100f
        val full = Rect((px * (-0.25f + inset)).toInt(), (px * (-0.25f + inset)).toInt(), (px * (1.25f - inset)).toInt(), (px * (1.25f - inset)).toInt())
        if (d is AdaptiveIconDrawable) {
            val mono = if (Build.VERSION.SDK_INT >= 33) d.monochrome else null
            if (skin == "original" && own == null) { d.background?.run { setBounds(full.left, full.top, full.right, full.bottom); draw(cv) }; d.foreground?.run { bounds = full; draw(cv) } }
            else if (mono != null) { mono.mutate().run { setTint(glyph); bounds = full; draw(cv) } }
            else flat(cv, d, px, if (skin == "pearl" || skin == "original" || skin == "water") null else glyph, 0.14f + inset, p)
        } else flat(cv, d, px, if (skin == "pearl" || skin == "original" || skin == "water") null else glyph, 0.17f + inset, p)
        if (skin == "water") { // Light falls in at the top and gathers at the bottom, as in a drop.
            p.shader = RadialGradient(px * .34f, px * .14f, px * .5f, Pearl.alpha(Color.WHITE, .75f), Pearl.alpha(Color.WHITE, 0f), Shader.TileMode.CLAMP); cv.drawPaint(p)
            p.shader = RadialGradient(px * .62f, px * 1.02f, px * .42f, Pearl.alpha(Color.WHITE, .55f), Pearl.alpha(Color.WHITE, 0f), Shader.TileMode.CLAMP); cv.drawPaint(p); p.shader = null }
        cv.restore()
        if (P.b("icon_rim") || skin == "outline") {
            p.style = Paint.Style.STROKE; p.strokeWidth = px * (0.008f + 0.008f * l.rimWidth); p.shader = SweepGradient(px / 2f, px / 2f, l.rim, null).apply { setLocalMatrix(Matrix().apply { setRotate(30f, px / 2f, px / 2f) }) }
            p.alpha = if (l.shimmer == 0) 90 else (l.shimmer * 2.2f).toInt() + 35; cv.drawPath(out, p)
        }
        // Apps nobody has opened in a month fade, so clutter shows itself.
        val now = System.currentTimeMillis()
        if (P.b("icon_fade") && now - a.since > MONTH && now - Apps.lastUse(a.id) > MONTH) return Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { Canvas(it).drawBitmap(b, 0f, 0f, Paint().apply { alpha = 120; colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) }) }
        return b
    }
    private const val MONTH = 30L * 86_400_000
    private fun flat(cv: Canvas, d: Drawable, px: Int, tint: Int?, inset: Float, p: Paint) {
        val i = (px * inset).toInt()
        if (tint == null) { d.setBounds(i, i, px - i, px - i); d.draw(cv); return }
        val t = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888); d.setBounds(i, i, px - i, px - i); d.draw(Canvas(t))
        // Brightness becomes shade of the tint, so the picture survives.
        val (r, g, b) = Triple(Color.red(tint) / 255f, Color.green(tint) / 255f, Color.blue(tint) / 255f)
        cv.drawBitmap(t, 0f, 0f, Paint(p).apply { colorFilter = ColorMatrixColorFilter(floatArrayOf(.12f, .24f, .04f, 0f, r * 153, .12f, .24f, .04f, 0f, g * 153, .12f, .24f, .04f, 0f, b * 153, 0f, 0f, 0f, 1f, 0f)) })
    }
}

/** What sits where. */
class Item(val o: JSONObject) {
    val type: String get() = o.getString("t")
    var x: Int get() = o.optInt("x"); set(v) { o.put("x", v) }
    var y: Int get() = o.optInt("y"); set(v) { o.put("y", v) }
    val w: Int get() = o.optInt("w", 1)
    val h: Int get() = o.optInt("h", 1)
    val ids: List<String> get() = o.optJSONArray("ids")?.strings() ?: emptyList()
    val name: String get() = o.optString("name")
    /** Widgets and notes are no apps: they have no icon and cannot join a folder. */
    val big get() = type == "widget" || type == "note"
    companion object {
        fun app(id: String) = Item(JSONObject().put("t", "app").put("ids", JSONArray(listOf(id))))
        fun of(t: String, name: String, ids: List<String>) = Item(JSONObject().put("t", t).put("name", name).put("ids", JSONArray(ids)))
    }
}
object Board {
    val pages = ArrayList<ArrayList<Item>>(); val dock = ArrayList<Item>()
    fun load() {
        pages.clear(); dock.clear()
        runCatching { val o = JSONObject(P.data("board") ?: return@runCatching); o.getJSONArray("pages").let { a -> for (i in 0 until a.length()) pages.add(ArrayList(a.getJSONArray(i).objects().map(::Item))) }; dock.addAll(o.getJSONArray("dock").objects().map(::Item)) }
        // Our own apps take the places that Android's had: the bare browser of 1.2, and phone, messages, calendar and contacts of 1.3.
        for (i in pages.flatten() + dock) if (i.ids.any { it.substringBefore('/') in SystemApps.now }) i.o.put("ids", JSONArray(i.ids.map { id -> SystemApps.now[id.substringBefore('/')]?.let { "com.expstudio.atlarilic.$it/.Main" } ?: id }.distinct()))
        if (pages.isEmpty()) { pages.add(ArrayList()); pages.add(ArrayList()) }
    }
    val empty get() = pages.all { it.isEmpty() } && dock.isEmpty()
    private val was = ArrayDeque<String>(); private var at = 0L
    /** Takes the last change back. Changes within two seconds count as one. */
    fun undo(): Boolean { val s = was.removeLastOrNull() ?: P.data("board_was") ?: return false; P.save("board_was", null); P.save("board", s); load(); return true }
    private fun keep(s: String) { val old = P.data("board"); if (old == null || old == s) return; val now = android.os.SystemClock.elapsedRealtime(); if (now - at > 2000) { was.addLast(old); if (was.size > 20) was.removeFirst(); P.save("board_was", old) }; at = now }
    fun save() = P.save("board", JSONObject().put("pages", JSONArray(pages.map { p -> JSONArray(p.map { it.o }) })).put("dock", JSONArray(dock.map { it.o })).toString().also(::keep))
    fun free(page: List<Item>, x: Int, y: Int, w: Int, h: Int, but: Item? = null): Boolean = x >= 0 && y >= 0 && x + w <= P.i("cols") && y + h <= P.i("rows") && page.none { it !== but && x < it.x + it.w && it.x < x + w && y < it.y + it.h && it.y < y + h }
    fun spot(page: List<Item>, w: Int = 1, h: Int = 1, bottomUp: Boolean = false): Pair<Int, Int>? { val ys = 0..P.i("rows") - h; for (y in if (bottomUp) ys.reversed() else ys) for (x in 0..P.i("cols") - w) if (free(page, x, y, w, h)) return x to y; return null }
    fun add(i: Item, from: Int = 0) {
        for (n in from until pages.size) spot(pages[n], i.w, i.h, true)?.let { (x, y) -> i.x = x; i.y = y; pages[n].add(i); save(); return }
        i.x = 0; i.y = 0; pages.add(arrayListOf(i)); save()
    }
    fun remove(i: Item) { pages.forEach { it.remove(i) }; dock.remove(i); save() }
    /** After an app goes or the grid shrinks, nothing may point at nothing or sit off the edge. */
    fun tidy() {
        for (l in pages + listOf(dock)) l.toList().forEach { i ->
            if (i.big) return@forEach
            val left = i.ids.filter { Apps[it] != null }
            if (left.isEmpty()) l.remove(i) else if (left.size != i.ids.size) i.o.put("ids", JSONArray(left))
            if (i.type == "folder" && left.size == 1) { i.o.put("t", "app"); i.o.remove("name") }
        }
        for (p in pages.toList()) p.filter { !free(p, it.x, it.y, it.w, it.h, it) }.forEach { p.remove(it); it.o.put("w", it.w.coerceAtMost(P.i("cols"))); it.o.put("h", it.h.coerceAtMost(P.i("rows"))); add(it, pages.indexOf(p)) }
        while (dock.size > P.i("dock_slots")) add(dock.removeAt(dock.size - 1))
        while (pages.size > 1 && pages.last().isEmpty() && pages.size > P.i("home_page")) pages.removeAt(pages.size - 1)
        save()
    }
}
