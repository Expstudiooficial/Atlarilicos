package com.expstudio.atlarilic.shore

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.*
import android.view.animation.DecelerateInterpolator
import com.expstudio.atlarilic.kit.*
import kotlin.math.abs
import kotlin.math.roundToInt

/** Home screen pages, side by side, with a choice of how one turns into the next. */
class Pager(c: Context) : ViewGroup(c) {
    var at = 0f; private set
    val page get() = at.roundToInt().mod(maxOf(childCount, 1))
    var moved: (Float) -> Unit = {}
    var before: () -> Unit = {}
    private var x0 = 0f; private var y0 = 0f; private var start = 0f; private var drag = false
    private val slop = ViewConfiguration.get(c).scaledTouchSlop; private var v: VelocityTracker? = null; private var anim: ValueAnimator? = null
    private val loop get() = P.b("infinite") && childCount > 2
    override fun onMeasure(w: Int, h: Int) { super.onMeasure(w, h); for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)) }
    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) { for (i in 0 until childCount) getChildAt(i).layout(0, 0, r - l, b - t); place() }
    private fun place() {
        val n = childCount; val fx = if (Pearl.look.motion <= 0f) "slide" else P.s("page_fx")
        for (i in 0 until n) getChildAt(i).run {
            var d = i - at
            if (loop) { d = d.mod(n.toFloat()); if (d > n / 2f) d -= n }
            visibility = if (abs(d) < 1f) VISIBLE else INVISIBLE
            translationX = d * width; translationZ = 0f; alpha = 1f; scaleX = 1f; scaleY = 1f; rotationY = 0f; cameraDistance = 9000 * resources.displayMetrics.density; pivotX = width / 2f; pivotY = height / 2f
            when (fx) {
                "fade" -> { translationX = 0f; alpha = 1 - abs(d) }
                "stack" -> if (d < 0) { translationX = 0f; scaleX = 1 + d * .12f; scaleY = scaleX; alpha = 1 + d }
                "zoom" -> { scaleX = 1 - abs(d) * .3f; scaleY = scaleX; alpha = 1 - abs(d) * .7f }
                "cube" -> { pivotX = if (d < 0) width.toFloat() else 0f; rotationY = d * 80 }
                "flip" -> { translationX = 0f; rotationY = d * 180; if (abs(d) > .5f) visibility = INVISIBLE }
                "carousel" -> { rotationY = d * -32; scaleX = 1 - abs(d) * .14f; scaleY = scaleX }
            }
        }
        moved(at)
    }
    fun go(p: Int, animate: Boolean = true) {
        val to = if (loop) p.toFloat() else p.coerceIn(0, maxOf(childCount - 1, 0)).toFloat()
        anim?.cancel()
        if (!animate || Pearl.look.motion <= 0f) { at = if (loop) to.mod(childCount.toFloat()) else to; place(); return }
        anim = ValueAnimator.ofFloat(at, to).apply { duration = Pearl.ms(300); interpolator = if (Pearl.look.bounce > .05f) android.view.animation.OvershootInterpolator(Pearl.look.bounce * 1.6f) else DecelerateInterpolator(2f); addUpdateListener { at = it.animatedValue as Float; place() }; addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { if (loop) { at = at.mod(childCount.toFloat()); place() } } }); start() }
    }
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = e.x; y0 = e.y; start = at; drag = false; anim?.cancel(); v?.recycle(); v = VelocityTracker.obtain() }
            MotionEvent.ACTION_MOVE -> if (!drag && e.pointerCount == 1 && abs(e.x - x0) > slop && abs(e.x - x0) > abs(e.y - y0) * 1.3f) { drag = true; x0 = e.x }
        }
        v?.addMovement(e)
        return drag
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        v?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!drag && e.pointerCount == 1 && abs(e.x - x0) > slop && abs(e.x - x0) > abs(e.y - y0) * 1.3f) { drag = true; x0 = e.x; parent.requestDisallowInterceptTouchEvent(true) }
                if (drag) { var t = start - (e.x - x0) / width; if (!loop) { if (t < 0) t *= .3f; val m = childCount - 1f; if (t > m) t = m + (t - m) * .3f }; at = t; place() }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (drag) {
                v?.computeCurrentVelocity(1000); val s = v?.xVelocity ?: 0f
                if (!loop && start < .5f && at < -.12f) before()
                go(if (abs(s) > context.dpf(400)) (if (s < 0) kotlin.math.floor(start.toDouble()).toInt() + 1 else kotlin.math.ceil(start.toDouble()).toInt() - 1) else at.roundToInt()); drag = false
            }
        }
        return true
    }
}
class Dots(c: Context, private val ink: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); var at = 0f; set(v) { field = v; invalidate() }; var n = 1
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), context.dp(if (P.s("dots") == "none" || n < 2) 8 else 22))
    override fun onDraw(c: Canvas) {
        if (n < 2) return; val y = height / 2f; val x = width / 2f; val u = context.dpf(5)
        when (P.s("dots")) {
            "dots" -> for (i in 0 until n) { val k = (1 - abs(i - at.mod(n.toFloat()))).coerceIn(0f, 1f); p.color = Pearl.alpha(ink, .3f + .7f * k); val cx = x + (i - (n - 1) / 2f) * u * 3; c.drawRoundRect(cx - u * (.5f + k * .6f), y - u / 2, cx + u * (.5f + k * .6f), y + u / 2, u, u, p) }
            "line" -> { val w = u * 5 * n; p.color = Pearl.alpha(ink, .25f); c.drawRoundRect(x - w / 2, y - u * .3f, x + w / 2, y + u * .3f, u, u, p); p.color = ink; val s = x - w / 2 + at.mod(n.toFloat()).coerceAtMost(n - 1f) * w / n; c.drawRoundRect(s, y - u * .3f, s + w / n, y + u * .3f, u, u, p) }
            "numbers" -> { p.color = ink; p.textAlign = Paint.Align.CENTER; p.textSize = context.dpf(13); p.typeface = Pearl.look.font; c.drawText("${at.roundToInt().mod(n) + 1} of $n", x, y + u, p) }
        }
    }
}

