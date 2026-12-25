package com.expstudio.atlarilic.porthole

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.hypot

/** Lies over the picture: turns fingers into a mouse, and holds the buttons, which can be moved and resized. */
class Pad(c: Context, private val s: () -> Session?, private val keyboard: () -> Unit) : View(c) {
    class Button(val key: String, var x: Float, var y: Float, var size: Float) { var name = ""; var finger = -1; var held: List<String> = emptyList(); var dx = 0f; var dy = 0f; val stick get() = key == "wasd" || key == "arrows" }
    var buttons: List<Button> = emptyList(); private set
    /** Where the picture lies in this view. */
    val at = RectF(); var touch = "direct"
    var editing = false; set(v) { field = v; if (!v) picked = null; release(); invalidate() }
    var picked: Button? = null; set(v) { field = v; invalidate(); changed() }
    var changed: () -> Unit = {}
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val slop = ViewConfiguration.get(c).scaledTouchSlop

    fun load(a: JSONArray) { val l = Native.arr("porthole.tidy", "pad" to a).objects().map { Button(it.getString("key"), it.getDouble("x").toFloat(), it.getDouble("y").toFloat(), it.getDouble("size").toFloat()) }; val n = Native.arr("porthole.names", "keys" to l.map { it.key }).strings(); l.forEachIndexed { i, b -> b.name = n[i] }; release(); buttons = l; picked = null; invalidate() }
    fun save() = JSONArray(buttons.map { JSONObject().put("key", it.key).put("x", it.x.toDouble()).put("y", it.y.toDouble()).put("size", it.size.toDouble()) })
    fun add(key: String) { val b = Button(key, .5f, .4f, if (key == "wasd" || key == "arrows") 150f else 60f); b.name = Native.arr("porthole.names", "keys" to listOf(key)).getString(0); buttons = buttons + b; picked = b }
    fun remove(b: Button) { buttons = buttons - b; picked = null }
    fun grow(b: Button, by: Float) { b.size = if (b.stick) (b.size * by).coerceIn(90f, 260f) else (b.size * by).coerceIn(32f, 160f); invalidate() }

    /** A button never leaves the glass, whatever the size of the phone. */
    private fun place(b: Button): Triple<Float, Float, Float> { val r = context.dpf(b.size) / 2; return Triple((b.x * width).coerceIn(minOf(r, width / 2f), maxOf(width - r, width / 2f)), (b.y * height).coerceIn(minOf(r, height / 2f), maxOf(height - r, height / 2f)), r) }
    private fun hit(x: Float, y: Float) = buttons.lastOrNull { b -> val (bx, by, r) = place(b); hypot(x - bx, y - by) <= r * 1.1f }

