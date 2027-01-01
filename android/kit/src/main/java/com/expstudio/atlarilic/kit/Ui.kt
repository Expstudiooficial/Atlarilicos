package com.expstudio.atlarilic.kit

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.*
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.*

fun Context.dp(v: Number) = (v.toFloat() * resources.displayMetrics.density).toInt()
fun Context.dpf(v: Number) = v.toFloat() * resources.displayMetrics.density
fun size(n: Long): String { if (n < 1000) return "$n B"; var x = n / 1000.0; var u = 0; while (x >= 1000 && u < 3) { x /= 1000; u++ }; return (if (x < 10) "%.1f" else "%.0f").format(x) + " " + listOf("KB", "MB", "GB", "TB")[u] }
fun count(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"

/** Base screen: Pearl window, a scrolling column, and a back stack of pages inside one activity. */
abstract class Screen : Activity() {
    /** A page scrolls as a whole. One with a view of its own in [full], such as a long list, takes the space as it is. */
    class Page(val title: String, val full: (() -> View)? = null, val build: Col.() -> Unit = {}) { var scroll = 0 }
    val stack = ArrayList<Page>()
    private lateinit var root: FrameLayout
    private var scroller: ScrollView? = null
    private var loaded = 0
    /** Buttons beside the page title. */
    open fun tools(p: Page): List<Triple<Int, String, () -> Unit>> = emptyList()
    open val bottom: View? get() = null
    abstract fun home(): Page

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        P.init(this); Pearl.load(this); Pearl.window(this)
        root = FrameLayout(this)
        setContentView(root)
        stack.add(home())
        render()
        if (android.os.Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { back() }
    }
    override fun onResume() { super.onResume(); Tilt.start(this); if (loaded++ > 0) refresh() }
    override fun onPause() { super.onPause(); Tilt.stop(this) }
    @Deprecated("Deprecated in Java") override fun onBackPressed() = back()
    open fun back() { if (stack.size > 1) { stack.removeAt(stack.size - 1); render() } else finish() }
    fun open(title: String, build: Col.() -> Unit) { scroller?.let { stack.last().scroll = it.scrollY }; stack.add(Page(title, null, build)); render(true) }
    fun full(title: String, f: () -> View) { scroller?.let { stack.last().scroll = it.scrollY }; stack.add(Page(title, f)); render(true) }
    fun refresh() { scroller?.let { stack.last().scroll = it.scrollY }; render() }

    fun render(enter: Boolean = false) {
        val page = stack.last()
        root.removeAllViews()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(14), dp(12), dp(8)) }
        if (stack.size > 1) bar.addView(iconButton(R.drawable.ic_back, "Back") { back() }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { if (Pearl.look.water) marginEnd = dp(12) else marginStart = -dp(12) })
        bar.addView(label(page.title, 26f, Pearl.look.ink, true).apply { if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }, LinearLayout.LayoutParams(0, -2, 1f))
        for ((i, d, f) in tools(page)) bar.addView(iconButton(i, d, f), dp(48), dp(48))
        box.addView(bar)
        page.full?.let { f ->
            scroller = null; box.addView(f(), LinearLayout.LayoutParams(-1, 0, 1f)); finish(box); return
        }
        val col = Col(this).apply(page.build)
        val sv = ScrollView(this).apply { isVerticalScrollBarEnabled = false; clipToPadding = false; addView(col); setPadding(0, 0, 0, dp(32)) }
        scroller = sv
        if (page.scroll > 0) sv.post { sv.scrollTo(0, page.scroll) }
        box.addView(sv, LinearLayout.LayoutParams(-1, 0, 1f))
        finish(box)
        if (enter && Pearl.look.motion > 0) { col.translationY = dpf(14); col.alpha = 0f; col.animate().translationY(0f).alpha(1f).setDuration(Pearl.ms(220)).start() }
    }
    private fun finish(box: LinearLayout) {
        bottom?.let { b -> (b.parent as? ViewGroup)?.removeView(b); box.addView(b) }
        root.addView(box)
        root.setOnApplyWindowInsetsListener { _, i ->
            if (android.os.Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout()).let { box.setPadding(it.left, it.top, it.right, it.bottom) }
            else @Suppress("DEPRECATION") box.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom)
            i
        }
        root.requestApplyInsets()
    }
    fun note(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()
}

