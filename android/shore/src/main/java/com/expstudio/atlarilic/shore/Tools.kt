package com.expstudio.atlarilic.shore

import android.app.*
import android.content.*
import android.graphics.*
import android.hardware.*
import android.os.Build
import android.view.*
import com.expstudio.atlarilic.kit.*
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.tan

/** Two small tools made of water: a timer that runs dry and a spirit level. */
class Tools : Screen() {
    private val page get() = intent.getStringExtra("tool") ?: "timer"
    override fun home() = if (page == "level") Page("Level", { column(Bubble(this)) }) else Page("Timer") { timer(this) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); stack.clear(); stack.add(home()); render() }
    private fun timer(c: Col) = with(c) {
        if (Count.on) {
            val r = ring(Count.left(), "left", Count.part()); r.layoutParams.height = dp(300)
            val t = object : Runnable { override fun run() { if (!r.isAttachedToWindow && r.parent == null) return; if (!Count.on) return refresh(); r.set(Count.left(), "left", Count.part()); r.postDelayed(this, 1000) } }; r.postDelayed(t, 1000)
            button("Stop", false, R.drawable.ic_stop) { Count.stop(context); refresh() }; button("One minute more", icon = R.drawable.ic_plus) { Count.start(context, Count.end - System.currentTimeMillis() + 60_000, Count.full + 60_000); refresh() }
        } else {
            var m = P.data("timer_last")?.toIntOrNull() ?: 5; val r = ring("$m min", "a full glass", m / 60f); r.layoutParams.height = dp(300)
            slider("Minutes", m, 1..60) { m = it; r.set("$m min", "", m / 60f) }
            button("Start", icon = R.drawable.ic_play) { P.save("timer_last", "$m"); Count.start(context, m * 60_000L, m * 60_000L); refresh() }
            text("The water runs out while the time does. The phone rings at the end, also when it is locked.")
        }
    }
    companion object { fun open(c: Context, tool: String) = c.startActivity(Intent(c, Tools::class.java).putExtra("tool", tool).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
/** The one timer that runs. */
object Count {
    val end get() = P.data("timer_end")?.toLongOrNull() ?: 0L; val full get() = (P.data("timer_full")?.toLongOrNull() ?: 1L).coerceAtLeast(1); val on get() = end > System.currentTimeMillis()
    fun part() = ((end - System.currentTimeMillis()) / full.toFloat()).coerceIn(0f, 1f)
    fun left(): String { val s = ((end - System.currentTimeMillis() + 500) / 1000).coerceAtLeast(0); return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
    private fun ring(c: Context) = PendingIntent.getBroadcast(c, 61, Intent(c, Tap::class.java).setAction("timer"), PendingIntent.FLAG_IMMUTABLE)
    fun start(c: Context, ms: Long, all: Long) {
        val at = System.currentTimeMillis() + ms; P.save("timer_end", "$at"); P.save("timer_full", "$all"); val a = c.getSystemService(AlarmManager::class.java)
        runCatching { a.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, ring(c)) }.onFailure { a.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, ring(c)) }
    }
    fun stop(c: Context) { P.save("timer_end", null); c.getSystemService(AlarmManager::class.java).cancel(ring(c)) }
    fun done(c: Context) {
        P.save("timer_end", null); val m = c.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("timer", "Timer", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true); vibrationPattern = longArrayOf(0, 500, 250, 500, 250, 800); setSound(android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM), android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build()) })
        m.notify(61, Notification.Builder(c, "timer").setSmallIcon(R.drawable.ic_drop).setContentTitle("The time is up").setContentText("The glass is empty").setAutoCancel(true).setCategory(Notification.CATEGORY_ALARM).setTimeoutAfter(60_000).setContentIntent(PendingIntent.getActivity(c, 61, Intent(c, Tools::class.java), PendingIntent.FLAG_IMMUTABLE)).build())
    }
}
/** Glasses of water, counted for today. */
object Glass {
    private val today get() = LocalDate.now().toString()
    val n: Int get() = P.data("glass")?.split(' ')?.let { if (it[0] == today) it[1].toIntOrNull() else null } ?: 0
    fun line() = "$n of ${P.i("drink_goal")} glasses of water"
    fun more(c: Context): String { P.save("glass", "$today ${n + 1}"); c.getSystemService(NotificationManager::class.java).cancel(62); Home.shown?.window?.decorView?.let { it.post { Home.shown?.build() } }; return if (n == P.i("drink_goal")) "${line()}. That is the goal, well done!" else line() }
    private fun ask(c: Context) = PendingIntent.getBroadcast(c, 62, Intent(c, Tap::class.java).setAction("drink"), PendingIntent.FLAG_IMMUTABLE)
    /** Asks every hour and a half, as long as the switch is on. */
    fun plan(c: Context) { val a = c.getSystemService(AlarmManager::class.java); a.cancel(ask(c)); if (P.b("drink")) a.setInexactRepeating(AlarmManager.RTC, System.currentTimeMillis() + 90 * 60_000L, 90 * 60_000L, ask(c)) }
    fun remind(c: Context) {
        if (!P.b("drink") || LocalTime.now().hour !in 8..21 || n >= P.i("drink_goal")) return; val m = c.getSystemService(NotificationManager::class.java); m.createNotificationChannel(NotificationChannel("drink", "Drink water", NotificationManager.IMPORTANCE_DEFAULT))
        m.notify(62, Notification.Builder(c, "drink").setSmallIcon(R.drawable.ic_drop).setContentTitle("Time for a glass of water").setContentText(line()).setAutoCancel(true).addAction(Notification.Action.Builder(null, "I drank one", PendingIntent.getBroadcast(c, 63, Intent(c, Tap::class.java).setAction("glass"), PendingIntent.FLAG_IMMUTABLE)).build()).build())
    }
}

