package com.expstudio.atlarilic.shore

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.*
import android.graphics.*
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.wifi.WifiManager
import android.os.*
import android.provider.Settings
import android.view.*
import android.widget.*
import com.expstudio.atlarilic.kit.*
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

/** The switches of the phone, for the water panel and for gestures. */
object Quick {
    class T(val key: String, val icon: Int, val on: (Context) -> Boolean?)
    // Newer Androids stop an app that reads some of these without being part of the system. Then the value is the usual one.
    private fun sys(c: Context, k: String, d: Int = 0) = runCatching { Settings.System.getInt(c.contentResolver, k, d) }.getOrDefault(d)
    private fun sec(c: Context, k: String) = runCatching { Settings.Secure.getInt(c.contentResolver, k, 0) }.getOrDefault(0) == 1
    private fun glo(c: Context, k: String, other: () -> Int = { 0 }) = runCatching { Settings.Global.getInt(c.contentResolver, k, 0) }.getOrElse { runCatching(other).getOrDefault(0) }
    private const val WARM = "night_display_activated"; private const val DIM = "reduce_bright_colors_activated"; private const val GREY = "accessibility_display_daltonizer_enabled"
    /** In the order the panel shows them. A tile without a state only does something. */
    val all = listOf(
        T("a_atla", R.drawable.ic_chat) { null },
        T("a_wifi", R.drawable.ic_wifi) { c -> c.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled },
        T("a_data", R.drawable.ic_data) { c -> glo(c, "mobile_data") { if (c.getSystemService(android.telephony.TelephonyManager::class.java).isDataEnabled) 1 else 0 } == 1 }, T("a_bt", R.drawable.ic_bluetooth) { glo(it, "bluetooth_on") == 1 }, T("a_plane", R.drawable.ic_plane) { glo(it, "airplane_mode_on") == 1 },
        T("a_flash", R.drawable.ic_flash) { torch }, T("a_dnd", R.drawable.ic_block) { c -> glo(c, "zen_mode") { if (c.getSystemService(android.app.NotificationManager::class.java).currentInterruptionFilter > 1) 1 else 0 } != 0 }, T("a_silent", R.drawable.ic_vibrate) { it.getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_NORMAL }, T("a_turn", R.drawable.ic_repeat) { sys(it, "accelerometer_rotation") == 1 },
        T("a_dark", R.drawable.ic_moon) { Pearl.look.dark }, T("a_warm", R.drawable.ic_sun) { sec(it, WARM) || Allow.has("warm") }, T("a_dim", R.drawable.ic_dim) { sec(it, DIM) || Allow.has("dim") }, T("a_grey", R.drawable.ic_mask) { sec(it, GREY) },
        T("a_saver", R.drawable.ic_battery) { it.getSystemService(PowerManager::class.java).isPowerSaveMode }, T("a_keep", R.drawable.ic_eye) { Hands.now?.awake == true }, T("a_sleep", R.drawable.ic_speaker) { Rest.on }, T("a_timer", R.drawable.ic_clock) { Count.on },
        T("a_level", R.drawable.ic_level) { null }, T("a_glass", R.drawable.ic_drop) { null }, T("a_screenshot", R.drawable.ic_image) { null }, T("a_lock", R.drawable.ic_lock) { null }, T("a_power", R.drawable.ic_power) { null }, T("a_helm", R.drawable.ic_sliders) { null })
    /** What the user wants to see. */
    fun chosen(): List<T> { val s = P.data("flow_tiles")?.split(',') ?: return all; return all.filter { it.key in s } }
    fun name(k: String) = when (k) { "a_atla" -> "Atla"; "a_wifi" -> "Wi-Fi"; "a_data" -> "Mobile data"; "a_bt" -> "Bluetooth"; "a_plane" -> "Airplane"; "a_flash" -> "Flashlight"; "a_dnd" -> "Quiet"; "a_silent" -> "Vibrate"; "a_turn" -> "Turning"; "a_dark" -> "Dark"; "a_warm" -> "Warm light"; "a_dim" -> "Extra dim"; "a_grey" -> "Grey"; "a_saver" -> "Save power"; "a_keep" -> "Stay awake"; "a_sleep" -> "Sleep"; "a_timer" -> "Timer"; "a_level" -> "Level"; "a_glass" -> "Drink"; "a_screenshot" -> "Picture"; "a_lock" -> "Lock"; "a_power" -> "Power"; else -> "Control" }