    override fun onDraw(c: Canvas) {
        val solid = P.i("see") / 100f; val l = Pearl.look
        for (b in buttons) {
            val (x, y, r) = place(b); val on = b.finger >= 0 || b === picked; p.style = Paint.Style.FILL; p.color = if (on) Pearl.alpha(l.accent, maxOf(solid, .6f)) else Pearl.alpha(0xff20262e.toInt(), solid * .7f); c.drawCircle(x, y, r, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = context.dpf(if (editing) 2 else 1); p.color = Pearl.alpha(0xffffffff.toInt(), solid); c.drawCircle(x, y, r - p.strokeWidth, p); p.style = Paint.Style.FILL; p.color = Pearl.alpha(0xffffffff.toInt(), minOf(1f, solid + .3f)); p.textAlign = Paint.Align.CENTER; p.typeface = android.graphics.Typeface.DEFAULT_BOLD
            if (b.stick) { p.textSize = r * .24f; val n = if (b.key == "wasd") listOf("W", "S", "A", "D") else listOf("↑", "↓", "←", "→"); val o = p.textSize * .35f; c.drawText(n[0], x, y - r * .72f + o, p); c.drawText(n[1], x, y + r * .72f + o, p); c.drawText(n[2], x - r * .72f, y + o, p); c.drawText(n[3], x + r * .72f, y + o, p); val k = maxOf(1f, hypot(b.dx, b.dy)); c.drawCircle(x + b.dx / k * r * .5f, y + b.dy / k * r * .5f, r * .34f, p) }
            else { p.textSize = r * .72f; val w = p.measureText(b.name); if (w > r * 1.5f) p.textSize *= r * 1.5f / w; c.drawText(b.name, x, y - (p.ascent() + p.descent()) / 2, p) }
        }
    }

    // --- The mouse ---
    private var mx = 0f; private var my = 0f; private var mask = 0
    /** The finger on the glass, where it began, and what it turned into. */
    private var glass = -1; private var second = -1; private var x0 = 0f; private var y0 = 0f; private var lx = 0f; private var ly = 0f; private var t0 = 0L; private var moved = false; private var drag = false; private var turned = 0f; private var wheeled = false; private var tapped = 0L; private var held = false
    private fun sx(x: Float) = (x - at.left) / at.width() * (s()?.w ?: 1); private fun sy(y: Float) = (y - at.top) / at.height() * (s()?.h ?: 1)
    private fun send() { s()?.point(mx.toInt(), my.toInt(), mask) }
    private fun press(b: Int, down: Boolean) { mask = if (down) mask or b else mask and b.inv(); send() }
    private fun click(b: Int) { press(b, true); postDelayed({ press(b, false) }, 40) }
    private val long = Runnable { if (glass >= 0 && !moved && !drag) { held = true; feel(true); click(4) } }
    private fun feel(strong: Boolean = false) { if (P.b("buzz")) performHapticFeedback(if (strong) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.VIRTUAL_KEY) }

    private fun act(b: Button, down: Boolean) { when (b.key) {
        "mouse_left" -> press(1, down); "mouse_middle" -> press(2, down); "mouse_right" -> press(4, down); "wheel_up" -> { if (down) click(8) }; "wheel_down" -> { if (down) click(16) }; "keyboard" -> { if (down) keyboard() }; else -> s()?.key(b.key, down)
    } }
    private fun steer(b: Button, x: Float, y: Float) { val (bx, by, r) = place(b); b.dx = (x - bx) / r; b.dy = (y - by) / r; hold(b, Native.arr("porthole.stick", "kind" to b.key, "x" to b.dx, "y" to b.dy).strings()); invalidate() }
    private fun hold(b: Button, n: List<String>) { for (k in b.held - n.toSet()) s()?.key(k, false); for (k in n - b.held.toSet()) { s()?.key(k, true); feel() }; b.held = n }
    private fun let(b: Button) { b.finger = -1; if (b.stick) { hold(b, emptyList()); b.dx = 0f; b.dy = 0f } else act(b, false); invalidate() }
    /** Lets go of everything, so no key stays stuck. */
    fun release() { removeCallbacks(long); buttons.filter { it.finger >= 0 }.forEach(::let); glass = -1; second = -1; drag = false; if (mask != 0) { mask = 0; send() } }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (editing) return arrange(e); if (e.isFromSource(InputDevice.SOURCE_MOUSE)) { mouse(e); return true }
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> { val b = hit(e.getX(i), e.getY(i)); if (b != null && b.finger < 0) { b.finger = e.getPointerId(i); if (b.stick) steer(b, e.getX(i), e.getY(i)) else { feel(); act(b, true) }; invalidate() } else if (glass < 0) begin(e.getPointerId(i), e.getX(i), e.getY(i), e.eventTime) else if (second < 0 && !drag) { second = e.getPointerId(i); removeCallbacks(long); turned = e.getY(e.findPointerIndex(glass)); wheeled = false } }
            MotionEvent.ACTION_MOVE -> for (n in 0 until e.pointerCount) { val f = e.getPointerId(n); if (f == glass) slide(e.getX(n), e.getY(n)) else buttons.find { it.finger == f && it.stick }?.let { steer(it, e.getX(n), e.getY(n)) } }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> { val f = e.getPointerId(i); buttons.find { it.finger == f }?.let(::let) ?: when (f) { second -> { if (!wheeled && !moved) { click(4); feel() }; second = -2 }; glass -> finish(e.eventTime); else -> {} } }
            MotionEvent.ACTION_CANCEL -> release()
        }
        return true
    }
    private fun begin(f: Int, x: Float, y: Float, t: Long) {
        glass = f; second = -1; x0 = x; y0 = y; lx = x; ly = y; t0 = t; moved = false; held = false; drag = false
        if (touch == "direct") { mx = sx(x); my = sy(y); send(); postDelayed(long, ViewConfiguration.getLongPressTimeout().toLong()) } else if (t - tapped < 260) { drag = true; press(1, true) } else postDelayed(long, ViewConfiguration.getLongPressTimeout().toLong())
    }
    private fun slide(x: Float, y: Float) {
        if (second >= 0) { val step = context.dpf(P.i("wheel")); while (abs(y - turned) >= step) { val up = y > turned; turned += if (up) step else -step; wheeled = true; press(if (up) 8 else 16, true); press(if (up) 8 else 16, false) }; lx = x; ly = y; return }
        if (!moved && hypot(x - x0, y - y0) > slop) { moved = true; removeCallbacks(long); if (touch == "direct" && !held && second == -1) { drag = true; press(1, true) } }
        if (touch == "direct") { if (moved) { mx = sx(x); my = sy(y); send() } } else if (moved || drag) { val k = P.i("speed") / 100f * (s()?.w ?: 1) / at.width().coerceAtLeast(1f); mx = (mx + (x - lx) * k).coerceIn(0f, (s()?.w ?: 1) - 1f); my = (my + (y - ly) * k).coerceIn(0f, (s()?.h ?: 1) - 1f); send() }
        lx = x; ly = y
    }
    private fun finish(t: Long) { removeCallbacks(long); glass = -1; if (drag) { drag = false; press(1, false) } else if (!moved && !held && second == -1) { click(1); tapped = t }; second = -1 }

    /** A real mouse points by itself. */
    private fun mouse(e: MotionEvent) { mx = sx(e.x); my = sy(e.y); val b = e.buttonState; mask = (if (b and MotionEvent.BUTTON_PRIMARY != 0) 1 else 0) or (if (b and MotionEvent.BUTTON_TERTIARY != 0) 2 else 0) or (if (b and MotionEvent.BUTTON_SECONDARY != 0) 4 else 0); if (e.actionMasked == MotionEvent.ACTION_UP) mask = 0; send() }
    override fun onGenericMotionEvent(e: MotionEvent): Boolean { if (editing || !e.isFromSource(InputDevice.SOURCE_MOUSE)) return super.onGenericMotionEvent(e); if (e.actionMasked == MotionEvent.ACTION_SCROLL) { val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL); if (v != 0f) { val b = if (v > 0) 8 else 16; press(b, true); press(b, false) } } else mouse(e); return true }

    // --- Arranging ---
    private var ox = 0f; private var oy = 0f
    private fun arrange(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { val b = hit(e.x, e.y); picked = b; if (b != null) { val (x, y, _) = place(b); ox = e.x - x; oy = e.y - y; feel() } }
            MotionEvent.ACTION_MOVE -> picked?.let { b -> b.x = ((e.x - ox) / width).coerceIn(0f, 1f); b.y = ((e.y - oy) / height).coerceIn(0f, 1f); invalidate() }
        }
        return true
    }
}
