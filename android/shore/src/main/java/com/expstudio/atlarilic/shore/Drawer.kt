package com.expstudio.atlarilic.shore

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.net.Uri
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.*
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*
import com.expstudio.atlarilic.kit.*

/** All apps, and search that also does sums, conversions, settings and the web. */
class Drawer(private val h: Home, private val type: Boolean) : LinearLayout(h) {
    private val l = Pearl.look; private val list = ListView(h); private val q = EditText(h); private val extra = Col(h); private var rows: List<Any> = emptyList(); private val rail: Rail
    private val cols = if (P.s("drawer_style") == "list") 1 else P.i("drawer_cols"); private val px = h.dp(P.i("drawer_icon"))
    private val ad = object : BaseAdapter() {
        override fun getCount() = rows.size; override fun getItem(i: Int) = rows[i]; override fun getItemId(i: Int) = i.toLong(); override fun isEnabled(i: Int) = false
        override fun getView(i: Int, v: View?, p: ViewGroup): View = when (val r = rows[i]) {
            is String -> h.label(r, 14f, l.muted, true).apply { setPadding(h.dp(14), h.dp(12), 0, h.dp(2)) }
            else -> { @Suppress("UNCHECKED_CAST") val a = r as List<App>; if (P.s("drawer_style") == "list") LinearLayout(h).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(h.dp(10), h.dp(5), h.dp(10), h.dp(5)); addView(ImageView(h).apply { setImageBitmap(Apps.icon(h, a[0], px)) }, px, px); addView(h.label(a[0].name, 16f).apply { setPadding(h.dp(16), 0, 0, 0) }); setOnClickListener { open(a[0]) }; setOnLongClickListener { Act2.app(h, a[0], null); true } } else line(a, cols) }
        }
    }
    init {
        orientation = VERTICAL; setBackgroundColor(Pearl.alpha(l.ground, P.i("drawer_solid") / 100f)); isClickable = true
        val bar = LinearLayout(h).apply { gravity = Gravity.CENTER_VERTICAL; background = h.pearl(l.surface, 26); setPadding(h.dp(18), 0, h.dp(8), 0); addView(h.iconView(R.drawable.ic_search, l.muted), h.dp(20), h.dp(20)) }
        q.apply { hint = "Search"; background = null; setTextColor(l.ink); setHintTextColor(l.muted); typeface = l.font; textSize = 17f * l.textScale; isSingleLine = true; imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI; inputType = 0x80001; setPadding(h.dp(12), 0, 0, 0)
            addTextChangedListener(object : TextWatcher { override fun afterTextChanged(s: Editable) = show(s.toString().trim()); override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} })
            setOnEditorActionListener { _, _, _ -> if (P.b("find_enter")) (rows.firstOrNull() as? List<*>)?.firstOrNull()?.let { open(it as App) } ?: web(text.toString()); true } }
        bar.addView(q, LayoutParams(0, -1, 1f)); bar.addView(h.iconButton(R.drawable.ic_more, "Sort and show") { h.choose("Sort apps by", P.def("drawer_sort").choices.map(::nice), nice(P.s("drawer_sort"))) { P.set("drawer_sort", P.def("drawer_sort").choices[it]); show(q.text.toString()) } }, h.dp(44), h.dp(44))
        list.apply { divider = null; selector = android.graphics.drawable.ColorDrawable(0); isVerticalScrollBarEnabled = false; isFastScrollEnabled = false; clipToPadding = false; setPadding(h.dp(10), 0, h.dp(if (P.b("drawer_index")) 26 else 10), h.dp(20)); addHeaderView(extra, null, false); adapter = ad }
        rail = Rail(h) { c -> rows.indexOfFirst { r -> r is List<*> && (r.first() as App).name.uppercase().startsWith(c) || r == c }.let { if (it >= 0) list.setSelection(it + 1) } }
        val mid = FrameLayout(h).apply { addView(list, -1, -1); if (P.b("drawer_index")) addView(rail, FrameLayout.LayoutParams(h.dp(24), -1, Gravity.END)) }
        val lp = LayoutParams(-1, h.dp(52)).apply { setMargins(h.dp(16), h.dp(8), h.dp(16), h.dp(8)) }
        if (P.b("drawer_top")) { addView(bar, lp); addView(mid, LayoutParams(-1, 0, 1f)) } else { addView(mid, LayoutParams(-1, 0, 1f)); addView(bar, lp) }
        if (P.b("drawer_pull")) list.setOnTouchListener(object : OnTouchListener { var y = 0f; var top = false
            override fun onTouch(v: View, e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_DOWN) { y = e.rawY; top = !list.canScrollVertically(-1) } else if (e.actionMasked == MotionEvent.ACTION_MOVE && top && e.rawY - y > h.dp(90)) { top = false; h.close() }; return false } })
        setOnApplyWindowInsetsListener { _, i -> @Suppress("DEPRECATION") setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom); i }
        show("")
    }
    fun enter() {
        if (l.motion > 0) { translationY = h.dpf(60); alpha = 0f; animate().translationY(0f).alpha(1f).setDuration(Pearl.ms(240)).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start() }
        if (type || P.b("drawer_keys")) { q.requestFocus(); postDelayed({ h.getSystemService(InputMethodManager::class.java).showSoftInput(q, 0) }, 120) }
    }
    fun leave(done: () -> Unit) { h.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0); if (l.motion <= 0) return done(); animate().translationY(h.dpf(60)).alpha(0f).setDuration(Pearl.ms(160)).withEndAction(done).start() }
    private fun open(a: App) { if (q.text.isNotEmpty() && P.b("find_history")) P.save("finds", (listOf(q.text.toString()) + (P.data("finds")?.split('\n') ?: emptyList())).distinct().take(6).joinToString("\n")); Open.app(h, a); if (P.b("drawer_close")) postDelayed({ h.close() }, 300) }
    private fun web(t: String) { val u = when (P.s("find_engine")) { "google" -> "https://www.google.com/search?q="; "brave" -> "https://search.brave.com/search?q="; "startpage" -> "https://www.startpage.com/do/search?q="; "wikipedia" -> "https://en.wikipedia.org/w/index.php?search="; else -> "https://duckduckgo.com/?q=" }; runCatching { h.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u + Uri.encode(t)))) }.onFailure { h.note("No browser is installed") } }
    private fun sorted(): List<App> { val a = Apps.visible(); return when (P.s("drawer_sort")) { "most used" -> a.sortedByDescending { it.uses }; "recent" -> a.sortedByDescending { Apps.lastUse(it.id) }; "newest" -> a.sortedByDescending { it.since }; "colour" -> a.sortedBy { hue(it) }; "reverse" -> a.reversed(); else -> a } }
    private fun hue(a: App): Float { val b = Bitmap.createScaledBitmap(Apps.icon(h, a, px), 1, 1, true).getPixel(0, 0); val f = FloatArray(3); Color.colorToHSV(b, f); return if (f[1] < .12f) 400 + f[2] else f[0] }
    private fun show(t: String) {
        extra.removeAllViews()
        if (t.isEmpty()) {
            // An app is shown once: in the top row, or in the list, never in both.
            val n = cols.coerceAtLeast(4); val top = if (P.b("drawer_often")) Apps.often(n).takeIf { it.size > 2 } ?: emptyList() else emptyList(); if (top.isNotEmpty()) { extra.head("Often"); extra.put(line(top, n)) }
            if (P.b("find_history") && type) P.data("finds")?.split('\n')?.filter { it.isNotEmpty() }?.take(3)?.forEach { s -> extra.row(s, icon = R.drawable.ic_clock) { q.setText(s); q.setSelection(s.length) } }
            val a = sorted().filter { x -> top.none { it.id == x.id } }
            rows = when { P.s("drawer_style") == "groups" -> a.groupBy { Groups.of(h, it) }.toSortedMap().flatMap { (g, x) -> listOf<Any>(g) + x.chunked(cols) }; P.b("drawer_letters") && P.s("drawer_sort") == "name" -> a.groupBy { it.name.first().uppercaseChar().let { c -> if (c.isLetter()) "$c" else "#" } }.flatMap { (g, x) -> listOf<Any>(g) + x.chunked(cols) }; else -> a.chunked(cols) }
            rail.letters = a.map { it.name.first().uppercaseChar() }.filter { it.isLetter() }.distinct().sorted().joinToString("")
        } else {
            val (apps, sum) = Apps.search(t)
            if (P.b("find_sum") && sum != null) extra.row("= $sum", "Tap to copy", R.drawable.ic_copy) { h.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("", sum)) }
            rows = apps.chunked(cols)
            if (P.b("find_settings")) PAGES.filter { p -> t.length > 2 && p.first.contains(t, true) }.take(3).forEach { (n, a) -> extra.row(n, "Phone settings", R.drawable.ic_sliders) { runCatching { h.startActivity(Intent(a)) } } }
            if (P.b("find_helm") && t.length > 2) P.all.filter { it.app == "shore" && it.type != "act" && it.title.contains(t, true) }.take(3).forEach { f -> extra.row(f.title, "Control, ${f.group}", R.drawable.ic_sliders) { h.startActivity(Intent(h, Helm::class.java).putExtra("group", f.group)) } }
            if (P.b("find_store")) extra.row("Find \"$t\" in the app store", icon = R.drawable.ic_download) { runCatching { h.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + Uri.encode(t)))) }.onFailure { h.note("No app store is installed") } }
            if (P.b("find_web")) extra.row("Search the web for \"$t\"", icon = R.drawable.ic_globe) { web(t) }
        }
        ad.notifyDataSetChanged()
    }
    private fun line(a: List<App>, n: Int) = LinearLayout(h).apply { for (i in 0 until n) { val x = a.getOrNull(i); addView(if (x == null) View(h) else Cell(h, Item.app(x.id).also { it.x = -1 }, px, l.ink, P.b("drawer_label")).apply { setOnClickListener { Pearl.tick(it); open(x) }; setOnLongClickListener { Pearl.tick(it, true); Act2.app(h, x, null); true } }, LayoutParams(0, px + h.dp(if (P.b("drawer_label")) 38 else 18), 1f)) } }
    companion object { val PAGES = listOf("Wi-Fi" to Settings.ACTION_WIFI_SETTINGS, "Bluetooth" to Settings.ACTION_BLUETOOTH_SETTINGS, "Display and brightness" to Settings.ACTION_DISPLAY_SETTINGS, "Sound and volume" to Settings.ACTION_SOUND_SETTINGS, "Battery" to Intent.ACTION_POWER_USAGE_SUMMARY, "Storage" to Settings.ACTION_INTERNAL_STORAGE_SETTINGS, "Location" to Settings.ACTION_LOCATION_SOURCE_SETTINGS, "Security" to Settings.ACTION_SECURITY_SETTINGS, "Apps" to Settings.ACTION_APPLICATION_SETTINGS, "Date and time" to Settings.ACTION_DATE_SETTINGS, "Language" to Settings.ACTION_LOCALE_SETTINGS, "Keyboard" to Settings.ACTION_INPUT_METHOD_SETTINGS, "Accessibility" to Settings.ACTION_ACCESSIBILITY_SETTINGS, "Developer options" to Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, "Mobile network and data" to Settings.ACTION_DATA_ROAMING_SETTINGS, "About phone" to Settings.ACTION_DEVICE_INFO_SETTINGS) }
}
class Rail(c: Context, private val pick: (String) -> Unit) : View(c) {
    var letters = ""; set(v) { field = v; invalidate() }; private var on = -1; private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onDraw(c: Canvas) { if (letters.isEmpty()) return; val s = height.toFloat() / letters.length; letters.forEachIndexed { i, ch -> p.color = if (i == on) Pearl.look.accent else Pearl.look.muted; p.textSize = minOf(s * .75f, context.dpf(if (i == on) 17 else 11)); c.drawText("$ch", width / 2f, s * i + s * .7f, p) } }
    @android.annotation.SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean { if (letters.isEmpty()) return false; if (e.actionMasked == MotionEvent.ACTION_UP) on = -1 else { val i = (e.y / height * letters.length).toInt().coerceIn(letters.indices); if (i != on) { on = i; Pearl.tick(this); pick(letters[i].toString()) } }; invalidate(); return true }
}