/** The dock. What lies under the finger rises, what lies beside it a little less. */
class Swell(c: Context) : android.widget.LinearLayout(c) {
    private var x = 0f; private var high = 0f; private var anim: ValueAnimator? = null
    private fun lift() { for (i in 0 until childCount) getChildAt(i).run { val k = (x - (left + right) / 2f) / maxOf(1, width) ; val s = high * kotlin.math.exp(-k * k * 1.6f); scaleX = 1 + .16f * s; scaleY = scaleX; translationY = -context.dpf(7) * s } }
    private fun to(v: Float) { anim?.cancel(); anim = ValueAnimator.ofFloat(high, v).apply { duration = Pearl.ms(if (v > 0) 130 else 380); if (v == 0f) interpolator = android.view.animation.OvershootInterpolator(2.2f); addUpdateListener { high = it.animatedValue as Float; lift() }; start() } }
    override fun dispatchTouchEvent(e: MotionEvent): Boolean { when (e.actionMasked) { 0 -> { x = e.x; to(1f) }; 2 -> { x = e.x; lift() }; 1, 3 -> to(0f) }; return super.dispatchTouchEvent(e) }
    init { clipChildren = false; clipToPadding = false }
}

/** One app, folder or app group on the board. */
class Cell(c: Context, val item: Item, private val px: Int, private val ink: Int, private val caption: Boolean, private val lines: Int = 1) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val apps = item.ids.mapNotNull { Apps[it] }
    private val title = when { item.name.isNotEmpty() -> item.name; item.type == "app" -> apps.firstOrNull()?.name ?: ""; else -> "Folder" }
    private var down = 0f; private val jelly = P.b("icon_jelly") && !Water.still
    init { contentDescription = title + when (item.type) { "folder" -> ", folder with ${count(apps.size, "app")}"; "group" -> ", opens ${count(apps.size, "app")} together"; else -> badge().let { if (it > 0) ", ${count(it, "notification")}" else "" } }; isFocusable = true; isClickable = true; isLongClickable = true }
    private fun badge() = if (P.s("badge") == "none") 0 else apps.sumOf { Apps.badges[it.pkg] ?: 0 }
    override fun setPressed(b: Boolean) { val ch = b != isPressed; super.setPressed(b); if (ch) ValueAnimator.ofFloat(down, if (b) 1f else 0f).apply { val j = jelly && !b; duration = Pearl.ms(if (b) 90 else if (j) 700 else 220); if (j) interpolator = android.view.animation.Interpolator { t -> 1 - kotlin.math.exp(-5.5f * t) * kotlin.math.cos(15f * t) } else if (!b) interpolator = Pearl.spring(); addUpdateListener { down = it.animatedValue as Float; invalidate() }; start() } }
    fun iconTop(): Float = ((height - px - if (caption) context.dpf(6) + lines * context.dpf(P.i("label_size")) * 1.2f * Pearl.look.textScale else 0f) / 2).coerceAtLeast(0f)
    override fun onDraw(c: Canvas) {
        val l = Pearl.look; val x = (width - px) / 2f; val y = iconTop(); val s = 1 - down * l.press * .012f
        c.save(); c.scale(if (jelly) 1 + down * .09f else s, if (jelly) 1 - down * .13f else s, width / 2f, y + px * if (jelly) .75f else .5f)
        if (item.type == "app") apps.firstOrNull()?.let { c.drawBitmap(Apps.icon(context, it, px), x, y, p) } else preview(c, x, y)
        val n = badge()
        if (n > 0) {
            val r = if (P.s("badge") == "dot") px * .1f else px * .17f; val bx = if (P.s("badge_side") == "left") x + r * .8f else x + px - r * .8f; val by = y + r * .8f
            p.style = Paint.Style.FILL; p.color = Color.parseColor(P.s("badge_color")); c.drawCircle(bx, by, r, p)
            if (P.s("badge") == "number") { p.color = if (Color.luminance(p.color) > .5f) Color.BLACK else Color.WHITE; p.textAlign = Paint.Align.CENTER; p.textSize = r * 1.25f; p.typeface = Typeface.DEFAULT_BOLD; c.drawText(if (n > 99) "99" else "$n", bx, by + r * .44f, p) }
        } else if (P.b("icon_new") && item.type == "app") apps.firstOrNull()?.let { if (it.uses == 0 && it.since > (P.data("ready")?.toLongOrNull() ?: Long.MAX_VALUE) && System.currentTimeMillis() - it.since < 3 * 86_400_000L) { p.color = l.accent; c.drawCircle(x + px - px * .08f, y + px * .08f, px * .07f, p) } }
        c.restore()
        if (!caption) return
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.typeface = l.font; p.color = ink; p.textSize = context.dpf(P.i("label_size")) * l.textScale
        if (P.b("label_shadow")) p.setShadowLayer(context.dpf(2), 0f, context.dpf(1), if (Color.luminance(ink) > .5f) 0x99000000.toInt() else 0x66FFFFFF) else p.clearShadowLayer()
        var t = when (P.s("label_case")) { "lower" -> title.lowercase(); "upper" -> title.uppercase(); else -> title }; var ty = y + px + context.dpf(4) + p.textSize; val room = width - context.dpf(6)
        for (k in 1..lines) { if (t.isEmpty()) break; val tp = android.text.TextPaint(p); var cut = tp.breakText(t, true, room, null); val out = if (k == lines && cut < t.length) android.text.TextUtils.ellipsize(t, tp, room, android.text.TextUtils.TruncateAt.END).toString().also { cut = t.length } else { if (cut < t.length) t.lastIndexOf(' ', cut).takeIf { it > 0 }?.let { cut = it }; t.substring(0, cut) }; c.drawText(out, width / 2f, ty, p); t = t.substring(cut).trim(); ty += p.textSize * 1.15f }
        p.clearShadowLayer()
    }
    private fun preview(c: Canvas, x: Float, y: Float) {
        val l = Pearl.look; val m = Matrix().apply { setRectToRect(RectF(0f, 0f, 1f, 1f), RectF(x + px * .03f, y + px * .03f, x + px * .97f, y + px * .97f), Matrix.ScaleToFit.FILL) }; val o = Path().also { Forge.shapeNow().transform(m, it) }
        p.style = Paint.Style.FILL; p.color = if (item.type == "group") l.soft else l.raised; c.drawPath(o, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = px * .025f; p.shader = SweepGradient(x + px / 2f, y + px / 2f, l.rim, null); c.drawPath(o, p); p.shader = null; p.style = Paint.Style.FILL
        fun put(a: App, cx: Float, cy: Float, k: Float, turn: Float = 0f) { val s = px * k; c.save(); c.rotate(turn, x + cx * px, y + cy * px); c.drawBitmap(Apps.icon(context, a, px), null, RectF(x + cx * px - s / 2, y + cy * px - s / 2, x + cx * px + s / 2, y + cy * px + s / 2), p); c.restore() }
        val a = apps.take(4)
        if (item.type == "group") { a.take(2).forEachIndexed { i, v -> put(v, .32f + i * .36f, .5f, .36f) }; return }
        when (P.s("folder_look")) { "stack" -> a.take(3).reversed().forEachIndexed { i, v -> put(v, .5f + (i - 1) * .06f, .42f + i * .08f, .5f) }; "fan" -> a.take(3).forEachIndexed { i, v -> put(v, .3f + i * .2f, .52f - (i == 1).let { if (it) .06f else 0f }, .42f, (i - 1) * 16f) }; else -> a.forEachIndexed { i, v -> put(v, .33f + i % 2 * .34f, .33f + i / 2 * .34f, .28f) } }
    }
}