/** A bowl whose water stays level, whatever the phone does. */
class Bubble(c: Context) : View(c), SensorEventListener {
    private val d = resources.displayMetrics.density; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val r = RectF(); private val h = FloatArray(12); private val turn = Pull(0f, 130f, 9f); private var flat = 0f; private var lies = false; private var even = false
    private val m = c.getSystemService(SensorManager::class.java)
    override fun onAttachedToWindow() { super.onAttachedToWindow(); m.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { m.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) } }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); m.unregisterListener(this) }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onSensorChanged(e: SensorEvent) { val (x, y, z) = e.values; val g = kotlin.math.sqrt(x * x + y * y + z * z).coerceAtLeast(.1f); lies = abs(z) / g > .9f; flat = Math.toDegrees(kotlin.math.acos((abs(z) / g).coerceAtMost(1f).toDouble())).toFloat(); turn.to = if (lies) (-x / g * 57.3f).coerceIn(-40f, 40f) else Math.toDegrees(atan2(-x.toDouble(), abs(y).toDouble())).toFloat(); invalidate() }
    override fun onDraw(c: Canvas) {
        val l = Pearl.look; val k = minOf(width, height) * .42f; val cx = width / 2f; val cy = height * .46f; r.set(cx - k, cy - k, cx + k, cy + k); val live = turn.step(8f)
        val s = tan(Math.toRadians(turn.at.toDouble().coerceIn(-75.0, 75.0))).toFloat(); for (i in 0 until 12) h[i] = (.5f + s * (i / 11f - .5f)).coerceIn(-.2f, 1.2f)
        val off = if (lies) flat else abs(turn.to); val ok = off < .6f; if (ok && !even) Pearl.tick(this, true); even = ok
        Water.draw(c, r, d, k, l.surface, 0, h, if (ok) l.good else Water.mix(l.accent, 0xFF2BA4F0.toInt(), .4f))
        p.color = Pearl.alpha(l.ink, .35f); p.strokeWidth = 1.5f * d; c.drawLine(r.left + 20 * d, cy, r.left + 50 * d, cy, p); c.drawLine(r.right - 50 * d, cy, r.right - 20 * d, cy, p)
        p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.create(l.font, Typeface.BOLD); p.color = l.ink; p.textSize = 54 * d; c.drawText("%.1f°".format(off), cx, cy - k * .32f, p); p.typeface = l.font; p.textSize = 16 * d; p.color = l.muted; c.drawText(if (ok) "Level" else if (lies) "Lying flat: how far it leans" else "Lean it until the water is even", cx, r.bottom + 40 * d, p); contentDescription = "${(off * 10).roundToInt() / 10f} degrees"
        if (live) postInvalidateOnAnimation()
    }
}
