package com.expstudio.atlarilic.kit

import android.content.Context
import android.text.TextUtils
import android.view.*
import android.widget.*

/** A long list. Lines that leave the screen are used again, so ten thousand of them are no work. */
class Rows<T>(c: Context, private val fill: Line.(T) -> Unit) : ListView(c) {
    var items: List<T> = emptyList(); set(v) { field = v; made.notifyDataSetChanged() }
    /** The headline above an item, where one is wanted. */
    var head: ((T) -> String)? = null
    private val made = object : BaseAdapter() {
        override fun getCount() = items.size; override fun getItem(i: Int) = items[i]; override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, up: ViewGroup): View { val l = old as? Line ?: Line(context); l.clear(); val h = head?.invoke(items[i]); l.top(if (h != null && (i == 0 || head!!(items[i - 1]) != h)) h else ""); l.fill(items[i]); return l }
    }
    init { adapter = made; divider = null; selector = android.graphics.drawable.ColorDrawable(0); clipToPadding = false; setPadding(c.dp(10), 0, c.dp(10), c.dp(24)); isVerticalScrollBarEnabled = false; isFastScrollEnabled = false; cacheColorHint = 0 }
}
/** One line of such a list: a face or an icon, two texts, and buttons at the end. */
class Line(c: Context) : LinearLayout(c) {
    val top = c.label("", 13.5f, Pearl.look.muted, true).apply { setPadding(c.dp(12), c.dp(14), 0, c.dp(4)); if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }
    val row = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = c.dp(64); setPadding(c.dp(12), c.dp(8), c.dp(6), c.dp(8)) }
    val face = Face(c); val icon = c.iconView(R.drawable.ic_info, Pearl.look.accent).bead(); val title = c.label("", 16f); val sub = c.label("", 13.5f, Pearl.look.muted); val side = c.label("", 12.5f, Pearl.look.muted).apply { gravity = Gravity.END }; val end = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
    init {
        orientation = VERTICAL; addView(top); addView(row, LayoutParams(-1, -2)); row.background = if (Pearl.look.water) c.pearl(Pearl.look.surface, 24) else android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Pearl.look.line), null, c.pearl(Pearl.look.surface, 18, false))
        row.addView(face, LayoutParams(c.dp(44), c.dp(44)).apply { marginEnd = c.dp(14) }); row.addView(icon, LayoutParams(c.dp(beadSize), c.dp(beadSize)).apply { marginEnd = c.dp(14); marginStart = c.dp(if (Pearl.look.water) 2 else 6) })
        row.addView(LinearLayout(c).apply { orientation = VERTICAL; addView(title); addView(sub) }, LayoutParams(0, -2, 1f)); row.addView(side, LayoutParams(-2, -2).apply { marginStart = c.dp(8); marginEnd = c.dp(6) }); row.addView(end)
        title.maxLines = 1; title.ellipsize = TextUtils.TruncateAt.END; sub.maxLines = 2; sub.ellipsize = TextUtils.TruncateAt.END
    }
    fun clear() { face.visibility = GONE; icon.visibility = GONE; sub.visibility = GONE; side.visibility = GONE; end.removeAllViews(); row.setOnClickListener(null); row.setOnLongClickListener(null); row.isClickable = false; title.setTextColor(Pearl.look.ink); sub.setTextColor(Pearl.look.muted); title.typeface = Pearl.look.font }
    fun top(t: String) { top.text = t; top.visibility = if (t.isEmpty()) GONE else VISIBLE }
    fun face(name: String, photo: String?) { face.visibility = VISIBLE; face.show(name, photo) }
    fun icon(res: Int, color: Int = Pearl.look.accent) { icon.visibility = VISIBLE; icon.setImageResource(res); icon.setColorFilter(color) }
    fun text(t: CharSequence, s: CharSequence = "", strong: Boolean = false) { title.text = t; if (strong) title.typeface = android.graphics.Typeface.create(Pearl.look.font, android.graphics.Typeface.BOLD); if (s.isNotEmpty()) { sub.visibility = VISIBLE; sub.text = s } }
    fun side(t: CharSequence) { side.visibility = VISIBLE; side.text = t }
    fun act(res: Int, about: String, f: () -> Unit) = end.addView(context.iconButton(res, about, f), LayoutParams(context.dp(48), context.dp(48)))
    fun tap(f: () -> Unit) = row.setOnClickListener { Pearl.tick(it); f() }
    fun hold(f: () -> Unit) = row.setOnLongClickListener { Pearl.tick(it, true); f(); true }
}
class Tab(val icon: Int, val name: String, val dot: Boolean = false, val go: () -> Unit)
/** The row of places at the bottom of an app. */
fun Context.tabs(now: Int, items: List<Tab>) = LinearLayout(this).apply {
    setPadding(dp(12), dp(6), dp(12), dp(8)); items.forEachIndexed { i, t -> val on = i == now; val c = if (on) Pearl.look.accent else Pearl.look.muted
        addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; minimumHeight = dp(56); background = if (on) pearl(Pearl.look.surface, 20) else null; contentDescription = t.name + if (t.dot) ", new" else ""; isSelected = on; isFocusable = true
            addView(iconView(t.icon, if (t.dot) Pearl.look.accent else c), dp(24), dp(24)); addView(label(if (t.dot) "${t.name} •" else t.name, 12f, if (t.dot) Pearl.look.accent else c, on).apply { gravity = Gravity.CENTER; maxLines = 1 }); setOnClickListener { Pearl.tick(it); if (!on) t.go() } }, LinearLayout.LayoutParams(0, -2, 1f)) }
}
/** A search field that answers while you type. */
fun Context.finder(hint: String, v: String = "", f: (String) -> Unit) = EditText(this).apply {
    this.hint = hint; setText(v); setTextColor(Pearl.look.ink); setHintTextColor(Pearl.look.muted); typeface = Pearl.look.font; textSize = 16f * Pearl.look.textScale; background = pearl(Pearl.look.raised, 24); setPadding(dp(18), dp(12), dp(18), dp(12)); isSingleLine = true
    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
    addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun afterTextChanged(s: android.text.Editable?) = f(s.toString().trim()) })
}
/** Things above each other, the last one taking what is left. */
fun Context.column(vararg v: View) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; v.forEachIndexed { i, x -> addView(x, if (i == v.size - 1) LinearLayout.LayoutParams(-1, 0, 1f) else LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(4), dp(16), dp(8)) }) } }
fun Context.empty(t: String) = label(t, 15f, Pearl.look.muted).apply { gravity = Gravity.CENTER; setPadding(dp(40), dp(40), dp(40), dp(40)) }
/** "14:05" today, "Mon" this week, "3 Jan" before. */
fun Context.short(ms: Long): String { val f = if (android.text.format.DateUtils.isToday(ms)) android.text.format.DateUtils.FORMAT_SHOW_TIME else if (System.currentTimeMillis() - ms in 0..6 * 86400000L) android.text.format.DateUtils.FORMAT_SHOW_WEEKDAY or android.text.format.DateUtils.FORMAT_ABBREV_ALL else android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_ABBREV_ALL; return android.text.format.DateUtils.formatDateTime(this, ms, f) }
/** "Today", "Yesterday" or the date, for headlines. */
fun Context.dayName(ms: Long): String = android.text.format.DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), 86400000L, android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_WEEKDAY).toString()
fun android.app.Activity.go(i: android.content.Intent, none: String = "No app can do this") = runCatching { startActivity(i) }.onFailure { Toast.makeText(this, none, Toast.LENGTH_LONG).show() }.isSuccess