    var torch = false; private set
    private var lens: String? = null; private var heard = false
    private fun lamp(c: Context): String? { val m = c.getSystemService(CameraManager::class.java)
        if (!heard) { heard = true; lens = runCatching { m.cameraIdList.firstOrNull { m.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } }.getOrNull(); m.registerTorchCallback(object : CameraManager.TorchCallback() { override fun onTorchModeChanged(id: String, on: Boolean) { if (id == lens) torch = on } }, Native.ui) }
        return lens }
    /** How many steps of brightness the flashlight has. One means it is only on or off. */
    fun steps(c: Context): Int = if (Build.VERSION.SDK_INT < 33) 1 else lamp(c)?.let { runCatching { c.getSystemService(CameraManager::class.java).getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) }.getOrNull() } ?: 1
    fun beam(c: Context, part: Float) { val id = lamp(c) ?: return; val m = c.getSystemService(CameraManager::class.java); runCatching { if (part < .03f) m.setTorchMode(id, false) else if (Build.VERSION.SDK_INT >= 33 && steps(c) > 1) m.turnOnTorchWithStrengthLevel(id, (part * steps(c)).toInt().coerceIn(1, steps(c))) else m.setTorchMode(id, true) } }

    private fun say(c: Context, t: String) = Native.ui.post { Toast.makeText(c, t, Toast.LENGTH_LONG).show() }
    private fun put(c: Context, space: String, k: String, v: Int) = thread { runCatching { if (space == "secure") Settings.Secure.putInt(c.contentResolver, k, v) else error("") }.recoverCatching { Phone.put(c, space, k, "$v") }.onFailure { say(c, it.message ?: "Android did not allow that") } }
    /** Radios belong to Android. Crew may switch them on Atlarilic OS, elsewhere Android's own page opens. */
    private fun radio(c: Context, what: String, on: Boolean, page: String) = thread { runCatching { Grip.ask("radio", "what" to what, "on" to on) }.onFailure { Native.ui.post { runCatching { c.startActivity(Intent(page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } } }
    /** Does what the tile says. True when this was something for here. */
    fun tap(c: Context, k: String): Boolean {
        val t = all.firstOrNull { it.key == k } ?: return false; val to = t.on(c) != true
        when (k) {
            "a_wifi" -> if (Build.VERSION.SDK_INT >= 29 || !runCatching { @Suppress("DEPRECATION") c.applicationContext.getSystemService(WifiManager::class.java).setWifiEnabled(to) }.getOrDefault(false)) radio(c, "wifi", to, if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS)
            "a_data" -> radio(c, "data", to, Settings.ACTION_DATA_ROAMING_SETTINGS); "a_bt" -> if (Build.VERSION.SDK_INT >= 31 || !runCatching { @Suppress("DEPRECATION", "MissingPermission") c.getSystemService(android.bluetooth.BluetoothManager::class.java).adapter.run { if (to) enable() else disable() } }.getOrDefault(false)) radio(c, "bluetooth", to, Settings.ACTION_BLUETOOTH_SETTINGS); "a_plane" -> radio(c, "plane", to, Settings.ACTION_AIRPLANE_MODE_SETTINGS)
            "a_atla" -> Act.atla(c)
            "a_dnd" -> if (!Allow.ours(c)) { if (!Allow.quiet(c)) Allow.askQuiet(c) else c.getSystemService(android.app.NotificationManager::class.java).setInterruptionFilter(if (to) 2 else 1) } else radio(c, "quiet", to, Settings.ACTION_SOUND_SETTINGS); "a_saver" -> radio(c, "saver", to, Settings.ACTION_BATTERY_SAVER_SETTINGS)
            "a_flash" -> { val id = lamp(c); if (id == null) say(c, "This phone has no flashlight") else runCatching { c.getSystemService(CameraManager::class.java).setTorchMode(id, to); torch = to }.onFailure { say(c, "The flashlight is not available") } }
            "a_silent" -> runCatching { c.getSystemService(AudioManager::class.java).ringerMode = if (to) AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL }.onFailure { Allow.askQuiet(c) }
            "a_turn" -> put(c, "system", "accelerometer_rotation", if (to) 1 else 0)
            "a_dark" -> { P.set("theme", if (to) "dark" else "light"); Home.shown?.restyle() ?: run { Theme.apply(c); c.contentResolver.notifyChange(Pearl.THEME, null) } }
            "a_warm" -> if (Allow.glass(c)) Allow.turn(c, "warm", to) else put(c, "secure", WARM, if (to) 1 else 0); "a_dim" -> if (Allow.glass(c)) Allow.turn(c, "dim", to) else put(c, "secure", DIM, if (to) 1 else 0)
            "a_grey" -> if (Allow.glass(c)) { say(c, "Here it is under colour correction"); Allow.go(c, Settings.ACTION_ACCESSIBILITY_SETTINGS) } else { put(c, "secure", "accessibility_display_daltonizer", if (to) 0 else -1); put(c, "secure", GREY, if (to) 1 else 0) }
            "a_keep" -> Hands.now?.stay(to) ?: Allow.askHands(c)
            "a_sleep" -> { Rest.set(c, to); say(c, if (to) "Sound fades out in ${P.i("sleep_min")} minutes" else "Sleep timer off") }
            "a_timer" -> Tools.open(c, "timer"); "a_level" -> Tools.open(c, "level"); "a_helm" -> c.startActivity(Intent(c, Helm::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            "a_glass" -> say(c, Glass.more(c))
            else -> { val g = when (k) { "a_screenshot" -> 9; "a_lock" -> 8; "a_power" -> 6; else -> return false }; if (Hands.now?.performGlobalAction(g) != true) Allow.askHands(c) }
        }
        return true
    }
    /** How full the battery is. Some virtual phones do not answer, so there is a second way to ask. */
    fun power(c: Context): Int = c.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 } ?: runCatching { c.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))!!.let { it.getIntExtra("level", 100) * 100 / maxOf(1, it.getIntExtra("scale", 100)) } }.getOrDefault(100)
    /** Brightness as the eye sees it: half way is half as bright. */
    fun light(c: Context) = kotlin.math.sqrt(sys(c, Settings.System.SCREEN_BRIGHTNESS, 120) / 255f).coerceIn(0f, 1f)
    fun light(c: Context, v: Float, done: Boolean) { val n = (v * v * 255).toInt().coerceIn(2, 255); if (Settings.System.canWrite(c)) runCatching { if (!Allow.ours(c) && done) Settings.System.putInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, 0); Settings.System.putInt(c.contentResolver, Settings.System.SCREEN_BRIGHTNESS, n) } else if (done) put(c, "system", Settings.System.SCREEN_BRIGHTNESS, n) }
    fun sound(c: Context) = c.getSystemService(AudioManager::class.java).run { getStreamVolume(3) / getStreamMaxVolume(3).toFloat() }
    fun sound(c: Context, v: Float) { c.getSystemService(AudioManager::class.java).run { val n = kotlin.math.round(v * getStreamMaxVolume(3)).toInt(); if (n != getStreamVolume(3)) runCatching { setStreamVolume(3, n, 0) } } }
}

