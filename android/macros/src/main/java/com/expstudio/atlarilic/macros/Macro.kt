package com.expstudio.atlarilic.macros

import android.content.Context
import android.content.pm.LauncherApps
import android.os.Process
import android.view.KeyEvent
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject

/** One saved macro. Everything about it lives in one JSON object, so it can be shared as text. */
class Macro(val o: JSONObject) {
    val id: String get() = o.getString("id")
    var name: String get() = o.optString("name", "Macro"); set(v) { o.put("name", v) }
    /** The app it is made for, as package/activity. Empty means whatever is open. */
    var app: String get() = o.optString("app"); set(v) { o.put("app", v) }
    var back: Boolean get() = o.optBoolean("back"); set(v) { o.put("back", v) }
    var speed: Int get() = o.optInt("speed", 100); set(v) { o.put("speed", v.coerceIn(10, 2000)) }
    var loops: Int get() = o.optInt("loops", 1); set(v) { o.put("loops", v) }
    var gap: Long get() = o.optLong("gap", 500); set(v) { o.put("gap", v.coerceIn(0, 86_400_000)) }
    /** Minutes until it stops by itself. 0 means never. */
    var until: Int get() = o.optInt("until"); set(v) { o.put("until", v) }
    var steps: JSONArray get() = o.optJSONArray("steps") ?: JSONArray(); set(v) { o.put("steps", v) }
    val list: List<JSONObject> get() = steps.objects()
    fun about(c: Context) = listOf(app.takeIf { it.isNotEmpty() }?.let { Launch.name(c, it) } ?: "Any app", count(steps.length(), "step"), rounds(loops), if (back) "in the background" else "").filter { it.isNotEmpty() }.joinToString("  ·  ")
    companion object {
        fun rounds(n: Int) = when (n) { 0 -> "repeats until stopped"; 1 -> "once"; else -> "$n times" }
        fun every(ms: Long) = when { ms >= 3_600_000 && ms % 3_600_000 == 0L -> count((ms / 3_600_000).toInt(), "hour"); ms >= 60_000 && ms % 60_000 == 0L -> count((ms / 60_000).toInt(), "minute"); ms >= 1000 -> "%.1f".format(java.util.Locale.ROOT, ms / 1000.0).removeSuffix(".0") + " s"; else -> "$ms ms" }
        fun of(name: String, app: String, steps: List<JSONObject>, loops: Int = 1, gap: Long = 500, back: Boolean = false) = Macro(JSONObject().put("id", java.util.UUID.randomUUID().toString()).put("name", name).put("app", app).put("steps", JSONArray(steps)).put("loops", loops).put("gap", gap).put("back", back))
        /** Someone else's macro is only data. Unknown steps and odd numbers are refused here, before anything can run. */
        fun parse(t: String): Macro {
            val o = JSONObject(t); val s = o.getJSONArray("steps"); if (s.length() == 0 || s.length() > 5000) throw EngineError("It has no steps")
            for (x in s.objects()) when (x.getString("do")) { "tap" -> { x.getDouble("x"); x.getDouble("y") }; "swipe" -> { x.getDouble("x"); x.getDouble("y"); x.getDouble("x2"); x.getDouble("y2") }; "key" -> if (x.getInt("code") !in KEYS.values) throw EngineError("It presses a key that Macros does not allow"); "text" -> x.getString("text"); "wait" -> x.getLong("ms"); "touches" -> x.getJSONArray("events"); else -> throw EngineError("It has a step that Macros does not know") }
            return of(o.optString("name", "Macro").take(80), o.optString("app").takeIf { Regex("[\\w.]+/[\\w.$]+").matches(it) } ?: "", s.objects(), o.optInt("loops", 1).coerceIn(0, 100_000), o.optLong("gap", 500)).apply { speed = o.optInt("speed", 100); back = o.optBoolean("back") }
        }
        val KEYS = linkedMapOf("Space (jump)" to 62, "W (forward)" to 51, "A (left)" to 29, "S (back)" to 47, "D (right)" to 32, "E (use)" to 33, "F" to 34, "Q" to 45, "R" to 46, "1" to 8, "2" to 9, "3" to 10, "Enter" to 66, "Tab" to 61, "Escape" to 111, "Delete" to 67, "Shift" to 59, "Up" to 19, "Down" to 20, "Left" to 21, "Right" to 22, "Page down" to 93, "Page up" to 92, "Back" to KeyEvent.KEYCODE_BACK, "Play or pause" to 85, "Next track" to 87)
        fun tap(x: Double, y: Double, hold: Long = 40): JSONObject = JSONObject().put("do", "tap").put("x", x).put("y", y).put("hold", hold)
        fun swipe(x: Double, y: Double, x2: Double, y2: Double, time: Long = 300): JSONObject = JSONObject().put("do", "swipe").put("x", x).put("y", y).put("x2", x2).put("y2", y2).put("time", time)
        fun key(code: Int, hold: Long = 60): JSONObject = JSONObject().put("do", "key").put("code", code).put("hold", hold)
        fun rest(ms: Long): JSONObject = JSONObject().put("do", "wait").put("ms", ms)
        fun say(s: JSONObject): Pair<String, String> { fun at(x: String, y: String) = "%.0f%% across, %.0f%% down".format(s.getDouble(x) * 100, s.getDouble(y) * 100)
            return when (s.getString("do")) {
            "tap" -> (if (s.optLong("hold") > 400) "Hold" else "Tap") to at("x", "y") + if (s.optLong("hold") > 400) ", for ${every(s.getLong("hold"))}" else ""; "swipe" -> "Swipe" to at("x", "y") + " to " + at("x2", "y2"); "key" -> "Press " + (KEYS.entries.firstOrNull { it.value == s.getInt("code") }?.key ?: "a key") to if (s.optLong("hold") > 200) "Held for ${every(s.getLong("hold"))}" else ""
            "text" -> "Type" to s.getString("text"); "wait" -> "Wait" to every(s.getLong("ms")); "touches" -> { val e = s.getJSONArray("events"); "Recording" to "${every(if (e.length() == 0) 0 else e.getJSONArray(e.length() - 1).getLong(0))}, ${count((0 until e.length()).count { i -> e.getJSONArray(i).getInt(1).let { it == 0 || it == 100 } }, "touch", "touches")}" } else -> "?" to "" } }
    }
}
object Shelf {
    fun all(): List<Macro> = runCatching { JSONArray(P.data("macros") ?: "[]").objects().map(::Macro) }.getOrDefault(emptyList())
    fun put(m: Macro) { val l = all().toMutableList(); val i = l.indexOfFirst { it.id == m.id }; if (i >= 0) l[i] = m else l.add(0, m); save(l) }
    fun drop(m: Macro) = save(all().filter { it.id != m.id })
    private fun save(l: List<Macro>) = P.save("macros", JSONArray(l.map { it.o }).toString())
}
/** Macros that come with the phone. */
class Ready(val name: String, val about: String, val icon: Int, val spot: String? = null, val make: (Context) -> Macro)
object Presets {
    private const val ROBLOX = "com.roblox.client"
    private fun roblox(c: Context) = Launch.of(c, ROBLOX) ?: ""
    val all = listOf(
        Ready("Roblox auto jump", "Jumps every few minutes, so Roblox does not think you left", R.drawable.ic_play) { Macro.of("Roblox auto jump", roblox(it), listOf(Macro.key(62, 90)), 0, 300_000) },
        Ready("Roblox auto jump, in the background", "The game moves to a hidden screen and keeps jumping while you use the phone", R.drawable.ic_window) { Macro.of("Roblox auto jump, background", roblox(it), listOf(Macro.key(62, 90)), 0, 300_000, true) },
        Ready("Roblox walk and jump", "A step forward, a step back, and a jump", R.drawable.ic_refresh) { Macro.of("Roblox walk and jump", roblox(it), listOf(Macro.key(51, 700), Macro.rest(200), Macro.key(47, 700), Macro.rest(200), Macro.key(62, 90)), 0, 120_000) },
        Ready("Roblox jump button", "Taps the jump button on the screen. Use it if the key does nothing", R.drawable.ic_app, "Tap the jump button") { Macro.of("Roblox jump button", roblox(it), listOf(Macro.tap(.9, .8, 90)), 0, 300_000) },
        Ready("Auto clicker", "Taps one spot, as fast as you like", R.drawable.ic_plus, "Tap the spot to click") { Macro.of("Auto clicker", "", listOf(Macro.tap(.5, .5, 20)), 0, 100) },
        Ready("Hold a spot", "Keeps a finger down in one place", R.drawable.ic_lock, "Tap the spot to hold") { Macro.of("Hold a spot", "", listOf(Macro.tap(.5, .5, 30_000)), 0, 50) },
        Ready("Double tap", "Two quick taps, again and again", R.drawable.ic_copy, "Tap the spot") { Macro.of("Double tap", "", listOf(Macro.tap(.5, .5, 30), Macro.rest(90), Macro.tap(.5, .5, 30)), 0, 1000) },
        Ready("Next video", "Swipes up every 15 seconds", R.drawable.ic_video) { Macro.of("Next video", "", listOf(Macro.swipe(.5, .75, .5, .25, 220)), 0, 15_000) },
        Ready("Slow reader", "Scrolls a page gently while you read", R.drawable.ic_file) { Macro.of("Slow reader", "", listOf(Macro.swipe(.5, .7, .5, .55, 1400)), 0, 2500) },
        Ready("Refresh", "Pulls the page down every 30 seconds", R.drawable.ic_download) { Macro.of("Refresh", "", listOf(Macro.swipe(.5, .3, .5, .75, 350)), 0, 30_000) },
        Ready("Stay awake", "Presses Shift every minute, which does nothing but keeps apps from going idle", R.drawable.ic_sun) { Macro.of("Stay awake", "", listOf(Macro.key(59, 30)), 0, 60_000) },
    )
}
object Launch {
    private fun list(c: Context) = c.getSystemService(LauncherApps::class.java).getActivityList(null, Process.myUserHandle())
    fun all(c: Context): List<Pair<String, String>> = list(c).filter { it.applicationInfo.packageName != c.packageName }.map { it.componentName.flattenToString() to it.label.toString() }.sortedBy { it.second.lowercase() }
    fun of(c: Context, pkg: String): String? = list(c).firstOrNull { it.applicationInfo.packageName == pkg }?.componentName?.flattenToString()
    fun name(c: Context, app: String): String { val p = app.substringBefore('/'); return runCatching { c.packageManager.run { getApplicationInfo(p, 0).loadLabel(this).toString() } }.getOrDefault("An app that is not installed") }
}
