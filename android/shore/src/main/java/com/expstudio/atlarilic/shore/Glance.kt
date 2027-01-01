package com.expstudio.atlarilic.shore

import android.app.AlarmManager
import android.content.Context
import android.graphics.*
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import android.text.format.DateFormat
import android.view.View
import com.expstudio.atlarilic.kit.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** The clock and the few facts worth seeing first. */
class Glance(c: Context, private val ink: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val style = P.s("glance_style"); private val big = context.dpf(P.i("glance_size"))
    private val tick = object : Runnable { override fun run() { invalidate(); contentDescription = lines().joinToString(", "); val step = if (P.b("glance_seconds") || style == "analog" && P.b("glance_seconds")) 1000L else 60_000L; postDelayed(this, step - System.currentTimeMillis() % step) } }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); tick.run(); if (style == "water") { Tilt.watch(this, true); full.splash(.2f, .9f) } }
    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean { if (style == "water" && e.actionMasked == 0) { full.splash((e.x / maxOf(1, width)), -1.5f); invalidate() }; return super.dispatchTouchEvent(e) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(tick) }
    private val h24 get() = when (P.s("glance_24")) { "12" -> false; "24" -> true; else -> DateFormat.is24HourFormat(context) }
    private fun time(t: LocalTime): String = t.format(DateTimeFormatter.ofPattern((if (h24) "HH:mm" else "h:mm") + if (P.b("glance_seconds")) ":ss" else ""))
    private fun words(t: LocalTime): List<String> {
        val n = listOf("twelve", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven")
        val m = (t.minute + 2) / 5 * 5; val h = n[(t.hour + if (m > 30) 1 else 0) % 12]
        val part = mapOf(5 to "five", 10 to "ten", 15 to "quarter", 20 to "twenty", 25 to "twenty-five", 30 to "half")
        return when (m) { 0 -> listOf(h, "o'clock"); 60 -> listOf(n[(t.hour + 1) % 12], "o'clock"); in 1..30 -> listOf("${part[m]} past", h); else -> listOf("${part[60 - m]} to", h) }
    }
    private fun lines(): List<String> {
        val now = LocalDateTime.now(); val v = ArrayList<String>()
        if (style != "analog") if (style == "words") v += words(now.toLocalTime()) else if (style == "stack") v += time(now.toLocalTime()).split(':') else v += time(now.toLocalTime())
        return v + facts()
    }
    private fun facts(): List<String> {
        val v = ArrayList<String>(); val now = LocalDateTime.now()
        if (P.b("glance_greet")) { val g = when (now.hour) { in 5..11 -> "Good morning"; in 12..17 -> "Good afternoon"; in 18..22 -> "Good evening"; else -> "Good night" }; val n = P.s("glance_name"); v += if (n.isEmpty()) g else "$g, $n" }
        P.s("glance_until").trim().let { t -> if (t.isNotEmpty()) runCatching { val n = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), LocalDate.parse(t.take(10))); val w = t.drop(10).trim().ifEmpty { t.take(10) }; if (n >= 0) v += if (n == 0L) "$w is today" else "$w in ${count(n.toInt(), "day")}" } }
        if (P.b("drink")) v += Glass.line()
        if (P.b("glance_date")) v += now.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEMMMMd")))
        val s = ArrayList<String>()
        if (P.b("glance_battery")) context.getSystemService(BatteryManager::class.java).run { s += "${getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}%" + if (isCharging) " charging" else "" }
        if (P.b("glance_storage")) runCatching { s += size(StatFs(Environment.getDataDirectory().path).availableBytes) + " free" }
        if (P.b("glance_alarm")) context.getSystemService(AlarmManager::class.java).nextAlarmClock?.let { s += "Alarm " + DateFormat.getTimeFormat(context).format(it.triggerTime) }
        val z = P.s("glance_zone"); if (z.isNotEmpty()) runCatching { s += z.substringAfter('/').replace('_', ' ') + " " + time(LocalTime.now(ZoneId.of(z))) }
        if (s.isNotEmpty()) v += s.joinToString("  ·  ")
        return v
    }
    private val rows get() = when (style) { "stack", "words" -> 2; else -> 1 }
    private val clockH get() = if (style == "analog") big * 2.2f else rows * big * .98f
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (clockH + facts().size * context.dpf(23) + context.dpf(24)).toInt())
    override fun onDraw(c: Canvas) {
        val l = Pearl.look; val pad = context.dpf(22); val al = P.s("glance_align")
        val x = when (al) { "left" -> pad; "right" -> width - pad; else -> width / 2f }
        p.textAlign = when (al) { "left" -> Paint.Align.LEFT; "right" -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
        p.color = ink; p.style = Paint.Style.FILL; p.strokeCap = Paint.Cap.ROUND
        val now = LocalTime.now(); val y = context.dpf(6)
        if (style == "analog") {
            val r = big; val cx = when (al) { "left" -> pad + r; "right" -> width - pad - r; else -> x }; val cy = y + r
            fun hand(a: Float, len: Float, w: Float, col: Int) { val t = Math.toRadians(a.toDouble() - 90); p.color = col; p.strokeWidth = context.dpf(w); c.drawLine(cx, cy, cx + (cos(t) * r * len).toFloat(), cy + (sin(t) * r * len).toFloat(), p) }
            for (i in 0..11) { val t = Math.toRadians(i * 30.0); p.color = Pearl.alpha(ink, if (i % 3 == 0) .9f else .35f); c.drawCircle(cx + (cos(t) * r * .92).toFloat(), cy + (sin(t) * r * .92).toFloat(), context.dpf(if (i % 3 == 0) 2.4 else 1.5), p) }
            hand((now.hour % 12) * 30f + now.minute / 2f, .5f, 5f, ink); hand(now.minute * 6f, .76f, 3.5f, ink); if (P.b("glance_seconds")) hand(now.second * 6f, .8f, 1.5f, l.accent)
        } else {
            p.typeface = Typeface.create(l.font, if (style == "minimal") Typeface.NORMAL else Typeface.BOLD); p.letterSpacing = if (style == "words") -.02f else -.035f
            val txt = when (style) { "words" -> words(now); "stack" -> time(now).split(':').take(2); else -> listOf(time(now)) }
            if (style == "water") return water(c, time(now), x, y, al)
            p.textSize = if (style == "minimal") big * .62f else if (style == "words") big * .72f else big
            for ((i, t) in txt.withIndex()) { p.color = if (style == "stack" && i == 1) l.accent else ink; c.drawText(t, x, y + big * .82f + i * big * .92f, p) }
        }
        facts(c, x, y + clockH + context.dpf(20))
    }
    private val full by lazy { Pool(.5f) }; private val path = Path(); private val fill = Path()
    /** Digits of glass, as full of water as the battery is of power. */
    private fun water(c: Canvas, t: String, x: Float, y: Float, al: String) {
        val l = Pearl.look; p.textSize = big * 1.06f; val w = p.measureText(t); val left = when (al) { "left" -> x; "right" -> x - w; else -> x - w / 2 }; p.textAlign = Paint.Align.LEFT; val base = y + big * .86f; p.getTextPath(t, 0, t.length, left, base, path); val b = RectF().also { @Suppress("DEPRECATION") path.computeBounds(it, true) }
        full.level = .12f + .88f * context.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) / 100f; val live = full.step(); val deep = if (Color.luminance(ink) > .5f) Water.mix(l.accent, Color.WHITE, .35f) else Water.mix(l.accent, 0xFF1687D9.toInt(), .4f)
        p.color = Pearl.alpha(ink, .22f); c.drawPath(path, p); fill.rewind(); fill.moveTo(b.left, b.bottom + 9); for (i in 0..11) fill.lineTo(b.left + b.width() * i / 11, b.bottom - full.h[i] * b.height()); fill.lineTo(b.right, b.bottom + 9); fill.close(); fill.op(path, Path.Op.INTERSECT); p.shader = LinearGradient(0f, b.top, 0f, b.bottom, Water.mix(deep, Color.WHITE, .25f), deep, Shader.TileMode.CLAMP); c.drawPath(fill, p); p.shader = null
        p.style = Paint.Style.STROKE; p.strokeWidth = context.dpf(1.1); p.color = Pearl.alpha(Color.WHITE, .85f); c.drawPath(path, p); p.style = Paint.Style.FILL; p.textAlign = when (al) { "left" -> Paint.Align.LEFT; "right" -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }; facts(c, x, y + clockH + context.dpf(20)); if (live) postInvalidateOnAnimation()
    }
    private fun facts(c: Canvas, x: Float, from: Float) {
        val l = Pearl.look; var y = from; p.letterSpacing = 0f; p.typeface = l.font; p.textSize = context.dpf(16 * l.textScale); p.color = Pearl.alpha(ink, .86f)
        for (t in facts()) { c.drawText(t, x, y, p); y += context.dpf(23) }
    }
}
