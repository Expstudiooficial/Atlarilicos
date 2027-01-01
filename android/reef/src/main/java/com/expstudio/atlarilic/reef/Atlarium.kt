package com.expstudio.atlarilic.reef

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.*
import android.widget.*
import com.expstudio.atlarilic.kit.*
import org.json.JSONObject

/** Atlarium, the store. Thousands of free apps from F-Droid and IzzyOnDroid, and the way to everything in Google Play. */
class Starter : Screen() {
    private var tab = 0; private var q = ""; private var rows: Rows<Any>? = null; private var busy: (() -> Unit)? = null; private var open = false; private var fresh: List<JSONObject>? = null; private var seen = 0; private var early: List<Any> = emptyList(); private var after: Uri? = null
    private class Ask(val q: String)
    override fun onCreate(b: Bundle?) { Face.web = Market::picture; super.onCreate(b)
        Native.run({ Market.ready(this) }, { }) { look(); take(intent)
            // The list that came with the phone is good for a start. A newer one comes quietly when there is Wi-Fi.
            if (Market.old() && Shop.missing(this) == null) Native.run({ Market.renew(this); Market.tidy(this) }, { android.util.Log.w("Atlarium", it) }) { if (!isDestroyed) { fresh = null; look() } } }
        if (Shop.wanted.isNotEmpty() && !Shop.busy) runCatching { startForegroundService(Intent(this, Shopping::class.java)) } }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); take(i) }
    /** Links to an app in Google Play. If it is free software it is here as well. */
    private fun take(i: Intent?) { val u = i?.data ?: return; i.data = null; val id = u.getQueryParameter("id"); if (id != null && Market.app(id) != null) show(id) else if (id != null || u.getQueryParameter("q") != null) play(u) }

    override fun home() = Page(listOf("Atlarium", "Updates", "My apps")[tab], { when (tab) { 0 -> shelf(); 1 -> updates(); else -> mine() } })
    override val bottom: View? get() = if (stack.size > 1) null else tabs(tab, listOf(Tab(R.drawable.ic_search, "Find") { to(0) }, Tab(R.drawable.ic_refresh, "Updates", !fresh.isNullOrEmpty()) { to(1) }, Tab(R.drawable.ic_app, "My apps") { to(2) }))
    override fun back() { if (stack.size == 1 && q.isNotEmpty()) { q = ""; look() } else if (stack.size == 1 && tab != 0) to(0) else { busy = null; super.back() } }
    private fun to(t: Int) { tab = t; look() }
    private fun look() { stack[0] = home(); if (stack.size == 1) render() }

    private fun Line.app(a: JSONObject, right: String = "") { val id = a.getString("id"); face.app = true; face(a.getString("name"), Market.art(a)); val s = Shop.state[id]; text(a.getString("name"), if (id in Shop.wanted) s ?: "Waiting" else a.getString("sum")); if (right.isNotEmpty()) side(right) else if (Shop.info(context, id) != null) side("Installed"); tap { show(id) } }
    private fun list() = Rows<Any>(this) { x -> when (x) {
        is JSONObject -> app(x)
        is Pick -> { val a = Market.app(x.pkg); face.app = true; face(x.name, a?.let { Market.art(it) }); text(x.name, if (x.pkg in Shop.wanted) Shop.state[x.pkg] ?: "Waiting" else x.what); if (Shop.info(context, x.pkg) != null) side("Installed"); tap { show(x.pkg) } }
        is Ask -> { icon(R.drawable.ic_search); text("Look in Google Play for \"${x.q}\"", "Through Aurora Store, without a Google account"); tap { play(Uri.parse("market://search?q=" + Uri.encode(x.q))) } } } }.also { rows = it }

    private fun shelf(): View { val r = list(); val top = Col(this).apply { setPadding(0, 0, 0, 0)
            row("Google Play", "Its free apps, without a Google account", R.drawable.ic_play) { play(Uri.parse("market://search?q=")) }
            head("Kinds"); val k = runCatching { Native.arr("market.kinds") }.getOrNull(); if (k != null) put(GridLayout(context), 2) { columnCount = if (resources.configuration.screenWidthDp >= 600) 4 else 2
                for (i in 0 until k.length()) { val n = k.getJSONArray(i).getString(0); addView(context.label(n, 15f, Pearl.look.ink).apply { background = context.pearl(); gravity = Gravity.CENTER_VERTICAL; minHeight = context.dp(50); setPadding(context.dp(16), 0, context.dp(10), 0); isFocusable = true; setOnClickListener { Pearl.tick(it); kind(n) } }, GridLayout.LayoutParams().apply { width = 0; columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f); setMargins(context.dp(3), context.dp(3), context.dp(3), context.dp(3)) }) } } }
        val best = Shop.list(this).filter { it.pkg != "com.aurora.store" }; r.head = { x -> when (x) { is Pick -> "Good to have"; is Ask -> "Not here?"; else -> if (q.isEmpty()) "New" else "" } }
        fun fill() { if (q.isBlank()) { if (r.headerViewsCount == 0) r.addHeaderView(top); if (early.isEmpty()) early = runCatching { Native.arr("market.kind", "kind" to "", "newest" to true, "limit" to 400).objects().filter { it.getInt("rank") > 24 }.take(40) }.getOrDefault(emptyList()); r.items = best + early } else { r.removeHeaderView(top); r.items = runCatching { Native.arr("market.search", "q" to q, "limit" to 80).objects() }.getOrDefault(emptyList()) + Ask(q.trim()) } }
        fill(); return column(finder(if (Market.size > 0) "Search ${Market.size} apps" else "Search", q) { q = it; fill(); r.setSelection(0) }, r) }
    private fun kind(k: String) { var new = false; full(k) { val r = list(); fun fill() { r.items = Native.arr("market.kind", "kind" to k, "newest" to new).objects() }; fill(); column(LinearLayout(this).apply { for ((n, t) in listOf(false to "Best known", true to "Newest")) addView(label(t, 15f, if (n == new) Pearl.look.onAccent else Pearl.look.ink, true).apply { background = pearl(if (n == new) Pearl.look.accent else Pearl.look.surface, 22); gravity = Gravity.CENTER; minHeight = dp(44); setPadding(dp(18), 0, dp(18), 0); isFocusable = true; setOnClickListener { Pearl.tick(it); if (new != n) { new = n; render() } } }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) }) }, r) } }

    private fun updates(): View { val f = fresh; if (f == null) Native.run({ Market.newer(this) }, { fresh = emptyList(); look() }) { fresh = it; look() }
        if (f.isNullOrEmpty()) { rows = null; return empty(if (f == null) "Looking" else "Everything is new. Apps from Aurora Store update there.") }
        val r = list(); r.items = f; val l = f.map { it.getString("id") }.filter { it !in Shop.wanted }.toSet()
        return if (l.isEmpty()) r else column(Col(this).apply { setPadding(0, 0, 0, 0); button("Update ${count(l.size, "app")}", icon = R.drawable.ic_download) { get(l) } }, r) }
    private fun mine(): View { val pm = packageManager; val r = Rows<android.content.pm.PackageInfo>(this) { i -> val a = Market.app(i.packageName); icon(R.drawable.ic_app); icon.clearColorFilter(); icon.setImageDrawable(i.applicationInfo!!.loadIcon(pm)); text(i.applicationInfo!!.loadLabel(pm), i.versionName.orEmpty()); tap { if (a != null) show(i.packageName) else go(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + i.packageName))) } }; rows = null
        Native.run({ pm.getInstalledPackages(0).filter { it.applicationInfo!!.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM == 0 }.sortedBy { it.applicationInfo!!.loadLabel(pm).toString().lowercase() } }) { r.items = it }; return r }

    /** Hands a search or an app to Aurora Store, and gets Aurora first where it is missing. */
    private fun play(u: Uri) { if (Shop.info(this, AURORA) != null) { after = null; if (!runCatching { startActivity(Intent(Intent.ACTION_VIEW, u).setPackage(AURORA)) }.isSuccess) packageManager.getLaunchIntentForPackage(AURORA)?.let { startActivity(it) }; return }
        sheet("Google Play needs Aurora Store") { d -> text("Google does not let us include its Play Store. Aurora Store is a free app that gets the same free apps straight from Google Play. You need no Google account. Google sees what you get."); button("Get Aurora Store", icon = R.drawable.ic_download) { d.dismiss(); after = u; get(setOf(AURORA)); note("Aurora Store is on its way. It opens when it is here.") }; button("Not now", false) { d.dismiss() } } }
    private fun get(l: Set<String>) { if (!PyCmd.can(this) && !packageManager.canRequestPackageInstalls()) return allow(); costs(l) { Shop.add(this, l); refresh() } }

    private fun show(id: String) { Native.run({ val p = Shop.find(this, id); val a = Market.app(id); Triple(p, a, a?.let { Native.obj("market.long", "id" to id) }) }, { note(it) }) { (p, a, l) -> if (p == null) return@run note("This app is not in the list"); stack.add(Page("") { page(p, a, l) }); render(true) } }
    private fun Col.page(p: Pick, a: JSONObject?, l: JSONObject?) {
        put(LinearLayout(context), 4) { gravity = Gravity.CENTER_VERTICAL; addView(Face(context).apply { app = true; show(p.name, a?.let { Market.art(it) }) }, context.dp(76), context.dp(76))
            addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(context.label(p.name, 23f, Pearl.look.ink, true)); addView(context.label(listOfNotNull(a?.getString("kind"), "${p.mb} MB", a?.getString("ver")).joinToString(", "), 14f, Pearl.look.muted)) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = context.dp(16) }) }
        text(p.what, Pearl.look.ink); val box = put(Col(context), 2) { setPadding(0, 0, 0, 0) }; var was = ""
        fun draw() { val have = Shop.info(context, p.pkg); val on = p.pkg in Shop.wanted; val s = Shop.state[p.pkg]; val now = "$on $s ${have?.longVersionCode0}"; if (now == was) return; was = now; box.removeAllViews(); with(box) {
            if (on) button(if (s == null || s == "Waiting") Shop.missing(context) ?: "Waiting" else s, false) { } else { val more = a != null && have != null && a.getLong("code") > have.longVersionCode0
                if (have == null) button("Install", icon = R.drawable.ic_download) { get(setOf(p.pkg)) } else { if (more) button("Update", icon = R.drawable.ic_download) { get(setOf(p.pkg)) }; packageManager.getLaunchIntentForPackage(p.pkg)?.let { i -> button("Open", !more) { startActivity(i) } }; button("Uninstall", false, R.drawable.ic_trash) { go(Intent(Intent.ACTION_DELETE, Uri.parse("package:" + p.pkg))) } }
                if (s != null && s != "Installed" && s != "Waiting" && !s.startsWith("Loading")) text(s, Pearl.look.danger) } } }
        draw(); busy = ::draw
        val w = a?.getJSONArray("warn")?.strings().orEmpty().mapNotNull { x -> WARN[x] }.distinct(); if (w.isNotEmpty()) card { addView(context.label("Good to know", 14f, Pearl.look.muted, true)); for (x in w) addView(context.label("• $x", 15f)) }
        val shots = l?.getJSONArray("shots")?.strings().orEmpty(); if (shots.isNotEmpty()) put(HorizontalScrollView(context), 8) { isHorizontalScrollBarEnabled = false; addView(LinearLayout(context).apply { for (s in shots) addView(ImageView(context).apply { adjustViewBounds = true; contentDescription = "Picture of ${p.name}"; background = context.pearl(Pearl.look.raised, 16); clipToOutline = true; minimumWidth = context.dp(120)
            val v = this; Native.run({ Market.picture(context, Market.art(a!!, s)!!).use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }) } }, { v.visibility = View.GONE }) { b -> if (b != null) v.setImageBitmap(b) else v.visibility = View.GONE } }, LinearLayout.LayoutParams(-2, context.dp(300)).apply { marginEnd = context.dp(8) }) }) }
        l?.optString("news")?.takeIf { it.isNotEmpty() }?.let { head("New in this version"); text(it, Pearl.look.ink) }; l?.optString("text")?.takeIf { it.isNotEmpty() }?.let { head("About it"); text(it, Pearl.look.ink) }
        head("More"); text(when { a != null -> "From ${Market.shop(a)}. " + l?.optString("licence").orEmpty().let { if (it.isEmpty()) "" else "Licence: $it. " }; else -> "Straight from its maker. " } + "It installs only if its maker's or its shop's signature fits.")
        for ((n, u) in listOf("Website" to l?.optString("site"), "Source code" to l?.optString("source"))) if (u?.startsWith("http") == true) row(n, Uri.parse(u).host.orEmpty(), R.drawable.ic_globe) { go(Intent(Intent.ACTION_VIEW, Uri.parse(u))) }
        if (p.pkg != AURORA) row("Look in Google Play", "For another version or a similar app", R.drawable.ic_play) { play(Uri.parse("market://search?q=" + Uri.encode(p.name))) }
    }
    private val android.content.pm.PackageInfo.longVersionCode0: Long get() = if (android.os.Build.VERSION.SDK_INT >= 28) longVersionCode else @Suppress("DEPRECATION") versionCode.toLong()
    private val tick = object : Runnable { override fun run() { if (!open) return; busy?.invoke(); val now = Shop.wanted.hashCode(); if (now != seen) { seen = now; fresh = null; if (stack.size == 1) look(); after?.let { if (Shop.info(this@Starter, AURORA) != null) play(it) } } else if (now != 0 && stack.size == 1) rows?.let { (it.adapter as? HeaderViewListAdapter)?.wrappedAdapter?.let { a -> (a as BaseAdapter).notifyDataSetChanged() } ?: (it.adapter as? BaseAdapter)?.notifyDataSetChanged() }; Native.ui.postDelayed(this, 600) } }
    override fun onResume() { super.onResume(); open = true; seen = Shop.wanted.hashCode(); tick.run() }
    override fun onPause() { open = false; super.onPause() }
    private companion object { const val AURORA = "com.aurora.store"
        val WARN = mapOf("Ads" to "It shows ads", "Tracking" to "It reports what you do", "NonFreeNet" to "It uses a service whose code is not open", "TetheredNet" to "It works only with one company's servers", "NonFreeAdd" to "It offers paid extras", "NonFreeDep" to "It uses parts whose code is not open", "NonFreeComp" to "It uses parts whose code is not open", "NonFreeAssets" to "Its pictures or sounds are not free to reuse", "NoSourceSince" to "Newer versions are not open any more", "SourceArchived" to "Nobody works on it any more", "KnownVuln" to "It has a known security hole", "NSFW" to "It is for adults", "UpstreamNonFree" to "The maker's own version has parts that are not open") }
}
