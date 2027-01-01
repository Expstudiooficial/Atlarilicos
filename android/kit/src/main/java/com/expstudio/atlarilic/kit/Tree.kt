package com.expstudio.atlarilic.kit

import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import org.json.JSONArray
import org.json.JSONObject

/** Reads what Android says is on the screen, for Atla only and only while it works. What stands in a password field is never read. */
object Tree {
    private const val MOST = 900
    /** The window in front, and what lies over it. Our own floating drop and the keyboard are left out. */
    fun read(windows: List<AccessibilityWindowInfo>, active: AccessibilityNodeInfo?, w: Int, h: Int, me: String): JSONObject {
        val out = JSONArray(); var pkg = ""; var title = ""; val b = Rect()
        for (x in windows) {
            if (x.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD || x.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue
            x.getBoundsInScreen(b); val r = x.root ?: continue; val p = r.packageName?.toString() ?: ""
            if (x.type == AccessibilityWindowInfo.TYPE_SYSTEM && (p == me || b.height() < h * 2 / 5)) continue
            if (pkg.isEmpty()) { pkg = p; title = x.title?.toString() ?: "" }
            walk(r, -1, out, w, h)
            if (x.isActive || x.isFocused || x.type == AccessibilityWindowInfo.TYPE_APPLICATION && b.width() >= w * 9 / 10 && b.height() >= h * 3 / 4) break
        }
        if (pkg.isEmpty() && active != null) { pkg = active.packageName?.toString() ?: ""; walk(active, -1, out, w, h) }
        return JSONObject().put("pkg", pkg).put("app", title).put("w", w).put("h", h).put("nodes", out)
    }
    private fun walk(n: AccessibilityNodeInfo, up: Int, out: JSONArray, w: Int, h: Int) {
        if (out.length() >= MOST || !n.isVisibleToUser) return
        val b = Rect(); n.getBoundsInScreen(b); val secret = n.isPassword
        var f = 0; if (n.isClickable || n.isLongClickable) f = f or 1; if (n.isEditable) f = f or 2; if (secret) f = f or 6; if (n.isScrollable) f = f or 8; @Suppress("DEPRECATION") if (n.isChecked) f = f or 16; if (n.isCheckable) f = f or 32; if (n.isFocused) f = f or 64; if (!n.isEnabled) f = f or 128
        val hint = if (Build.VERSION.SDK_INT >= 26) n.hintText?.toString() ?: "" else ""
        val t = if (secret) "" else n.text?.toString().orEmpty().ifEmpty { hint }.take(240); val d = (if (secret) hint else n.contentDescription?.toString().orEmpty()).take(160)
        var me = up
        if (t.isNotEmpty() || d.isNotEmpty() || f and 43 != 0) { me = out.length(); val o = JSONObject().put("f", f).put("up", up).put("b", JSONArray().put(b.left).put(b.top).put(b.right).put(b.bottom)); if (t.isNotEmpty()) o.put("t", t); if (d.isNotEmpty()) o.put("d", d); n.viewIdResourceName?.let { o.put("i", it.takeLast(60)) }; out.put(o) }
        for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, me, out, w, h) }
    }
    /** Puts text into the field at this place, or into the one with the cursor. False when the app does not let it. */
    fun type(root: AccessibilityNodeInfo?, x: Int, y: Int, text: String, add: Boolean): Boolean {
        val n = (if (x >= 0) field(root ?: return false, x, y) else root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)) ?: return false
        if (n.isPassword || !n.isEditable) return false
        val old = if (add && !(Build.VERSION.SDK_INT >= 26 && n.isShowingHintText)) n.text?.toString() ?: "" else ""
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, old + text) })
    }
    fun enter(root: AccessibilityNodeInfo?): Boolean = Build.VERSION.SDK_INT >= 30 && root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) == true
    private fun field(n: AccessibilityNodeInfo, x: Int, y: Int): AccessibilityNodeInfo? {
        if (!n.isVisibleToUser) return null; for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let { c -> field(c, x, y)?.let { return it } }
        val b = Rect(); n.getBoundsInScreen(b); return if (n.isEditable && b.contains(x, y)) n else null
    }
}
