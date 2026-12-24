package com.expstudio.atlarilic.calls

import android.Manifest.permission as May
import android.app.*
import android.content.*
import android.net.Uri
import android.os.*
import android.provider.*
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.view.*
import android.widget.*
import com.expstudio.atlarilic.kit.*

/** One line of the call list: calls with the same person that follow each other. */
class Past(val number: String, val name: String?, val photo: String?, val type: Int, val time: Long, val long: Long, val ids: MutableList<Long>, val hidden: Boolean, val place: String) { val missed get() = type in listOf(CallLog.Calls.MISSED_TYPE, CallLog.Calls.REJECTED_TYPE, CallLog.Calls.BLOCKED_TYPE) }

class Main : Screen() {
    private var tab = 0; private var typed = ""; private var find = ""; private var missed = false; private var folk: List<Folk> = emptyList(); private var past: List<Past> = emptyList(); private var list: Rows<Any>? = null; private var loaded = false
    private val change = object : android.database.ContentObserver(Native.ui) { override fun onChange(self: Boolean) { Native.ui.removeCallbacks(again); Native.ui.postDelayed(again, 300) } }; private val again = Runnable { load() }
    override fun onCreate(b: Bundle?) { P.init(this); tab = b?.getInt("tab") ?: listOf("recents", "keypad", "people").indexOf(P.s("start")).coerceAtLeast(0); typed = b?.getString("typed").orEmpty(); take(intent); super.onCreate(b); mine(); if (role()) watch() }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("tab", tab); o.putString("typed", typed) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); take(i); while (stack.size > 1) stack.removeAt(stack.size - 1); to(tab) }
    override fun onResume() { super.onResume(); load() }
    override fun onDestroy() { super.onDestroy(); contentResolver.unregisterContentObserver(change) }
    override fun onRequestPermissionsResult(r: Int, p: Array<out String>, g: IntArray) { super.onRequestPermissionsResult(r, p, g); if (role()) watch(); load() }
    private fun watch() = runCatching { contentResolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, change); contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, change) }
    /** Another app hands over a number. It is typed in, never called by itself. */
    private fun take(i: Intent) { if (i.hasExtra("tab")) tab = i.getIntExtra("tab", 0); val u = i.data; if (u?.scheme == "tel") { typed = u.schemeSpecificPart.orEmpty(); tab = 1 } else if (u?.scheme == "voicemail") tab = 1 else if (i.action == Intent.ACTION_DIAL) tab = 1 else if (i.type == "vnd.android.cursor.dir/calls") tab = 0 }
    private fun may(p: String) = checkSelfPermission(p) == 0
    private fun role() = Build.VERSION.SDK_INT < 29 || getSystemService(android.app.role.RoleManager::class.java).isRoleHeld(android.app.role.RoleManager.ROLE_DIALER)
    private fun mine() { if (!role() && Build.VERSION.SDK_INT >= 29) sheet("Make this your phone app?") { d -> text("Calls can only ring, show who is calling and block numbers when it is the phone app."); button("Yes") { d.dismiss(); startActivityForResult(getSystemService(android.app.role.RoleManager::class.java).createRequestRoleIntent(android.app.role.RoleManager.ROLE_DIALER), 1) }; button("Not now", false) { d.dismiss(); requestPermissions(arrayOf(May.CALL_PHONE, May.READ_CALL_LOG, May.READ_CONTACTS, May.READ_PHONE_STATE), 1) } } }
    @Deprecated("Deprecated in Java") override fun onActivityResult(r: Int, c: Int, d: Intent?) { super.onActivityResult(r, c, d); if (r == 2) d?.data?.takeIf { c == RESULT_OK && asked in '2'..'9' }?.let { u -> with(Folks) { runCatching { contentResolver.query(u, arrayOf("data1"), null, null, null).each { it.getString(0) } }.getOrDefault(emptyList()) }.firstOrNull()?.let { P.save("speed$asked", it); note("Saved on $asked") } }; load() }

    override fun home() = Page(listOf("Recent", "Keypad", "People")[tab], { when (tab) { 0 -> recents(); 1 -> keypad(); else -> people() } })
    private fun to(t: Int) { tab = t; find = ""; stack[0] = home(); render() }
    override val bottom: View? get() = if (stack.size > 1) null else tabs(tab, listOf(Tab(R.drawable.ic_history, "Recent") { to(0) }, Tab(R.drawable.ic_pad, "Keypad") { to(1) }, Tab(R.drawable.ic_people, "People") { to(2) }))
    override fun back() { if (stack.size == 1 && typed.isNotEmpty() && tab == 1) { typed = ""; refresh() } else super.back() }
    override fun tools(p: Page): List<Triple<Int, String, () -> Unit>> = if (stack.size > 1) emptyList() else listOfNotNull(if (tab == 0) Triple(R.drawable.ic_missed, if (missed) "Show all calls" else "Show missed calls only") { missed = !missed; note(if (missed) "Missed calls only" else "All calls"); fill() } else if (tab == 2) Triple(R.drawable.ic_plus, "New person") { save("") } else null, Triple(R.drawable.ic_sliders, "Options") { open("Options") { options(this) } })

    private fun load() {
        if (may(May.READ_CALL_LOG)) runCatching { getSystemService(TelecomManager::class.java).cancelMissedCallsNotification() }
        Native.run({ val f = Folks.all(this); val r = calls(); val often = r.groupingBy { it.number }.fold(0) { n, p -> n + p.ids.size }; f.forEach { x -> x.often = x.numbers.sumOf { often[it.first] ?: 0 } }; Native.ask("strand.book", "people" to f.map { it.json() }); f to r }, { note(it) }) { (f, r) -> folk = f; past = r; loaded = true; fill(); hits() }
    }
    private fun calls(): List<Past> {
        if (!may(May.READ_CALL_LOG)) return emptyList(); val o = ArrayList<Past>(); val group = P.b("group")
        with(Folks) { contentResolver.query(CallLog.Calls.CONTENT_URI.buildUpon().appendQueryParameter("limit", "1500").build(), arrayOf("_id", "number", "name", "photo_uri", "type", "date", "duration", "presentation", "geocoded_location"), null, null, "date DESC").each {
            val n = it.getString(1).orEmpty(); val t = it.getInt(4); val l = o.lastOrNull(); val hidden = it.getInt(7) != CallLog.Calls.PRESENTATION_ALLOWED || n.isEmpty()
            if (group && l != null && l.number == n && l.hidden == hidden && l.missed == (t in listOf(3, 5, 6)) && android.text.format.DateUtils.formatDateTime(this@Main, l.time, 16) == android.text.format.DateUtils.formatDateTime(this@Main, it.getLong(5), 16)) l.ids += it.getLong(0)
            else o += Past(n, it.getString(2)?.ifEmpty { null }, it.getString(3), t, it.getLong(5), it.getLong(6), arrayListOf(it.getLong(0)), hidden, it.getString(8).orEmpty()) } }
        contentResolver.runCatching { update(CallLog.Calls.CONTENT_URI, ContentValues().apply { put("new", 0); put("is_read", 1) }, "new=1 AND type=3", null) }; return o
    }
    private fun title(p: Past) = if (p.hidden) "Hidden number" else p.name ?: Folks.pretty(this, p.number)
    private fun rows() = Rows<Any>(this) { x -> when (x) {
        is Past -> { val t = title(x); face(if (x.name == null) "" else t, x.photo); text(if (x.ids.size > 1) "$t (${x.ids.size})" else t, how(x) + if (x.place.isNotEmpty() && x.name == null) " · ${x.place}" else "", x.missed); if (x.missed) title.setTextColor(Talk.RED); side(android.text.format.DateUtils.formatDateTime(this@Main, x.time, android.text.format.DateUtils.FORMAT_SHOW_TIME)); act(R.drawable.ic_info, "About $t") { about(x) }; tap { if (x.hidden) note("The caller hid the number") else call(x.number, t) }; hold { about(x) } }
        is Folk -> { face(x.name, x.photo); text(x.name, x.numbers.firstOrNull()?.let { "${it.second} · ${Folks.pretty(this@Main, it.first)}" } ?: "No number"); if (x.numbers.isNotEmpty()) { act(R.drawable.ic_chat, "Message to ${x.name}") { message(x.numbers[0].first) }; act(R.drawable.ic_phone, "Call ${x.name}") { which(x) } }; tap { show(x) }; hold { which(x) } }
        is String -> { icon(R.drawable.ic_phone); text("Call ${Folks.pretty(this@Main, x)}"); tap { call(x, x) } } } }.also { list = it }
    private fun how(p: Past) = when (p.type) { CallLog.Calls.INCOMING_TYPE -> "Came in · ${span(p.long)}"; CallLog.Calls.OUTGOING_TYPE -> if (p.long == 0L) "Called, no answer" else "Called · ${span(p.long)}"; CallLog.Calls.MISSED_TYPE -> "Missed"; CallLog.Calls.REJECTED_TYPE -> "Declined"; CallLog.Calls.BLOCKED_TYPE -> "Blocked"; CallLog.Calls.VOICEMAIL_TYPE -> "Voicemail"; else -> "Answered elsewhere" }
    private fun span(s: Long) = if (s < 60) "$s s" else if (s < 3600) "${s / 60} min" else "${s / 3600} h ${s / 60 % 60} min"
    private fun recents(): View { val r = rows(); r.head = { x -> if (x is Past) dayName(x.time) else if (x is Folk) "People" else "" }; val f = FrameLayout(this).apply { addView(r) }; hint = empty("").also { f.addView(it, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER)) }; fill(); return column(finder("Search calls and people", find) { find = it; fill() }, f) }
    private var hint: TextView? = null
    private fun people(): View { val r = rows(); r.head = { x -> if (x is Folk) (if (x.star && find.isEmpty()) "Favourites" else x.name.take(1).uppercase().let { if (it.isNotEmpty() && it[0].isLetter()) it else "#" }) else "" }; val f = FrameLayout(this).apply { addView(r) }; hint = empty("").also { f.addView(it, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER)) }; fill(); return column(finder("Search ${folk.size} people", find) { find = it; fill() }, f) }
    private fun fill() {
        val r = list ?: return; if (tab == 1) return; val q = find.lowercase()
        val o: List<Any> = if (tab == 0) past.filter { (!missed || it.missed) && (q.isEmpty() || q in title(it).lowercase() || q.filter(Char::isDigit).let { d -> d.isNotEmpty() && d in it.number.filter(Char::isDigit) }) } + (if (q.isEmpty()) emptyList() else search(q, 20)) else if (q.isEmpty()) folk.filter { it.star } + folk.filter { !it.star } else search(q, 200)
        r.items = o; hint?.text = if (o.isNotEmpty() || !loaded) "" else if (q.isNotEmpty()) "Nothing found" else if (tab == 0) if (!may(May.READ_CALL_LOG)) "Calls may not read the call list yet. Make it the phone app in Options." else "No calls yet" else "Nobody saved yet. Tap + to add the first one."
    }
    private fun search(q: String, n: Int): List<Folk> = runCatching { val by = folk.associateBy { it.id }; Native.arr("strand.find", "q" to q, "limit" to n).objects().mapNotNull { by[it.getLong("id")] } }.getOrDefault(emptyList())

    // Keypad
    private var shown: TextView? = null; private var found: LinearLayout? = null
    private fun keypad(): View { list = null
        val t = label(typed, 34f).apply { gravity = Gravity.CENTER; minHeight = dp(64); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.START; setOnLongClickListener { val c = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty().filter { it.isDigit() || it in "+*#,;" }; if (c.isNotEmpty()) { typed = c.take(60); hits() }; true } }; shown = t
        val f = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; found = f
        val low = LinearLayout(this).apply { gravity = Gravity.CENTER; addView(iconButton(R.drawable.ic_plus, "Save to People") { save(typed) }, dp(72), dp(64)); addView(ImageView(context).apply { setImageResource(R.drawable.ic_phone); setColorFilter(-1); scaleType = ImageView.ScaleType.CENTER; background = pearl(Talk.GREEN, 36); contentDescription = "Call"; setOnClickListener { Pearl.tick(it); if (typed.isEmpty()) { typed = past.firstOrNull { p -> p.type == 2 }?.number.orEmpty(); hits() } else call(typed, typed, true) } }, LinearLayout.LayoutParams(dp(72), dp(72)).apply { setMargins(dp(28), 0, dp(28), 0) })
            addView(iconButton(R.drawable.ic_undo, "Delete") { typed = typed.dropLast(1); hits() }.apply { setOnLongClickListener { typed = ""; hits(); true } }, dp(72), dp(64)) }
        val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(12), 0, dp(12), dp(8)); addView(ScrollView(context).apply { addView(f); isVerticalScrollBarEnabled = false }, LinearLayout.LayoutParams(-1, 0, 1f)); addView(t, -1, -2); addView(keys({ k -> typed += k; hits(); special() }, { k -> speed(k) })); addView(low, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }) }; hits(); return r }
    private fun hits() { val f = found ?: return; if (tab != 1) return; shown?.text = if (typed.any { it in "*#,;" }) typed else Folks.pretty(this, typed); f.removeAllViews(); if (typed.isEmpty() || !P.b("t9")) return; val by = folk.associateBy { it.id }
        for (h in runCatching { Native.arr("strand.find", "q" to typed, "limit" to 4).objects() }.getOrDefault(emptyList())) { val x = by[h.getLong("id")] ?: continue; val n = (if (h.isNull("number")) x.numbers.firstOrNull() else x.numbers.getOrNull(h.getInt("number"))) ?: continue
            f.addView(Line2(this).apply { top(""); clear(); face(x.name, x.photo); val s = android.text.SpannableString(if (h.isNull("number")) x.name else Folks.pretty(context, n.first)); if (h.isNull("number")) runCatching { s.setSpan(android.text.style.ForegroundColorSpan(Pearl.look.accent), h.getInt("from"), h.getInt("to"), 0) }; text(if (h.isNull("number")) s else x.name, if (h.isNull("number")) Folks.pretty(context, n.first) else s); tap { call(n.first, x.name) } }) } }
    /** Codes that are answered at once, like the number of the phone itself. */
    private fun special() { val t = getSystemService(TelephonyManager::class.java); if (typed == "*#06#") { typed = ""; hits(); val n = runCatching { (0 until t.activeModemCount.coerceAtLeast(1)).mapNotNull { t.getImei(it) } }.getOrDefault(emptyList()); sheet("IMEI") { if (n.isEmpty()) text("This device has no IMEI, or does not tell it.") else n.forEach { i -> row(i, "Tap to copy", R.drawable.ic_copy) { copy(i) } } } } else if (typed.length > 8 && typed.startsWith("*#*#") && typed.endsWith("#*#*")) { runCatching { t.sendDialerSpecialCode(typed.drop(4).dropLast(4)) }; typed = ""; hits() } }
    /** Holding a number key calls who was put on it. Holding 1 is the voicemail, 0 the plus. */
    private fun speed(k: Char) { when (k) { '0' -> { typed += "+"; hits() }; '1' -> voicemail(); '*' -> { typed += ","; hits() }; '#' -> { typed += ";"; hits() }; else -> { val v = P.data("speed$k"); if (v == null) { note("Pick who is on $k"); asked = k; runCatching { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI), 2) }.onFailure { note("No app to pick a person") } } else call(v, Folks.who(this, v)?.name ?: v) } } }
    private var asked = ' '
    private fun voicemail() { runCatching { getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("voicemail", "", null), Bundle()) }.onFailure { note("No voicemail is set up") } }

    private fun which(x: Folk) { if (x.numbers.size == 1) call(x.numbers[0].first, x.name) else if (x.numbers.isEmpty()) note("No number is saved for ${x.name}") else sheet("Call ${x.name}") { d -> x.numbers.forEach { n -> row(Folks.pretty(context, n.first), n.second, R.drawable.ic_phone) { d.dismiss(); dial(n.first) } } } }
    private fun call(n: String, name: String, sure: Boolean = false) { if (!sure && P.b("ask_first")) confirm("Call $name?", Folks.pretty(this, n), "Call") { dial(n) } else { dial(n); if (sure) { typed = ""; hits() } } }
    private fun show(x: Folk) = go(Intent(Intent.ACTION_VIEW, x.uri))
    private fun about(p: Past) { val t = title(p); open(t) {
        if (!p.hidden) { row("Call", Folks.pretty(context, p.number), R.drawable.ic_phone) { dial(p.number) }; row("Write a message", icon = R.drawable.ic_chat) { message(p.number) }; row("Copy the number", icon = R.drawable.ic_copy) { copy(p.number) }; val f = folk.firstOrNull { x -> x.numbers.any { n -> android.telephony.PhoneNumberUtils.compare(n.first, p.number) } }; if (f != null) row("Open in People", icon = R.drawable.ic_person) { show(f) } else row("Save to People", icon = R.drawable.ic_plus) { save(p.number) }
            row("Note", Notes.of(p.number).ifEmpty { "Nothing written yet" }, R.drawable.ic_edit) { ask("Note about $t", "What was said", Notes.of(p.number)) { v -> Notes.keep(p.number, v); refresh() } }; val b = runCatching { BlockedNumberContract.isBlocked(this@Main, p.number) }.getOrDefault(false); row(if (b) "Unblock this number" else "Block this number", icon = R.drawable.ic_block) { if (b) { BlockedNumberContract.unblock(this@Main, p.number); refresh() } else block(p.number) { refresh() } } }
        head("Calls"); past.filter { it.number == p.number && it.hidden == p.hidden }.take(60).forEach { x -> row(how(x) + if (x.ids.size > 1) " (${x.ids.size})" else "", android.text.format.DateUtils.formatDateTime(context, x.time, 1 or 2 or 16), when { x.missed -> R.drawable.ic_missed; x.type == 2 -> R.drawable.ic_gone; else -> R.drawable.ic_come }, tint = if (x.missed) Talk.RED else Pearl.look.accent, f = null) }
        button("Delete these calls", false, R.drawable.ic_trash) { confirm("Delete the calls with $t?", "They cannot be brought back.", "Delete") { val ids = past.filter { it.number == p.number && it.hidden == p.hidden }.flatMap { it.ids }; ids.chunked(400).forEach { c -> contentResolver.delete(CallLog.Calls.CONTENT_URI, "_id IN (${c.joinToString(",")})", null) }; back(); load() } } } }
    private fun options(c: Col) = with(c) { settings(this); head("More"); acts("More", { when (it) { "x_blocked" -> R.drawable.ic_block; "x_clear" -> R.drawable.ic_trash; "x_role" -> R.drawable.ic_phone; "x_speed" -> R.drawable.ic_star; else -> R.drawable.ic_sliders } }, { if (it == "x_role") if (role()) "It is" else "It is not" else "" }) { k -> when (k) {
        "x_blocked" -> open("Blocked numbers") { val l = with(Folks) { runCatching { contentResolver.query(BlockedNumberContract.BlockedNumbers.CONTENT_URI, arrayOf("original_number"), null, null, null).each { it.getString(0) } }.getOrDefault(emptyList()) }; text(if (l.isEmpty()) "No number is blocked. Blocked numbers cannot call or write." else "They cannot call or write. Tap one to unblock it."); l.forEach { n -> row(Folks.pretty(context, n), Folks.who(context, n)?.name.orEmpty(), R.drawable.ic_block) { confirm("Unblock $n?", "It can call and write again.", "Unblock") { BlockedNumberContract.unblock(context, n); refresh() } } }; button("Block a number", false, R.drawable.ic_plus) { ask("Block a number", "The number", ok = "Block") { n -> if (n.isNotBlank()) block(n, false) { refresh() } } } }
        "x_speed" -> open("Quick dial") { text("Hold a number key on the keypad to call."); for (n in 2..9) { val v = P.data("speed$n"); row("Key $n", v?.let { "${Folks.who(context, it)?.name ?: ""} ${Folks.pretty(context, it)}".trim() } ?: "Nobody yet", R.drawable.ic_star) { ask("Who is on $n", "The number", v.orEmpty()) { x -> P.save("speed$n", x.trim().ifEmpty { null }); refresh() } } } }
        "x_clear" -> confirm("Clear the call list?", "All calls are taken out of the list. This cannot be undone.", "Clear") { runCatching { contentResolver.delete(CallLog.Calls.CONTENT_URI, null, null) }; load() }
        "x_role" -> if (role()) note("Calls is your phone app") else mine(); "x_sims" -> go(Intent(TelecomManager.ACTION_CHANGE_PHONE_ACCOUNTS)); "x_network" -> go(Intent(TelecomManager.ACTION_SHOW_CALL_SETTINGS)) } } }
}
/** A line without the list around it. */
private typealias Line2 = com.expstudio.atlarilic.kit.Line

