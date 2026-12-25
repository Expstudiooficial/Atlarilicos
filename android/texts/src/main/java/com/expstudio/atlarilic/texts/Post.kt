package com.expstudio.atlarilic.texts

import android.app.*
import android.content.*
import android.net.Uri
import android.os.*
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import com.expstudio.atlarilic.kit.*
import com.expstudio.atlarilic.kit.Folks.each
import org.json.JSONArray
import org.json.JSONObject

class Talk(val id: Long, val to: List<String>, val last: String, val time: Long, val unread: Int, val pic: Boolean) { var folk: List<Folk?> = emptyList(); fun name(c: Context) = to.mapIndexed { i, n -> folk.getOrNull(i)?.name ?: Folks.pretty(c, n) }.joinToString(", ").ifEmpty { "Unknown" }; val known get() = folk.any { it != null } }
class Note(val id: Long, val mms: Boolean, val from: String, val text: String, val time: Long, val mine: Boolean, val state: String, val pics: List<Pair<Uri, String>>) { val uri: Uri get() = if (mms) ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id) else ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id) }

/** The messages Android keeps for whichever app is the message app. */
object Post {
    val change = LinkedHashSet<() -> Unit>(); fun tell() { Native.ui.post { change.toList().forEach { it() } } }
    var open = 0L
    fun set(k: String): Set<Long> = P.data(k).orEmpty().split(',').mapNotNull { it.toLongOrNull() }.toSet()
    fun flip(k: String, id: Long): Boolean { val s = set(k); val on = id !in s; P.save(k, (if (on) s + id else s - id).joinToString(",")); return on }
    fun may(c: Context) = c.checkSelfPermission(android.Manifest.permission.READ_SMS) == 0
    fun default(c: Context) = if (android.os.Build.VERSION.SDK_INT >= 29) c.getSystemService(android.app.role.RoleManager::class.java).isRoleHeld(android.app.role.RoleManager.ROLE_SMS) else Telephony.Sms.getDefaultSmsPackage(c) == c.packageName