/** Turns the music down slowly, pauses it, and locks the phone. */
object Rest {
    private var at: Runnable? = null; val on get() = at != null
    fun set(c: Context, v: Boolean) {
        at?.let { Native.ui.removeCallbacks(it) }; at = null; if (!v) return; val x = c.applicationContext
        at = Runnable { val m = x.getSystemService(AudioManager::class.java); val was = m.getStreamVolume(3)
            fun down(n: Int) { if (at == null) { m.setStreamVolume(3, was, 0); return }
                if (n > 0) { m.setStreamVolume(3, n - 1, 0); Native.ui.postDelayed({ down(n - 1) }, 1500) } else { for (a in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) m.dispatchMediaKeyEvent(KeyEvent(a, KeyEvent.KEYCODE_MEDIA_PAUSE)); at = null; Native.ui.postDelayed({ m.setStreamVolume(3, was, 0) }, 1500); Hands.now?.performGlobalAction(8) } }
            down(was) }.also { Native.ui.postDelayed(it, P.i("sleep_min") * 60_000L) }
    }
}

/** The water panel: brightness, volume, music and the switches, as drops and glasses. It opens over every app. */
class Flow(c: Context, private val over: Boolean = false, private val close: () -> Unit) : FrameLayout(c) {
    /** What a button opens comes in front: the panel goes first, and never stays on top of a page. */
    private val out = object : android.content.ContextWrapper(c) { override fun startActivity(i: Intent?) { leave(); super.startActivity(i) }; override fun startActivity(i: Intent?, o: Bundle?) { leave(); super.startActivity(i, o) } }
    private var l = Pearl.look; private var card = LinearLayout(c); private var shell = LinearLayout(c); private var sv = ScrollView(c); private var grip = View(c); private val rivers = ArrayList<View>(); private var wide = false; private val tiles = ArrayList<Pair<Quick.T, Vessel>>(); private var song: LinearLayout? = null
    private val poll = object : Runnable { override fun run() { tiles.forEach { (t, v) -> t.on(context)?.let { if (v.on != it) v.on = it } }; music(); mail(); postDelayed(this, 900) } }
    init { build(c, true) }
    private fun build(c: Context, first: Boolean) {
        setBackgroundColor(if (l.dark) 0x66000C18 else 0x40104A78); setOnClickListener { leave() }; isFocusable = true; isFocusableInTouchMode = true; contentDescription = "Water panel"
        shell.orientation = LinearLayout.VERTICAL; shell.isClickable = true; shell.background = context.pearl(Pearl.alpha(l.ground, .94f), 38); shell.setPadding(dp(18), dp(14), dp(18), 0); Tilt.watch(shell); card.orientation = LinearLayout.VERTICAL; card.setPadding(0, dp(2), 0, dp(6)); rivers.clear()
        val now = LocalDateTime.now(); val b = Quick.power(context)
        card.addView(LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), 0, dp(6), dp(10)); addView(c.label(now.format(DateTimeFormatter.ofPattern(if (android.text.format.DateFormat.is24HourFormat(c)) "HH:mm" else "h:mm")), 26f, l.ink, true)); addView(c.label(now.format(DateTimeFormatter.ofPattern("EEE d MMM")), 14.5f, l.muted).apply { setPadding(dp(10), dp(6), 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f)); addView(c.label("$b%", 15f, l.muted, true)) })
        val top = LinearLayout(c); card.addView(top, LinearLayout.LayoutParams(-1, dp(172)))
        fun glass(i: Int, n: String, v: Float, f: (Float, Boolean) -> Unit) = top.addView(Vessel(c, i, n, v, f).also { it.pool.splash(.2f, .8f); rivers.add(it) }, LinearLayout.LayoutParams(dp(78), -1).apply { marginEnd = dp(8) })
        glass(R.drawable.ic_sun, "Brightness", Quick.light(c)) { v, done -> Quick.light(c, v, done) }; glass(R.drawable.ic_speaker, "Volume", Quick.sound(c)) { v, _ -> Quick.sound(c, v) }
        if (P.b("flow_torch") && Quick.steps(c) > 1) glass(R.drawable.ic_flash, "Flashlight brightness", if (Quick.torch) .5f else 0f) { v, _ -> Quick.beam(c, v) }
        song = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = c.pearl(Pearl.alpha(l.raised, .8f), 30); setPadding(dp(12), dp(10), dp(12), dp(10)) }
        // Beside three glasses a narrow phone has no room for the music, so it gets a line of its own.
        wide = across() - dp(36) - rivers.size * dp(86) < dp(120); if (wide) { song!!.orientation = LinearLayout.HORIZONTAL; for (v in rivers) v.layoutParams = LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(4); marginEnd = dp(4) }; card.addView(song, LinearLayout.LayoutParams(-1, dp(66)).apply { topMargin = dp(10) }) } else top.addView(song, LinearLayout.LayoutParams(0, -1, 1f)); music()
        val cols = P.i("flow_cols"); var row: LinearLayout? = null; val shown = Quick.chosen()
        shown.forEachIndexed { i, t ->
            if (i % cols == 0) { row = LinearLayout(c); card.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }) }
            val v = Vessel(c, t.icon, Quick.name(t.key), if (t.on(c) == true) 1.08f else 0f); tiles.add(t to v)
            v.setOnClickListener { Pearl.tick(v); if (t.on(c) != null) v.on = !v.on; val goes = t.key in listOf("a_atla", "a_timer", "a_level", "a_helm", "a_screenshot", "a_lock", "a_power"); if (goes) { leave(); Native.ui.postDelayed({ Quick.tap(c, t.key) }, if (t.key == "a_screenshot") 500 else 120) } else { Quick.tap(out, t.key); removeCallbacks(poll); postDelayed(poll, 1800); if (t.key == "a_dark") postDelayed({ if (!gone && l.dark != Pearl.look.dark) again() }, 500) } }
            row!!.addView(LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; addView(v, dp(62), dp(62)); addView(c.label(Quick.name(t.key), 11.5f, l.ink).apply { gravity = Gravity.CENTER; maxLines = 1; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO; setPadding(0, dp(3), 0, 0) }) }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        val rest = (cols - shown.size % cols) % cols; if (rest > 0) row?.addView(Space(c), LinearLayout.LayoutParams(0, 1, rest.toFloat()))
        mail = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }; card.addView(mail, LinearLayout.LayoutParams(-1, -2)); mail()
        if (Hands.now != null && P.s("flow_pull") != "none") card.addView(c.label("Android's own panel", 13.5f, l.muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(14), 0, 0); setOnClickListener { leave(); Native.ui.postDelayed({ Hands.now?.performGlobalAction(5) }, 220) } })
        sv.apply { isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER; isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(16)); addView(card) }; shell.addView(sv, LinearLayout.LayoutParams(-1, -2, 1f))
        // The grip stays in sight while the rest scrolls. Some room below the panel stays free: a tap there closes it too.
        grip = FrameLayout(c).apply { contentDescription = "Close the panel"; addView(View(c).apply { background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(Pearl.alpha(l.muted, .7f)) } }, LayoutParams(dp(44), dp(5), Gravity.CENTER)); setOnClickListener { leave() } }; shell.addView(grip, LinearLayout.LayoutParams(-1, dp(34)))
        addView(shell, LayoutParams(across(), -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(8); bottomMargin = dp(48) })
        if (over) setPadding(0, edge("status_bar_height"), 0, edge("navigation_bar_height")) else setOnApplyWindowInsetsListener { _, i -> @Suppress("DEPRECATION") setPadding(0, i.systemWindowInsetTop, 0, i.systemWindowInsetBottom); i }
        if (first && l.motion > 0) { alpha = 0f; animate().alpha(1f).setDuration(Pearl.ms(150)).start(); shell.translationY = -dp(90).toFloat(); shell.scaleX = .9f; shell.scaleY = .9f; shell.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(Pearl.ms(420)).setInterpolator(android.view.animation.OvershootInterpolator(1.1f)).start() }
    }
    private fun dp(v: Number) = context.dp(v)
    private fun across() = minOf(resources.displayMetrics.widthPixels - dp(16), dp(460))
    /** A window over the status bar is not told how high Android's bars are. */
    @android.annotation.SuppressLint("DiscouragedApi", "InternalInsetResource") private fun edge(n: String) = resources.getIdentifier(n, "dimen", "android").let { if (it > 0) resources.getDimensionPixelSize(it) else 0 }
    private var from = -1f; private var need = 0; private var lift = false; private var river = false
    private fun on(v: View, e: MotionEvent): Boolean { val p = IntArray(2); v.getLocationOnScreen(p); return e.rawX >= p[0] && e.rawX < p[0] + v.width && e.rawY >= p[1] && e.rawY < p[1] + v.height }
    /** Pushing up closes the panel, as in Android: from the grip at once, elsewhere when there is nothing left to scroll. */
    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lift = false; river = rivers.any { on(it, e) }; from = if (!river && (on(grip, e) || !sv.canScrollVertically(1))) e.rawY else -1f; need = dp(56) }
            MotionEvent.ACTION_MOVE -> if (!river && !gone) {
                if (from < 0 && !sv.canScrollVertically(1)) { from = e.rawY; need = dp(120) }
                if (from >= 0 && !lift && sv.canScrollVertically(1) && !on(grip, e) && e.rawY > from) from = -1f
                if (from >= 0 && !lift && from - e.rawY > dp(12)) { lift = true; val x = MotionEvent.obtain(e); x.action = MotionEvent.ACTION_CANCEL; super.dispatchTouchEvent(x); x.recycle() }
                if (lift) { shell.animate().cancel(); shell.scaleX = 1f; shell.scaleY = 1f; shell.translationY = minOf(0f, e.rawY - from) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (lift) { lift = false; if (e.actionMasked == MotionEvent.ACTION_UP && from - e.rawY > need) leave() else shell.animate().translationY(0f).setDuration(Pearl.ms(180)).start(); return true }
        }
        return if (lift) true else super.dispatchTouchEvent(e)
    }
    /** The home button and the list of open apps close the panel too. */
    private val home = object : android.content.BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { if (i.getStringExtra("reason") != null) leave() } }
    /** Light became dark or the other way round: the whole panel in the new colours. */
    private fun again() { l = Pearl.look; removeAllViews(); tiles.clear(); shownSong = "-"; shownMail = "-"; card = LinearLayout(context); shell = LinearLayout(context); sv = ScrollView(context); build(context, false); requestApplyInsets() }
    private var shownSong = "-"; private var shownMail = "-"; private var mail: LinearLayout? = null
    /** The newest messages. Nothing shows while the phone is locked. */
    private fun mail() {
        val b = mail ?: return; val from = Badges.now; val all = if (from == null || !P.b("flow_notes") || context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked) emptyList() else from.notes()
        val id = all.joinToString { it.id }; if (id == shownMail) return; shownMail = id; b.removeAllViews(); if (from == null || all.isEmpty()) return
        b.addView(LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(14), dp(6), 0); addView(context.label("Messages", 15f, l.ink, true), LinearLayout.LayoutParams(0, -2, 1f)); addView(context.label("Clear all", 14f, l.accent, true).apply { setPadding(dp(10), dp(6), dp(4), dp(6)); setOnClickListener { from.clear() } }) })
        for (n in all.take(12)) b.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL; background = context.pearl(Pearl.alpha(l.raised, .85f), 22); setPadding(dp(12), dp(9), dp(4), dp(9))
            addView(ImageView(context).apply { runCatching { setImageDrawable(context.packageManager.getApplicationIcon(n.pkg)) } }, dp(32), dp(32))
            addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(6), 0); addView(context.label(n.title, 14.5f, l.ink, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }); if (n.text.isNotEmpty()) addView(context.label(n.text, 13.5f, l.muted).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(context.iconButton(R.drawable.ic_close, "Clear ${n.title}") { from.gone(n.key) }, dp(40), dp(40))
            setOnClickListener { val o = if (Build.VERSION.SDK_INT >= 34) android.app.ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle() else null
                runCatching { n.go?.send(context, 0, null, null, null, null, o) }; if (n.goes) from.gone(n.key); leave() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }
    /** What plays now, and its buttons. */
    private fun music() {
        val b = song ?: return
        val m = if (P.b("flow_media")) runCatching { context.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(context, Badges::class.java)).firstOrNull { it.metadata != null } }.getOrNull() else null
        val play = m?.playbackState?.state == PlaybackState.STATE_PLAYING; val t = m?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""; val a = m?.metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""; val id = "$t$a$play"; if (id == shownSong) return; shownSong = id; b.removeAllViews()
        if (m == null || t.isEmpty()) { b.addView(context.iconView(R.drawable.ic_wave, l.muted), dp(30), dp(30)); b.addView(context.label("Nothing plays", 13.5f, l.muted).apply { gravity = Gravity.CENTER; if (wide) setPadding(dp(10), 0, 0, 0) else setPadding(0, dp(6), 0, 0) }); return }
        val w = if (wide) LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; b.addView(this, LinearLayout.LayoutParams(0, -2, 1f)) } else b
        w.addView(context.label(t, 15f, l.ink, true).apply { maxLines = if (wide) 1 else 2; gravity = if (wide) Gravity.START else Gravity.CENTER; ellipsize = android.text.TextUtils.TruncateAt.END }); if (a.isNotEmpty()) w.addView(context.label(a, 12.5f, l.muted).apply { maxLines = 1; gravity = if (wide) Gravity.START else Gravity.CENTER; ellipsize = android.text.TextUtils.TruncateAt.END })
        b.addView(LinearLayout(context).apply { gravity = Gravity.CENTER; setPadding(0, if (wide) 0 else dp(8), 0, 0); val k = m.transportControls
            addView(context.iconButton(R.drawable.ic_back, "Back") { k.skipToPrevious() }, dp(44), dp(44)); addView(context.iconButton(if (play) R.drawable.ic_pause else R.drawable.ic_play, if (play) "Pause" else "Play") { if (play) k.pause() else k.play(); postDelayed(::music, 250) }, dp(54), dp(54)); addView(context.iconButton(R.drawable.ic_forward, "Next") { k.skipToNext(); postDelayed(::music, 400) }, dp(44), dp(44)) })
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); Tilt.start(context); if (over) listen(true); postDelayed(poll, 900); requestFocus(); requestApplyInsets(); if (Build.VERSION.SDK_INT >= 33) findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, back) }
    override fun onDetachedFromWindow() { if (Build.VERSION.SDK_INT >= 33) findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(back); super.onDetachedFromWindow(); Tilt.stop(context); if (over) listen(false); removeCallbacks(poll) }
    private val back by lazy { android.window.OnBackInvokedCallback { leave() } }
    override fun dispatchKeyEvent(e: KeyEvent): Boolean { if (e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) leave(); return true }; return super.dispatchKeyEvent(e) }
    /** Any app may say "close": all it can do is close the panel. */
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag") private fun listen(on: Boolean) { @Suppress("DEPRECATION") val f = IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS); runCatching { if (!on) context.unregisterReceiver(home) else if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(home, f, Context.RECEIVER_EXPORTED) else context.registerReceiver(home, f) } }
    private var gone = false
    fun leave() { if (gone) return; gone = true; if (l.motion <= 0) return close(); animate().alpha(0f).setDuration(Pearl.ms(160)).withEndAction(close).start(); shell.animate().translationY(minOf(shell.translationY, 0f) - dp(50)).setDuration(Pearl.ms(160)).start() }
}

/** The water panel as a window of its own, for Android's quick settings and where gestures are off. */
class Panel : Activity() {
    override fun onCreate(b: Bundle?) { super.onCreate(b); P.init(this); Theme.apply(this); Water.look(this); window.decorView; window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0)); window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS); @Suppress("DEPRECATION") window.statusBarColor = 0; @Suppress("DEPRECATION") window.navigationBarColor = 0; @Suppress("DEPRECATION") if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false) else window.decorView.systemUiVisibility = 0x700
        if (Build.VERSION.SDK_INT >= 31) window.setBackgroundBlurRadius(dp(22)); setContentView(Flow(this) { finish(); @Suppress("DEPRECATION") overridePendingTransition(0, 0) }) }
    companion object { fun intent(c: Context) = Intent(c, Panel::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
}
/** A button for the panel between Android's own. */
class Tile : android.service.quicksettings.TileService() {
    override fun onStartListening() { qsTile?.run { state = android.service.quicksettings.Tile.STATE_ACTIVE; updateTile() } }
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated") override fun onClick() { if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 7, Panel.intent(this), android.app.PendingIntent.FLAG_IMMUTABLE)) else @Suppress("DEPRECATION") startActivityAndCollapse(Panel.intent(this)) }
}