/** The twelve keys. */
fun Activity.keys(f: (Char) -> Unit, hold: ((Char) -> Unit)? = null): View { val tone = if (P.b("tones")) runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_DTMF, 70) }.getOrNull() else null; val sub = listOf("", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ", "", "+", "")
    return LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; "123456789*0#".chunked(3).forEachIndexed { r, row -> addView(LinearLayout(context).apply { gravity = Gravity.CENTER; row.forEachIndexed { i, k -> addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(Pearl.look.line), pearl(Pearl.look.surface, 28), null); addView(label("$k", 26f)); val s = sub[r * 3 + i]; if (s.isNotEmpty()) addView(label(s, 10.5f, Pearl.look.muted)); contentDescription = when (k) { '*' -> "Star"; '#' -> "Hash"; else -> "$k" }; isFocusable = true
        setOnClickListener { if (P.b("buzz")) Pearl.tick(it); tone?.startTone(when (k) { '*' -> 10; '#' -> 11; else -> k - '0' }, 120); f(k) }; if (hold != null) setOnLongClickListener { Pearl.tick(it, true); hold(k); true } }, LinearLayout.LayoutParams(dp(98), dp(60)).apply { setMargins(dp(5), dp(4), dp(5), dp(4)) }) } }) } } }
fun Activity.dial(n: String) { runCatching { getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", n, null), Bundle()) }.onFailure { if (checkSelfPermission(May.CALL_PHONE) != 0) requestPermissions(arrayOf(May.CALL_PHONE), 1) else Toast.makeText(this, "This call could not be started", Toast.LENGTH_LONG).show() } }
fun Activity.message(n: String) = go(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", n, null)), "No app for messages")
fun Activity.save(n: String) = go(Intent(Intent.ACTION_INSERT, ContactsContract.Contacts.CONTENT_URI).apply { if (n.isNotEmpty()) putExtra(ContactsContract.Intents.Insert.PHONE, n) }, "No app for people")
fun Activity.block(n: String, ask: Boolean = true, f: () -> Unit) { val go = { runCatching { contentResolver.insert(BlockedNumberContract.BlockedNumbers.CONTENT_URI, ContentValues().apply { put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, n) }) }.onFailure { Toast.makeText(this, "Only the phone app can block numbers", Toast.LENGTH_LONG).show() }; f() }; if (ask) confirm("Block ${Folks.pretty(this, n)}?", "This number can no longer call or write to you. You can undo this under Options.", "Block") { go() } else go() }
fun Context.remind(n: String, name: String, min: Int) { val at = System.currentTimeMillis() + min * 60000L; val p = PendingIntent.getBroadcast(this, n.hashCode(), Intent(this, Press::class.java).setAction("remind").putExtra("n", n).putExtra("name", name), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT); val m = getSystemService(AlarmManager::class.java); if (Build.VERSION.SDK_INT < 31 || m.canScheduleExactAlarms()) m.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p) else m.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p); Toast.makeText(this, "I will remind you", Toast.LENGTH_SHORT).show() }
/** Notes about calls, kept on the phone only. */
object Notes { private fun key(n: String) = "note." + n.filter(Char::isDigit).takeLast(9); fun of(n: String) = P.data(key(n)).orEmpty(); fun keep(n: String, t: String) = P.save(key(n), t.trim().ifEmpty { null }) }