    fun talks(c: Context): List<Talk> { if (!may(c)) return emptyList(); val r = c.contentResolver
        val who = HashMap<Long, String>(); r.query(Uri.parse("content://mms-sms/canonical-addresses"), null, null, null, null).each { who[it.getLong(it.getColumnIndexOrThrow("_id"))] = it.getString(it.getColumnIndexOrThrow("address")).orEmpty() }
        val unread = HashMap<Long, Int>(); for (u in listOf(Telephony.Sms.CONTENT_URI, Telephony.Mms.CONTENT_URI)) r.query(u, arrayOf("thread_id"), if (u == Telephony.Sms.CONTENT_URI) "read=0 AND type=1" else "read=0 AND msg_box=1", null, null).each { unread.merge(it.getLong(0), 1, Int::plus) }
        val folk = HashMap<String, Folk?>(); return r.query(Uri.parse("content://mms-sms/conversations?simple=true"), arrayOf("_id", "date", "recipient_ids", "snippet", "message_count", "has_attachment"), "message_count>0", null, "date DESC").each { val to = it.getString(2).orEmpty().split(' ').mapNotNull { n -> n.toLongOrNull()?.let(who::get) }; Talk(it.getLong(0), to, it.getString(3).orEmpty(), it.getLong(1), unread[it.getLong(0)] ?: 0, it.getInt(5) != 0).apply { this.folk = to.map { n -> folk.getOrPut(n) { Folks.who(c, n) } } } } }
    fun talk(c: Context, id: Long) = talks(c).firstOrNull { it.id == id }
    fun notes(c: Context, id: Long, limit: Int = 400): List<Note> { if (!may(c)) return emptyList(); val r = c.contentResolver; val o = ArrayList<Note>()
        r.query(Telephony.Sms.CONTENT_URI, arrayOf("_id", "address", "body", "date", "type", "status"), "thread_id=? AND type!=3", arrayOf("$id"), "date DESC LIMIT $limit").each { val t = it.getInt(4); o += Note(it.getLong(0), false, it.getString(1).orEmpty(), it.getString(2).orEmpty(), it.getLong(3), t != 1, when { t == 1 -> ""; t == 5 -> "failed"; t == 4 || t == 6 -> "sending"; it.getInt(5) == 0 -> "arrived"; else -> "sent" }, emptyList()) }
        r.query(Telephony.Mms.CONTENT_URI, arrayOf("_id", "date", "msg_box", "m_type", "sub"), "thread_id=? AND msg_box!=3", arrayOf("$id"), "date DESC LIMIT $limit").each { val m = it.getLong(0); val box = it.getInt(2); val text = StringBuilder(it.getString(4)?.let { s -> runCatching { String(s.toByteArray(Charsets.ISO_8859_1)) }.getOrDefault(s) }?.let { s -> if (s.isBlank() || s.equals("NoSubject", true)) "" else "$s\n" }.orEmpty()); val pics = ArrayList<Pair<Uri, String>>()
            r.query(Uri.parse("content://mms/part"), arrayOf("_id", "ct", "text", "_data"), "mid=?", arrayOf("$m"), "seq").each { p -> val ct = p.getString(1).orEmpty(); val u = Uri.parse("content://mms/part/${p.getLong(0)}"); if (ct == "text/plain") text.append(p.getString(2) ?: runCatching { r.openInputStream(u)!!.use { s -> s.reader().readText() } }.getOrDefault("")) else if (ct != "application/smil") pics += u to ct }
            val from = if (box == 1) r.query(Uri.parse("content://mms/$m/addr"), arrayOf("address"), "type=137", null, null).each { a -> a.getString(0).orEmpty() }.firstOrNull().orEmpty() else ""
            o += Note(m, true, from, if (it.getInt(3) == 130) "A picture message is waiting. Tap to get it." else text.toString().trim(), it.getLong(1) * 1000, box != 1, when (box) { 1 -> if (it.getInt(3) == 130) "waiting" else ""; 5 -> "failed"; 4 -> "sending"; else -> "sent" }, pics) }
        return o.sortedBy { it.time } }
    fun find(c: Context, q: String): List<Triple<Long, Note, String>> = c.contentResolver.query(Telephony.Sms.CONTENT_URI, arrayOf("_id", "address", "body", "date", "type", "thread_id"), "body LIKE ? ESCAPE '!'", arrayOf("%" + q.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%"), "date DESC LIMIT 80").each { Triple(it.getLong(5), Note(it.getLong(0), false, it.getString(1).orEmpty(), it.getString(2).orEmpty(), it.getLong(3), it.getInt(4) != 1, "", emptyList()), Folks.who(c, it.getString(1).orEmpty())?.name ?: Folks.pretty(c, it.getString(1).orEmpty())) }
    fun read(c: Context, id: Long) { val v = ContentValues().apply { put("read", 1); put("seen", 1) }; runCatching { c.contentResolver.update(Telephony.Sms.CONTENT_URI, v, "thread_id=? AND read=0", arrayOf("$id")); c.contentResolver.update(Telephony.Mms.CONTENT_URI, v, "thread_id=? AND read=0", arrayOf("$id")) }; c.getSystemService(NotificationManager::class.java).cancel(id.toInt()) }
    fun drop(c: Context, id: Long) { c.contentResolver.delete(ContentUris.withAppendedId(Uri.parse("content://mms-sms/conversations"), id), null, null); for (k in listOf("pinned", "muted", "archived")) if (id in set(k)) flip(k, id); P.save("draft$id", null) }
    fun thread(c: Context, to: List<String>) = Telephony.Threads.getOrCreateThreadId(c, to.toSet())
    @Suppress("DEPRECATION") fun radio(c: Context, sub: Int = SubscriptionManager.getDefaultSmsSubscriptionId()): SmsManager = if (Build.VERSION.SDK_INT >= 31) c.getSystemService(SmsManager::class.java).let { if (sub >= 0) it.createForSubscriptionId(sub) else it } else if (sub >= 0) SmsManager.getSmsManagerForSubscriptionId(sub) else SmsManager.getDefault()

    /** Writes the message down first, then sends it, so it is never lost without a trace. */
    fun send(c: Context, to: List<String>, text: String, pic: Uri? = null) {
        if (pic != null || to.size > 1 && P.b("group")) return Mms.send(c, to, text, pic)
        for (n in to) { val v = ContentValues().apply { put("address", n); put("body", text); put("date", System.currentTimeMillis()); put("read", 1); put("seen", 1); put("type", 4); put("thread_id", thread(c, listOf(n))); if (P.b("arrived")) put("status", 32) }; val u = c.contentResolver.insert(Telephony.Sms.CONTENT_URI, v) ?: throw EngineError("Texts has to be the message app to send"); fire(c, n, text, u) }
        tell()
    }
    private fun fire(c: Context, n: String, text: String, u: Uri) { val m = radio(c); val parts = m.divideMessage(text); fun p(a: String, i: Int) = PendingIntent.getBroadcast(c, i, Intent(c, Done::class.java).setAction(a).setData(u).putExtra("last", i == parts.size - 1), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching { m.sendMultipartTextMessage(n, null, parts, ArrayList(parts.indices.map { p("sent", it) }), if (P.b("arrived")) ArrayList(parts.indices.map { p("arrived", it) }) else null) }.onFailure { state(c, u, 5) } }
    fun again(c: Context, n: Note) { if (n.mms) { Mms.again(c, n); return }; val to = c.contentResolver.query(n.uri, arrayOf("address"), null, null, null).each { it.getString(0) }.firstOrNull() ?: return; state(c, n.uri, 4); fire(c, to, n.text, n.uri); tell() }
    fun state(c: Context, u: Uri, t: Int) { runCatching { c.contentResolver.update(u, ContentValues().apply { put(if ("mms" in u.toString()) "msg_box" else "type", t) }, null, null) }; tell() }

    /** Shows what came in, with an answer field and, for codes, one tap to copy. */
    fun ring(c: Context, thread: Long, from: String, text: String, time: Long) {
        if (thread == open) { read(c, thread); return tell() }; tell(); if (thread in set("muted")) return; val m = c.getSystemService(NotificationManager::class.java); m.createNotificationChannel(NotificationChannel("messages", "Messages", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) })
        val f = Folks.who(c, from); val name = f?.name ?: Folks.pretty(c, from); fun act(a: String, x: Intent.() -> Unit = {}) = PendingIntent.getBroadcast(c, (a + thread).hashCode(), Intent(c, Done::class.java).setAction(a).putExtra("thread", thread).putExtra("to", from).apply(x), (if (a == "reply") PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE) or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = Notification.Builder(c, "messages").setSmallIcon(R.drawable.ic_chat).setColor(0xFF0B7F9A.toInt()).setAutoCancel(true).setCategory(Notification.CATEGORY_MESSAGE).setWhen(time).setShowWhen(true).setGroup("messages").setContentIntent(PendingIntent.getActivity(c, thread.toInt(), Intent(c, Main::class.java).setAction("open").putExtra("thread", thread), PendingIntent.FLAG_IMMUTABLE))
        if (P.b("private")) { b.setContentTitle("New message").setContentText("Open Texts to read it") } else { val code = runCatching { Native.ask("strand.code", "text" to text) as? String }.getOrNull()
            if (Build.VERSION.SDK_INT >= 28) { val old = m.activeNotifications.firstOrNull { it.id == thread.toInt() }?.let { @Suppress("DEPRECATION") it.notification.extras.getParcelableArray(Notification.EXTRA_MESSAGES) }?.let { Notification.MessagingStyle.Message.getMessagesFromBundleArray(it) }.orEmpty(); val p = Person.Builder().setName(name).setKey(from).build(); val s = Notification.MessagingStyle(Person.Builder().setName("Me").build()); old.takeLast(5).forEach { s.addMessage(it) }; s.addMessage(text, time, p); b.style = s } else b.setContentTitle(name).setContentText(text)
            if (code != null && P.b("codes")) b.addAction(Notification.Action.Builder(null, "Copy $code", act("copy") { putExtra("code", code) }).build()); if (from.any(Char::isDigit) && from.none(Char::isLetter)) b.addAction(Notification.Action.Builder(null, "Answer", act("reply")).addRemoteInput(RemoteInput.Builder("text").setLabel("Answer").build()).setAllowGeneratedReplies(true).build()); b.addAction(Notification.Action.Builder(null, "Mark as read", act("read")).build()) }
        m.notify(thread.toInt(), b.build())
    }
    /** Codes nobody needs any more, if the user wants them gone. */
    fun tidy(c: Context) { if (!P.b("codes_go") || !default(c)) return; val now = System.currentTimeMillis(); c.contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI, arrayOf("_id", "body"), "read=1 AND date<? AND date>?", arrayOf("${now - 86400000L}", "${now - 30 * 86400000L}"), null).each { it.getLong(0) to it.getString(1).orEmpty() }.forEach { (id, t) -> if (runCatching { Native.ask("strand.code", "text" to t) is String }.getOrDefault(false)) c.contentResolver.delete(ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id), null, null) } }
}
/** Messages that go out later, also after a restart. */
object Later {
    fun all(): List<JSONObject> = runCatching { JSONArray(P.data("later") ?: "[]").objects() }.getOrDefault(emptyList())
    private fun keep(l: List<JSONObject>) = P.save("later", JSONArray(l).toString())
    fun add(c: Context, to: List<String>, text: String, at: Long, thread: Long) { keep(all() + JSONObject().put("id", System.nanoTime()).put("to", JSONArray(to)).put("text", text).put("at", at).put("thread", thread)); plan(c); Post.tell() }
    fun drop(id: Long): JSONObject? { val x = all().firstOrNull { it.getLong("id") == id }; keep(all().filter { it.getLong("id") != id }); Post.tell(); return x }
    @Synchronized fun due(c: Context) { val now = System.currentTimeMillis(); val (go, stay) = all().partition { it.getLong("at") <= now + 500 }; keep(stay); go.forEach { runCatching { Post.send(c, it.getJSONArray("to").strings(), it.getString("text")) } }; plan(c); if (go.isNotEmpty()) Post.tell() }
    fun plan(c: Context) { val at = all().minOfOrNull { it.getLong("at") } ?: return; val wait = at - System.currentTimeMillis(); if (wait < 30000) { val a = c.applicationContext; Native.ui.postDelayed({ Native.run({ due(a) }) {} }, wait.coerceAtLeast(0) + 50) }
        val p = PendingIntent.getBroadcast(c, 7, Intent(c, Done::class.java).setAction("due"), PendingIntent.FLAG_IMMUTABLE); val m = c.getSystemService(AlarmManager::class.java); if (Build.VERSION.SDK_INT < 31 || m.canScheduleExactAlarms()) m.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.coerceAtLeast(System.currentTimeMillis() + 1000), p) else m.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p) }
}
private fun BroadcastReceiver.work(c: Context, f: () -> Unit) { P.init(c); val p = goAsync(); Native.run({ f() }, { p.finish() }) { p.finish() } }
class Arrive : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = work(c) {
    val l = Telephony.Sms.Intents.getMessagesFromIntent(i).filterNotNull(); if (l.isEmpty()) return@work; val from = l[0].displayOriginatingAddress ?: "Unknown"; val text = l.joinToString("") { it.displayMessageBody.orEmpty() }; val now = System.currentTimeMillis(); val t = Post.thread(c, listOf(from))
    c.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, ContentValues().apply { put("address", from); put("body", text); put("date", now); put("date_sent", l[0].timestampMillis); put("read", 0); put("seen", 0); put("thread_id", t); put("sub_id", i.getIntExtra("android.telephony.extra.SUBSCRIPTION_INDEX", i.getIntExtra("subscription", -1))); l[0].serviceCenterAddress?.let { put("service_center", it) } })
    if (t in Post.set("archived")) Post.flip("archived", t); Post.ring(c, t, from, text, now); Post.tidy(c) } }