fun Context.label(t: CharSequence, sp: Float = 15f, color: Int = Pearl.look.ink, bold: Boolean = false) = TextView(this).apply {
    text = t; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * Pearl.look.textScale); setLineSpacing(0f, 1.12f)
    typeface = if (bold) weight(Pearl.look.font) else Pearl.look.font
}
private fun weight(f: Typeface): Typeface = if (android.os.Build.VERSION.SDK_INT >= 28) Typeface.create(f, 600, false) else Typeface.create(f, Typeface.BOLD)
fun Context.pearl(fill: Int = Pearl.look.surface, radius: Number = Pearl.look.radius, rim: Boolean = true): android.graphics.drawable.Drawable = if (Pearl.look.water) WaterDrawable(resources.displayMetrics.density, fill, dpf(radius)) else PearlDrawable(resources.displayMetrics.density, fill, dpf(radius), rim)
fun Context.iconView(res: Int, color: Int = Pearl.look.ink) = ImageView(this).apply { setImageResource(res); setColorFilter(color); scaleType = ImageView.ScaleType.CENTER_INSIDE }
fun Context.iconButton(res: Int, about: String, f: () -> Unit) = ImageButton(this).apply {
    setImageResource(res); setColorFilter(Pearl.look.ink); contentDescription = about; if (android.os.Build.VERSION.SDK_INT >= 26) tooltipText = about
    background = drop(); jelly(.16f); if (Pearl.look.water) { scaleType = ImageView.ScaleType.CENTER_INSIDE; dp(13).let { setPadding(it, it, it, it) } }
    setOnClickListener { Pearl.tick(it); f() }
}