/** A page: a grid of cells and widgets. */
class Grid(c: Context, val n: Int) : ViewGroup(c) {
    val cw get() = (width - paddingLeft - paddingRight) / P.i("cols"); val ch get() = (height - paddingTop - paddingBottom) / P.i("rows")
    init { val x = context.dp(P.i("pad_x")); val y = context.dp(P.i("pad_y")); setPadding(x, y, x, y) }
    override fun onMeasure(w: Int, h: Int) { super.onMeasure(w, h); val cw = (measuredWidth - paddingLeft - paddingRight) / P.i("cols"); val ch = (measuredHeight - paddingTop - paddingBottom) / P.i("rows"); for (i in 0 until childCount) getChildAt(i).let { val t = it.tag as Item; it.measure(MeasureSpec.makeMeasureSpec(cw * t.w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch * t.h, MeasureSpec.EXACTLY)) } }
    override fun onLayout(b: Boolean, l: Int, t: Int, r: Int, bt: Int) { for (i in 0 until childCount) getChildAt(i).let { val k = it.tag as Item; val x = paddingLeft + k.x * cw; val y = paddingTop + k.y * ch; it.layout(x, y, x + cw * k.w, y + ch * k.h) } }
    fun cell(x: Float, y: Float) = ((x - paddingLeft) / maxOf(cw, 1)).toInt().coerceIn(0, P.i("cols") - 1) to ((y - paddingTop) / maxOf(ch, 1)).toInt().coerceIn(0, P.i("rows") - 1)
}