/** What became of a message, and the buttons in the notification. */
class Done : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { val ok = resultCode == Activity.RESULT_OK; val th = i.getLongExtra("thread", 0); work(c) { when (i.action) {
    "sent" -> i.data?.let { u -> if (!ok) { Post.state(c, u, 5); lost(c) } else if (i.getBooleanExtra("last", true) && c.contentResolver.query(u, arrayOf("type"), null, null, null).each { it.getInt(0) }.firstOrNull() != 5) Post.state(c, u, 2) }
    "arrived" -> i.data?.let { u -> c.contentResolver.update(u, ContentValues().apply { put("status", 0) }, null, null); Post.tell() }
    "mms_sent" -> i.data?.let { u -> Post.state(c, u, if (ok) 2 else 5); if (!ok) lost(c); Mms.clean(c, i.getStringExtra("file")) }; "mms_got" -> Mms.got(c, i.getStringExtra("file").orEmpty(), i.data, ok)
    "read" -> Post.read(c, th).also { Post.tell() }; "copy" -> { Native.ui.post { c.copy(i.getStringExtra("code").orEmpty()) }; Post.read(c, th) }; "due" -> Later.due(c)
    "reply" -> { val t = RemoteInput.getResultsFromIntent(i)?.getCharSequence("text")?.toString().orEmpty(); if (t.isNotBlank()) Post.send(c, Post.talk(c, th)?.to ?: listOf(i.getStringExtra("to")!!), t); Post.read(c, th) } } } }
    private fun lost(c: Context) = notify(c, 3, "A message was not sent", "Open Texts to try again", R.drawable.ic_warn, Main::class.java) }
class Up : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_BOOT_COMPLETED) work(c) { Later.due(c); Post.tidy(c) } } }
class Answer : IntentService("answer") { @Deprecated("Deprecated in Java") override fun onHandleIntent(i: Intent?) { P.init(this); val to = i?.data?.schemeSpecificPart?.substringBefore('?')?.split(',', ';')?.filter { it.isNotBlank() } ?: return; val t = i.getStringExtra(Intent.EXTRA_TEXT) ?: return; if (i.action == "android.intent.action.RESPOND_VIA_MESSAGE") runCatching { Post.send(this, to, t) } } }