/** A column of Pearl building blocks. */
class Col(c: Context) : LinearLayout(c) {
    init { orientation = VERTICAL; setPadding(c.dp(16), 0, c.dp(16), 0) }
    private val l get() = Pearl.look
    fun <T : View> put(v: T, gap: Int = 5, h: Int = -2, f: T.() -> Unit = {}): T { v.f(); addView(v, LayoutParams(-1, h).apply { topMargin = context.dp(gap); bottomMargin = context.dp(gap) }); return v }
    fun head(t: String) = put(context.label(t, 14f, l.muted, true), 4) { setPadding(context.dp(6), context.dp(14), 0, 0) }
    fun text(t: CharSequence, color: Int = l.muted) = put(context.label(t, 15f, color), 4) { setPadding(context.dp(6), 0, context.dp(6), 0) }
    fun card(f: Col.() -> Unit): Col = put(Col(context)) { background = context.pearl(); setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12)); Tilt.watch(this); f() }

    fun row(title: String, sub: String = "", icon: Int = 0, end: View? = null, tint: Int = l.accent, hold: (() -> Unit)? = null, f: (() -> Unit)?): View {
        val r = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; background = context.pearl(); minimumHeight = context.dp(60); setPadding(context.dp(16), context.dp(11), context.dp(14), context.dp(11)) }
        if (icon != 0) r.addView(context.iconView(icon, tint).bead(), LayoutParams(context.dp(beadSize), context.dp(beadSize)).apply { marginEnd = context.dp(14) })
        val t = LinearLayout(context).apply { orientation = VERTICAL }
        t.addView(context.label(title, 16f, l.ink))
        if (sub.isNotEmpty()) t.addView(context.label(sub, 13.5f, l.muted))
        r.addView(t, LayoutParams(0, -2, 1f))
        end?.let { r.addView(it, LayoutParams(-2, -2).apply { marginStart = context.dp(12) }) }
        if (f != null) { r.setOnClickListener { Pearl.tick(it); f() }; r.jelly(.022f) }
        if (hold != null) r.setOnLongClickListener { Pearl.tick(it, true); hold(); true }
        Tilt.watch(r)
        return put(r, 4)
    }
    fun button(t: String, main: Boolean = true, icon: Int = 0, f: () -> Unit) = put(LinearLayout(context), 6) {
        gravity = Gravity.CENTER; minimumHeight = context.dp(54); isFocusable = true
        background = context.pearl(if (main) l.accent else l.raised, 27); jelly()
        val c = if (main) l.onAccent else l.ink
        if (icon != 0) addView(context.iconView(icon, c), LayoutParams(context.dp(20), context.dp(20)).apply { marginEnd = context.dp(10) })
        addView(context.label(t, 16f, c, true)); contentDescription = t
        setOnClickListener { Pearl.tick(it); f() }; Tilt.watch(this)
    }
    fun switch(title: String, sub: String, on: Boolean, f: (Boolean) -> Unit) { val s = Knob(context, on); lateinit var r: View; r = row(title, sub, end = s) { s.on = !s.on; r.stateDescriptionCompat(s.on); f(s.on) }; r.stateDescriptionCompat(on) }
    fun slider(title: String, v: Int, range: IntRange, f: (Int) -> Unit) = card {
        val n = context.label("$v", 15f, l.accent, true)
        addView(LinearLayout(context).apply { addView(context.label(title, 16f), LayoutParams(0, -2, 1f)); addView(n) })
        if (l.water) addView(River(context, range, v) { x, done -> n.text = "$x"; if (done) f(x) }.apply { contentDescription = title }, LayoutParams(-1, context.dp(46))) else addView(SeekBar(context).apply {
            max = range.last - range.first; progress = v - range.first; contentDescription = title
            progressTintList = android.content.res.ColorStateList.valueOf(l.accent); thumbTintList = progressTintList; progressBackgroundTintList = android.content.res.ColorStateList.valueOf(l.line)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onProgressChanged(s: SeekBar, p: Int, u: Boolean) { n.text = "${p + range.first}" }; override fun onStartTrackingTouch(s: SeekBar) {}; override fun onStopTrackingTouch(s: SeekBar) = f(s.progress + range.first) })
        }, LayoutParams(-1, context.dp(40)))
    }
    fun field(hint: String, v: String = "", secret: Boolean = false, lines: Int = 1, go: ((String) -> Unit)? = null) = put(EditText(context), 5) {
        setText(v); this.hint = hint; setTextColor(l.ink); setHintTextColor(l.muted); typeface = l.font; textSize = 16f * l.textScale
        background = context.pearl(l.raised); setPadding(context.dp(18), context.dp(14), context.dp(18), context.dp(14))
        inputType = when { secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; lines > 1 -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES; else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        if (lines > 1) { minLines = lines; gravity = Gravity.TOP }
        if (go != null) { imeOptions = EditorInfo.IME_ACTION_DONE; setOnEditorActionListener { t, _, _ -> go(t.text.toString()); true } }
    }
    fun bar(part: Float, color: Int = l.accent) = put(Bar(context, floatArrayOf(part), intArrayOf(color)), 8, context.dp(10))
    fun ring(big: String, small: String, part: Float, color: Int = l.accent) = put(Ring(context, big, small, part, color), 10, context.dp(210))
}
fun View.stateDescriptionCompat(on: Boolean) { if (android.os.Build.VERSION.SDK_INT >= 30) stateDescription = if (on) "On" else "Off" }

