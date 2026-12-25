package com.expstudio.atlarilic.calls

import android.app.*
import android.content.*
import android.graphics.Color
import android.os.*
import android.telecom.*
import android.telecom.Call
import android.view.*
import android.widget.*
import com.expstudio.atlarilic.calls.Line.Companion.can
import com.expstudio.atlarilic.calls.Line.Companion.number
import com.expstudio.atlarilic.calls.Line.Companion.state
import com.expstudio.atlarilic.kit.*

/** The screen of a call: who it is, how long, and big buttons. */
class Talk : Activity() {
    private lateinit var root: FrameLayout; private var time: TextView? = null; private var pad = false; private var typed = ""; private var ended = ""; private var last: Pair<String, String>? = null; private var drawn = ""
    private val near by lazy { val p = getSystemService(PowerManager::class.java); if (P.b("near") && p.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) p.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "calls:near") else null }
    private val change: () -> Unit = { draw() }
    private val tick = object : Runnable { override fun run() { clock(); Native.ui.postDelayed(this, 500) } }
    override fun onCreate(b: Bundle?) { super.onCreate(b); P.init(this); Pearl.load(this); Pearl.window(this); if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }; window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); root = FrameLayout(this); setContentView(root); if (b == null) take(intent); pad = intent.getBooleanExtra("pad", false); root.setOnApplyWindowInsetsListener { v, i -> if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).let { v.setPadding(it.left, it.top, it.right, it.bottom) }; i }; if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { back() } }
    /** The green button of the banner. */
    private fun take(i: Intent) { if (i.action == "yes") { i.action = null; Line.main()?.takeIf { it.state() == Call.STATE_RINGING }?.answer(VideoProfile.STATE_AUDIO_ONLY) } }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); take(i); if (i.getBooleanExtra("pad", false)) pad = true; drawn = ""; draw() }
    override fun onStart() { super.onStart(); Line.listen(change); tick.run(); drawn = ""; draw() }
    override fun onStop() { super.onStop(); Line.leave(change); Native.ui.removeCallbacks(tick); hold(false) }
    private fun back() { if (pad) { pad = false; drawn = ""; draw() } else if (Line.main()?.state() == Call.STATE_RINGING) Line.me?.quiet().also { moveTaskToBack(true) } else moveTaskToBack(true) }
    @Deprecated("Deprecated in Java") override fun onBackPressed() = back()
    override fun onKeyDown(k: Int, e: KeyEvent): Boolean { if (Line.main()?.state() == Call.STATE_RINGING) { if (k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_UP) { Line.me?.quiet(); return true }; if (k == KeyEvent.KEYCODE_CALL) { Line.main()?.answer(0); return true } }; return super.onKeyDown(k, e) }
    @android.annotation.SuppressLint("WakelockTimeout") private fun hold(on: Boolean) { val n = near ?: return; if (on && !n.isHeld) n.acquire() else if (!on && n.isHeld) n.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY) }
    private fun length(ms: Long): String { val s = ms / 1000; return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }
    private fun clock() { val c = Line.main() ?: return; if (c.state() == Call.STATE_ACTIVE && c.details.connectTimeMillis > 0) time?.text = length(System.currentTimeMillis() - c.details.connectTimeMillis) }

    @Suppress("DEPRECATION") private fun draw() {
        val line = Line.me; val c = Line.main(); if (c == null || line == null) { hold(false); if (last != null && ended.isEmpty()) { ended = "x"; if (P.b("after")) return after(last!!.first, last!!.second); finishAndRemoveTask() } else if (last == null) finishAndRemoveTask(); return }
        val s = c.state(); val a = line.callAudioState; val others = line.calls.filter { it != c && it.parent == null }; val name = Line.name(this, c); val n = c.number(); if (n.isNotEmpty()) last = n to name; ended = ""
        hold(s in listOf(Call.STATE_ACTIVE, Call.STATE_DIALING, Call.STATE_HOLDING) && a?.route == CallAudioState.ROUTE_EARPIECE)
        val now = listOf(s, name, a?.route, a?.isMuted, pad, others.map { it.state() }, c.details.callCapabilities, line.wait?.second, Line.who[c]?.photo, c.children.size, c.conferenceableCalls.size).toString(); if (now == drawn) return; drawn = now
        root.removeAllViews(); val l = Pearl.look; val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(20), dp(20), dp(20), dp(24)) }; root.addView(box, -1, -1)
        for (o in others) box.addView(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; background = pearl(); setPadding(dp(16), dp(10), dp(16), dp(10)); addView(label(Line.name(context, o), 15f), LinearLayout.LayoutParams(0, -2, 1f)); addView(label(if (o.state() == Call.STATE_HOLDING) "On hold" else "Waiting", 13f, l.muted)) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        box.addView(Space(this), LinearLayout.LayoutParams(1, 0, 1f))
        if (!pad) box.addView(Face(this).show(name, Line.who[c]?.photo), LinearLayout.LayoutParams(dp(148), dp(148)).apply { bottomMargin = dp(20) })
        box.addView(label(name, 30f, l.ink, true).apply { gravity = Gravity.CENTER; maxLines = 2 }); val pretty = Folks.pretty(this, n); if (Line.who[c] != null && n.isNotEmpty()) box.addView(label(pretty, 15f, l.muted).apply { gravity = Gravity.CENTER })
        time = label(when (s) { Call.STATE_RINGING -> "is calling"; Call.STATE_ACTIVE -> "0:00"; Call.STATE_HOLDING -> "On hold"; Call.STATE_DISCONNECTED, Call.STATE_DISCONNECTING -> c.details.disconnectCause?.label?.toString()?.ifEmpty { null } ?: "Call ended"; Call.STATE_SELECT_PHONE_ACCOUNT -> "Which SIM card?"; else -> "Calling…" }, 17f, l.muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }; box.addView(time); clock()
        box.addView(Space(this), LinearLayout.LayoutParams(1, 0, 1.2f))
        when (s) {
            Call.STATE_RINGING -> {
                box.addView(LinearLayout(this).apply { gravity = Gravity.CENTER; addView(small(R.drawable.ic_chat, "Message") { quick(c) }); addView(small(R.drawable.ic_bell, "Remind me") { later(c, n, name) }); addView(small(R.drawable.ic_mute, "Silence") { line.quiet() }) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(30) })
                box.addView(LinearLayout(this).apply { gravity = Gravity.CENTER; addView(big(R.drawable.ic_hang, "Decline", RED) { c.reject(false, null) }); addView(Space(context), dp(70), 1); addView(big(R.drawable.ic_phone, if (others.any { it.state() == Call.STATE_ACTIVE }) "Hold and answer" else "Answer", GREEN) { c.answer(VideoProfile.STATE_AUDIO_ONLY) }) })
            }
            Call.STATE_SELECT_PHONE_ACCOUNT -> { val t = getSystemService(TelecomManager::class.java); runCatching { t.callCapablePhoneAccounts }.getOrDefault(emptyList()).forEach { h -> box.addView(Col(this).apply { row(t.getPhoneAccount(h)?.label?.toString() ?: "SIM card", t.getPhoneAccount(h)?.address?.schemeSpecificPart.orEmpty(), R.drawable.ic_phone) { c.phoneAccountSelected(h, false) } }, -1, -2) }; box.addView(big(R.drawable.ic_hang, "Cancel", RED) { c.disconnect() }) }
            else -> {
                line.wait?.takeIf { it.first == c }?.let { w -> box.addView(Col(this).apply { button("Send ${w.second}", false) { line.wait = null; c.postDialContinue(true); drawn = ""; draw() } }, -1, -2) }
                if (pad) { val t = label(typed.takeLast(24), 26f).apply { gravity = Gravity.CENTER; minHeight = dp(44) }; box.addView(t, -1, -2); box.addView(keys({ k -> typed += k; t.text = typed.takeLast(24); c.playDtmfTone(k); Native.ui.postDelayed({ c.stopDtmfTone() }, 160) }), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }) }
                val way = a?.route ?: 0; val ways = a?.supportedRouteMask ?: 0; val wires = ways and (CallAudioState.ROUTE_BLUETOOTH or CallAudioState.ROUTE_WIRED_HEADSET) != 0; val all = ArrayList<View>()
                all += small(R.drawable.ic_mute, "Mute", a?.isMuted == true) { line.mute() }; all += small(R.drawable.ic_pad, "Keypad", pad) { pad = !pad; drawn = ""; draw() }
                all += small(if (way == CallAudioState.ROUTE_BLUETOOTH) R.drawable.ic_wireless else R.drawable.ic_speaker, if (way == CallAudioState.ROUTE_BLUETOOTH) "Bluetooth" else "Speaker", way == CallAudioState.ROUTE_SPEAKER || way == CallAudioState.ROUTE_BLUETOOTH) { if (wires) sound(line, ways, way) else line.route(if (way == CallAudioState.ROUTE_SPEAKER) CallAudioState.ROUTE_WIRED_OR_EARPIECE else CallAudioState.ROUTE_SPEAKER) }
                if (!pad) { if (c.can(Call.Details.CAPABILITY_HOLD)) all += small(R.drawable.ic_pause, if (s == Call.STATE_HOLDING) "Go on" else "Hold", s == Call.STATE_HOLDING) { if (s == Call.STATE_HOLDING) c.unhold() else c.hold() }
                    if (others.isNotEmpty()) all += small(R.drawable.ic_swap, "Swap") { others.firstOrNull { it.state() == Call.STATE_HOLDING }?.unhold() ?: c.hold() }; if (c.conferenceableCalls.isNotEmpty()) all += small(R.drawable.ic_merge, "Join calls") { c.conference(c.conferenceableCalls.first()) } else if (c.can(Call.Details.CAPABILITY_MERGE_CONFERENCE)) all += small(R.drawable.ic_merge, "Join calls") { c.mergeConference() }
                    if (others.isEmpty()) all += small(R.drawable.ic_plus, "Add call") { startActivity(Intent(this, Main::class.java).putExtra("tab", 1).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; if (c.children.isNotEmpty()) all += small(R.drawable.ic_people, "People") { group(c) }; all += small(R.drawable.ic_edit, "Note") { write(n, name) } }
                all.chunked(3).forEach { r -> box.addView(LinearLayout(this).apply { gravity = Gravity.CENTER; r.forEach { addView(it) } }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }) }
                box.addView(big(R.drawable.ic_hang, "Hang up", RED) { c.disconnect() }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
            }
        }
    }
    private fun round(res: Int, about: String, size: Int, fill: Int, ink: Int, f: () -> Unit) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; addView(ImageView(context).apply { setImageResource(res); setColorFilter(ink); scaleType = ImageView.ScaleType.CENTER; background = pearl(fill, size / 2); scaleX = 1f }, dp(size), dp(size)); addView(label(about, 13f, Pearl.look.muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }); contentDescription = about; isFocusable = true; setOnClickListener { Pearl.tick(it); f() } }
    private fun big(res: Int, about: String, fill: Int, f: () -> Unit) = round(res, about, 76, fill, Color.WHITE, f)
    private fun small(res: Int, about: String, on: Boolean = false, f: () -> Unit) = round(res, about, 62, if (on) Pearl.look.accent else Pearl.look.surface, if (on) Pearl.look.onAccent else Pearl.look.ink, f).apply { layoutParams = LinearLayout.LayoutParams(dp(104), -2); isSelected = on }
    private fun sound(l: Line, ways: Int, now: Int) { val all = listOf(CallAudioState.ROUTE_BLUETOOTH to "Bluetooth", CallAudioState.ROUTE_WIRED_HEADSET to "Headphones", CallAudioState.ROUTE_EARPIECE to "Phone", CallAudioState.ROUTE_SPEAKER to "Speaker").filter { ways and it.first != 0 }; choose("Where the sound goes", all.map { it.second }, all.firstOrNull { it.first == now }?.second) { l.route(all[it].first) } }
    private fun quick(c: Call) = sheet("Decline with a message") { d -> for (k in listOf("reply1", "reply2", "reply3", "reply4")) P.s(k).ifEmpty { null }?.let { t -> row(t, icon = R.drawable.ic_send) { d.dismiss(); c.reject(true, t) } }; field("Write something else") { t -> d.dismiss(); if (t.isNotBlank()) c.reject(true, t) } }
    private fun later(c: Call, n: String, name: String) = choose("Decline, and remind me to call back", listOf("In 15 minutes", "In an hour", "In 3 hours")) { i -> c.reject(false, null); remind(n, name, listOf(15, 60, 180)[i]) }
    private fun group(c: Call) = sheet("In this call") { d -> for (k in c.children.toList()) row(Line.name(context, k), if (k.can(Call.Details.CAPABILITY_SEPARATE_FROM_CONFERENCE)) "Hold to speak with them alone" else "", R.drawable.ic_person, end = context.iconButton(R.drawable.ic_hang, "Remove") { d.dismiss(); k.disconnect() }, hold = { d.dismiss(); k.splitFromConference() }) {} }
    private fun write(n: String, name: String) = sheet("Note about $name") { d -> val t = field("What was said", Notes.of(n), lines = 4); button("Keep") { Notes.keep(n, t.text.toString()); d.dismiss() } }
    /** What people do after a call, one tap away. */
    private fun after(n: String, name: String) { root.removeAllViews(); val known = Folks.who(this, n) != null; root.addView(ScrollView(this).apply { addView(Col(context).apply { setPadding(dp(20), dp(60), dp(20), 0); put(label("Call ended", 28f, Pearl.look.ink, true)) { gravity = Gravity.CENTER }; text(name).gravity = Gravity.CENTER
        row("Call again", icon = R.drawable.ic_phone) { ended = ""; last = null; dial(n) }; row("Write a message", icon = R.drawable.ic_chat) { message(n); finishAndRemoveTask() }; row("Remind me in an hour", icon = R.drawable.ic_bell) { remind(n, name, 60); finishAndRemoveTask() }; row("Note", Notes.of(n), R.drawable.ic_edit) { write(n, name) }
        if (!known) { row("Save to People", icon = R.drawable.ic_plus) { save(n); finishAndRemoveTask() }; row("Block this number", icon = R.drawable.ic_block) { block(n) { finishAndRemoveTask() } } }; button("Done", false) { finishAndRemoveTask() } }) }, -1, -1); Native.ui.postDelayed({ if (ended == "x" && !isFinishing && !hasWindowFocus()) finishAndRemoveTask() }, 60000) }
    companion object { val RED = 0xFFE5484D.toInt(); val GREEN = 0xFF22A65A.toInt() }
}