/** On/off switch. */
class Knob(c: Context, start: Boolean) : View(c) {
    private var at = if (start) 1f else 0f
    private val pool = Pool(at); private val head = Pull(at, 420f, 24f); private val tail = Pull(at, 190f, 21f); private val r = RectF(); private val blob = FloatArray(4)
    var on = start; set(v) { field = v; if (Pearl.look.water) { head.to = if (v) 1f else 0f; tail.to = head.to; pool.level = head.to; pool.splash(.5f, if (v) 2.2f else -2.2f); invalidate(); return }; android.animation.ValueAnimator.ofFloat(at, if (v) 1f else 0f).apply { duration = Pearl.ms(180); addUpdateListener { at = it.animatedValue as Float; invalidate() }; start() } }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(context.dp(if (Pearl.look.water) 58 else 50), context.dp(if (Pearl.look.water) 36 else 30))
    private fun water(c: Canvas) {
        val l = Pearl.look; val d = context.dpf(1); val a = head.step(); val b = tail.step(); val w = pool.step(); r.set(2 * d, 2 * d, width - 2 * d, height - 3 * d)
        Water.draw(c, r, d, r.height(), l.line, 1, pool.h, Water.mix(l.accent, 0xFF2BA4F0.toInt(), .25f))
        val k = r.height() / 2; val run = r.width() - 2 * k; val gap = kotlin.math.abs(head.at - tail.at); blob[0] = r.left + k + head.at * run; blob[1] = k - 2.5f * d - gap * 2 * d; blob[2] = r.left + k + tail.at * run; blob[3] = (k - 2.5f * d - gap * 7 * d).coerceAtLeast(3 * d)
        Water.draw(c, r, d, k, 0xF7FFFFFF.toInt(), blob = blob); if (a || b || w) postInvalidateOnAnimation()
    }
    override fun onDraw(c: Canvas) {
        if (Pearl.look.water) return water(c)
        val l = Pearl.look; val h = height.toFloat(); val r = h / 2
        p.color = android.animation.ArgbEvaluator().evaluate(at, l.line, l.accent) as Int; c.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, p)
        p.color = if (at > .5f) l.onAccent else l.raised; c.drawCircle(r + (width - h) * at, r, r - context.dpf(3.5), p)
    }
}
class Bar(c: Context, private val parts: FloatArray, private val colors: IntArray) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val clip = Path(); private val pool = if (Pearl.look.water && parts.size == 1) Pool(parts[0].coerceIn(0f, 1f)).also { it.splash(.5f, .8f) } else null; private val r = RectF()
    override fun onDraw(c: Canvas) {
        if (pool != null) { val d = context.dpf(1); r.set(d, 0f, width - d, height - d); val w = pool.step(); Water.draw(c, r, d, r.height(), Pearl.look.line, 1, pool.h, colors[0]); if (w) postInvalidateOnAnimation(); return }
        val h = height.toFloat(); clip.rewind(); clip.addRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, Path.Direction.CW); c.clipPath(clip); c.drawColor(Pearl.look.line)
        var x = 0f; parts.forEachIndexed { i, v -> p.color = colors[i % colors.size]; val w = v.coerceIn(0f, 1f) * width; c.drawRect(x, 0f, x + w, h, p); x += w }
    }
}
class Ring(c: Context, var big: String, var small: String, var part: Float, private val color: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pool = if (Pearl.look.water) Pool(part.coerceIn(0f, 1f)).also { it.splash(.2f, .9f); Tilt.watch(this, true) } else null; private val drops = Drops(); private val r = RectF()
    init { contentDescription = "$big $small" }
    @android.annotation.SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean { if (pool != null && e.actionMasked == 0) { drops.hit(e.x, e.y); pool.splash((e.x - r.left) / r.width().coerceAtLeast(1f), -1.6f); invalidate() }; return super.onTouchEvent(e) }
    fun set(b: String, s: String, v: Float) { big = b; small = s; part = v; pool?.run { val n = v.coerceIn(0f, 1f); if (kotlin.math.abs(n - level) > .004f) splash(.4f, (n - level) * 2); level = n }; contentDescription = "$b $s"; invalidate() }
    override fun onDraw(c: Canvas) {
        val l = Pearl.look; val w = context.dpf(14); val r = minOf(width, height) / 2f - w; val (x, y) = width / 2f to height / 2f
        if (pool != null) { val d = context.dpf(1); val k = r + w * .6f; this.r.set(x - k, y - k, x + k, y + k); val live = drops.step(); val m = pool.step(); Water.draw(c, this.r, d, k, l.surface, 0, pool.h, Water.mix(color, if (l.dark) l.ground else if (color == l.accent) 0xFFC4ECFF.toInt() else Color.WHITE, if (l.dark) .52f else .56f), drops = if (live) drops.now else null); if (live || m) postInvalidateOnAnimation() } else {
        p.style = Paint.Style.STROKE; p.strokeWidth = w; p.strokeCap = Paint.Cap.ROUND; p.color = l.line; c.drawCircle(x, y, r, p)
        p.color = color; c.drawArc(x - r, y - r, x + r, y + r, -90f, 360 * part.coerceIn(0f, 1f), false, p) }
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.create(l.font, Typeface.BOLD); p.color = l.ink; p.textSize = context.dpf(30)
        val k = (r * 1.6f / p.measureText(big)).coerceAtMost(1f); p.textSize *= k; c.drawText(big, x, y + context.dpf(6), p)
        p.typeface = l.font; p.color = if (pool != null) l.ink else l.muted; p.textSize = context.dpf(14); c.drawText(small, x, y + context.dpf(30), p)
    }
}

/** A sheet that rises from the bottom. */
fun Activity.sheet(title: String, f: Col.(Dialog) -> Unit): Dialog {
    val d = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
    val col = Col(this)
    col.addView(label(title, 20f, Pearl.look.ink, true).apply { setPadding(dp(6), dp(6), 0, dp(6)) })
    col.f(d)
    val sv = object : ScrollView(this) { override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(resources.displayMetrics.heightPixels * 4 / 5, MeasureSpec.AT_MOST)) }
    sv.addView(col); sv.background = pearl(Pearl.look.ground, 34); sv.setPadding(0, dp(18), 0, dp(24)); sv.isVerticalScrollBarEnabled = false; sv.isClickable = true
    d.setContentView(FrameLayout(this).apply { setPadding(dp(8), 0, dp(8), dp(8)); setOnClickListener { d.dismiss() }; fitsSystemWindows = true; addView(sv, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)) })
    d.window?.apply { @Suppress("DEPRECATION") run { statusBarColor = 0; navigationBarColor = 0 }; if (android.os.Build.VERSION.SDK_INT >= 29) isNavigationBarContrastEnforced = false; if (android.os.Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(false); setLayout(-1, -1); setDimAmount(.35f); addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND); @Suppress("DEPRECATION") setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE) }
    d.show()
    if (Pearl.look.motion > 0) { sv.translationY = dpf(60); sv.alpha = 0f; sv.animate().translationY(0f).alpha(1f).setDuration(Pearl.ms(240)).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start() }
    return d
}
fun Activity.confirm(title: String, body: String, yes: String, f: () -> Unit) = sheet(title) { d -> text(body); button(yes) { d.dismiss(); f() }; button("Cancel", false) { d.dismiss() } }
fun Activity.ask(title: String, hint: String, v: String = "", ok: String = "Save", secret: Boolean = false, f: (String) -> Unit) = sheet(title) { d -> val t = field(hint, v, secret) { d.dismiss(); f(it) }; button(ok) { d.dismiss(); f(t.text.toString()) }; t.requestFocus(); d.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or 16) }
fun Activity.choose(title: String, items: List<String>, now: String? = null, f: (Int) -> Unit) = sheet(title) { d -> items.forEachIndexed { i, s -> row(s, icon = if (s == now) R.drawable.ic_check else 0) { d.dismiss(); f(i) } } }

private val SWATCHES = listOf("#0B6E78", "#10243A", "#2F6FDE", "#1E8E5A", "#7A9B1E", "#E0A100", "#E4703A", "#D94141", "#D1477A", "#8A5A3C", "#5F6B76", "#111111")
fun Activity.pickColor(title: String, now: String, f: (String) -> Unit) = sheet(title) { d ->
    val grid = GridLayout(context).apply { columnCount = 6 }
    val w = (resources.displayMetrics.widthPixels - dp(64)) / 6
    for (s in SWATCHES) grid.addView(View(context).apply { background = pearl(Color.parseColor(s), 40, false); contentDescription = s; setOnClickListener { d.dismiss(); f(s) } }, w, w)
    put(grid)
    val t = field("Or type a colour like #0B6E78", now)
    button("Use this colour") { runCatching { Color.parseColor(t.text.toString()) }.onSuccess { d.dismiss(); f("#%06X".format(it and 0xffffff)) }.onFailure { t.error = "Use a form like #0B6E78" } }
}

/** Settings pages, built from the registry. */
fun nice(s: String) = P.say(s)
fun Screen.settingRow(c: Col, x: Feature, changed: (String) -> Unit) = with(c) {
    val save = { v: Any -> P.set(x.key, v); changed(x.key) }
    when (x.type) {
        "bool" -> switch(x.title, "", P.b(x.key)) { save(it) }
        "int" -> slider(x.title, P.i(x.key), x.range) { save(it) }
        "pick" -> row(x.title, nice(P.s(x.key))) { choose(x.title, x.choices.map(::nice), nice(P.s(x.key))) { i -> save(x.choices[i]); refresh() } }
        "color" -> row(x.title, P.s(x.key), end = View(context).apply { background = pearl(Color.parseColor(P.s(x.key)), 14, false); minimumWidth = dp(28); minimumHeight = dp(28) }) { pickColor(x.title, P.s(x.key)) { v -> save(v); refresh() } }
        "text" -> row(x.title, if ("pin" in x.key || "key" in x.key) (if (P.s(x.key).isEmpty()) "Not set" else "Set") else P.s(x.key).ifEmpty { "Not set" }) { ask(x.title, x.title, P.s(x.key)) { v -> save(v.trim()); refresh() } }
    }
}
fun Screen.settings(c: Col, changed: (String) -> Unit = {}) {
    val mine = P.all.filter { it.app == P.app && it.type != "act" }
    for ((g, xs) in mine.groupBy { it.group }) c.row(g, count(xs.size, "option"), R.drawable.ic_sliders) { open(g) { xs.forEach { settingRow(this, it, changed) } } }
}

/** Rows for every action in a registry group. */
fun Col.acts(group: String, icon: (String) -> Int = { 0 }, sub: (String) -> String = { "" }, keep: (String) -> Boolean = { true }, f: (String) -> Unit) =
    P.all.filter { it.app == P.app && it.group == group && it.type == "act" && keep(it.key) }.forEach { x -> row(x.title, sub(x.key), icon(x.key)) { f(x.key) } }
fun Context.copy(t: String) { getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("", t)); Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show() }
/** All-files access, which a file manager, a cleaner and a virus scanner need. */
fun canFiles(c: Context) = if (android.os.Build.VERSION.SDK_INT >= 30) android.os.Environment.isExternalStorageManager() else c.checkSelfPermission("android.permission.WRITE_EXTERNAL_STORAGE") == 0
fun Activity.askFiles() {
    if (android.os.Build.VERSION.SDK_INT >= 30) runCatching { startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.net.Uri.parse("package:$packageName"))) }.onFailure { startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
    else requestPermissions(arrayOf("android.permission.WRITE_EXTERNAL_STORAGE", "android.permission.READ_EXTERNAL_STORAGE"), 1)
}
fun Col.needFiles(a: Activity, why: String) { ring("Files", "not allowed yet", 0f); text(why); button("Allow file access") { a.askFiles() } }
/** Posts a notification, making its channel on the way. */
fun notify(c: Context, id: Int, title: String, text: String, icon: Int, open: Class<*>) {
    val m = c.getSystemService(android.app.NotificationManager::class.java)
    m.createNotificationChannel(android.app.NotificationChannel("main", "Alerts", android.app.NotificationManager.IMPORTANCE_DEFAULT))
    m.notify(id, android.app.Notification.Builder(c, "main").setSmallIcon(icon).setContentTitle(title).setContentText(text).setStyle(android.app.Notification.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(android.app.PendingIntent.getActivity(c, id, android.content.Intent(c, open), 67108864)).build())
}
fun day(t: Long): String = android.text.format.DateUtils.getRelativeTimeSpanString(t * 1000, System.currentTimeMillis(), 60_000).toString()
