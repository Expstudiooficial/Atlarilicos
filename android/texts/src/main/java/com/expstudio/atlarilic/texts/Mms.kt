package com.expstudio.atlarilic.texts

import android.app.PendingIntent
import android.content.*
import android.graphics.*
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import com.expstudio.atlarilic.kit.*
import java.io.*

/** Picture messages. Android itself knows how to read and write their old format, and that code is used here: it has been in use for years. */
object Mms {
    private fun k(n: String): Class<*> = Class.forName("com.google.android.mms.pdu.$n")
    private fun Any.does(m: String, vararg a: Any?): Any? = javaClass.methods.first { it.name == m && it.parameterTypes.size == a.size && it.parameterTypes.zip(a).all { (t, v) -> v == null || t.kotlin.javaObjectType.isInstance(v) } }.invoke(this, *a)
    fun ready() = runCatching { k("PduParser"); k("PduComposer"); k("PduPersister"); true }.getOrDefault(false)
    private fun words(s: String) = k("EncodedStringValue").getConstructor(String::class.java).newInstance(s)
    private fun parse(b: ByteArray): Any? = k("PduParser").getConstructor(ByteArray::class.java, Boolean::class.javaPrimitiveType).newInstance(b, true).does("parse")
    /** The order of the arguments has changed between Android versions, their types have not. */
    private fun keep(c: Context, pdu: Any, box: Uri): Uri { val p = k("PduPersister").getMethod("getPduPersister", Context::class.java).invoke(null, c)!!; val m = p.javaClass.methods.first { it.name == "persist" }; val a = m.parameterTypes.map { t -> when { t == k("GenericPdu") -> pdu; t == Uri::class.java -> box; t == Int::class.javaPrimitiveType -> SubscriptionManager.getDefaultSmsSubscriptionId(); t == Boolean::class.javaPrimitiveType -> true; else -> null } }; return m.invoke(p, *a.toTypedArray()) as Uri }
    private fun bag(c: Context) = File(c.cacheDir, "bag").apply { mkdirs() }
    fun clean(c: Context, n: String?) { if (n != null) File(bag(c), File(n).name).delete() }
    private fun link(n: String) = Uri.parse("content://com.expstudio.atlarilic.texts.bag/$n")

    /** Small enough for the network, and turned the right way up. */
    private fun shrink(c: Context, u: Uri, max: Int): ByteArray { val type = c.contentResolver.getType(u).orEmpty(); val raw = c.contentResolver.openInputStream(u)!!.use { val o = ByteArrayOutputStream(); val b = ByteArray(1 shl 16); while (true) { val n = it.read(b); if (n < 0) break; o.write(b, 0, n); if (o.size() > 60 shl 20) throw EngineError("This picture is too big") }; o.toByteArray() }; if (type == "image/gif" && raw.size < max) return raw
        val s = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(raw, 0, raw.size, s); if (s.outWidth <= 0) throw EngineError("This picture cannot be opened"); var step = 1; while (maxOf(s.outWidth, s.outHeight) / step > 3200) step *= 2
        var b = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = step }) ?: throw EngineError("This picture cannot be opened"); val turn = when (runCatching { android.media.ExifInterface(ByteArrayInputStream(raw)).getAttributeInt("Orientation", 1) }.getOrDefault(1)) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }; if (turn != 0f) b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(turn) }, true)
        var side = 1600; var q = 85; while (true) { val f = side.toFloat() / maxOf(b.width, b.height); val x = if (f < 1) Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true) else b; val o = ByteArrayOutputStream(); x.compress(Bitmap.CompressFormat.JPEG, q, o); if (o.size() < max || side < 200) return o.toByteArray(); if (q > 60) q -= 12 else { side = side * 3 / 4; q = 80 } } }
    private fun part(type: String, name: String, data: ByteArray) = k("PduPart").getConstructor().newInstance().also { p -> p.does("setContentType", type.toByteArray()); p.does("setName", name.toByteArray()); p.does("setContentLocation", name.toByteArray()); p.does("setContentId", name.substringBefore('.').toByteArray()); if (type.startsWith("text")) p.does("setCharset", 106); p.does("setData", data) }
    fun send(c: Context, to: List<String>, text: String, pic: Uri?) {
        if (!ready()) throw EngineError("This phone cannot send picture messages"); val max = runCatching { Post.radio(c).carrierConfigValues.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE) }.getOrDefault(0).let { if (it > 50000) it else 300 * 1024 } - 8000 - text.length * 4
        val body = k("PduBody").getConstructor().newInstance(); val data = pic?.let { shrink(c, it, max) }; val gif = data != null && data.size > 3 && data[0] == 'G'.code.toByte() && data[1] == 'I'.code.toByte(); val file = if (gif) "picture.gif" else "picture.jpg"
        val smil = "<smil><head><layout><root-layout/><region id=\"Image\" fit=\"meet\" top=\"0\" left=\"0\" height=\"80%\" width=\"100%\"/><region id=\"Text\" top=\"80%\" left=\"0\" height=\"20%\" width=\"100%\"/></layout></head><body><par dur=\"8000ms\">" + (if (data != null) "<img src=\"$file\" region=\"Image\"/>" else "") + (if (text.isNotEmpty()) "<text src=\"text.txt\" region=\"Text\"/>" else "") + "</par></body></smil>"
        val add = { p: Any -> body.does("addPart", p) }; add(part("application/smil", "smil.xml", smil.toByteArray())); if (data != null) add(part(if (gif) "image/gif" else "image/jpeg", file, data)); if (text.isNotEmpty()) add(part("text/plain", "text.txt", text.toByteArray()))
        val req = k("SendReq").getConstructor().newInstance(); val many = java.lang.reflect.Array.newInstance(k("EncodedStringValue"), to.size); to.forEachIndexed { i, n -> java.lang.reflect.Array.set(many, i, words(n)) }; req.does("setTo", many); req.does("setBody", body); req.does("setDate", System.currentTimeMillis() / 1000); req.does("setMessageSize", (data?.size ?: 0).toLong() + text.length); req.does("setMessageClass", "personal".toByteArray()); req.does("setExpiry", 604800L); req.does("setPriority", 129); req.does("setDeliveryReport", 129); req.does("setReadReport", 129)
        val u = keep(c, req, Telephony.Mms.Outbox.CONTENT_URI); c.contentResolver.update(u, ContentValues().apply { put("read", 1); put("seen", 1); put("thread_id", Post.thread(c, to)) }, null, null); fire(c, req, u); Post.tell()
    }
    private fun fire(c: Context, req: Any, u: Uri) { val n = "out${System.nanoTime()}"; val bytes = k("PduComposer").getConstructor(Context::class.java, k("GenericPdu")).newInstance(c, req).does("make") as ByteArray; File(bag(c), n).writeBytes(bytes); lend(c, n); runCatching { Post.radio(c).sendMultimediaMessage(c, link(n), null, Bundle(), PendingIntent.getBroadcast(c, n.hashCode(), Intent(c, Done::class.java).setAction("mms_sent").setData(u).putExtra("file", n), PendingIntent.FLAG_MUTABLE)) }.onFailure { Post.state(c, u, 5) } }
    fun again(c: Context, n: Note) { if (n.state == "waiting") { val l = with(Folks) { c.contentResolver.query(n.uri, arrayOf("ct_l"), null, null, null).each { it.getString(0) } }.firstOrNull() ?: return; return get(c, l, n.uri) }; val p = k("PduPersister").getMethod("getPduPersister", Context::class.java).invoke(null, c)!!; val req = p.does("load", n.uri) ?: return; Post.state(c, n.uri, 4); fire(c, req, n.uri) }
    /** The phone network's own service fetches and sends the file, so it alone gets to open it. */
    private fun lend(c: Context, n: String) { for (p in listOf("com.android.mms.service", "com.android.phone")) runCatching { c.grantUriPermission(p, link(n), 3) } }

    fun push(c: Context, data: ByteArray) { val p = parse(data) ?: return; if (!k("NotificationInd").isInstance(p)) return; val u = keep(c, p, Telephony.Mms.Inbox.CONTENT_URI); val l = String(p.does("getContentLocation") as ByteArray); if (P.b("mms_auto")) get(c, l, u) else tell(c, u) }
    private fun get(c: Context, from: String, u: Uri) { val n = "in${System.nanoTime()}"; File(bag(c), n).createNewFile(); lend(c, n); runCatching { Post.radio(c).downloadMultimediaMessage(c, from, link(n), Bundle(), PendingIntent.getBroadcast(c, n.hashCode(), Intent(c, Done::class.java).setAction("mms_got").setData(u).putExtra("file", n), PendingIntent.FLAG_MUTABLE)) }.onFailure { tell(c, u) } }
    fun got(c: Context, n: String, old: Uri?, ok: Boolean) { val f = File(bag(c), File(n).name); val p = if (ok && f.length() in 1..(32L shl 20)) runCatching { parse(f.readBytes()) }.getOrNull() else null; f.delete(); if (p == null || !k("RetrieveConf").isInstance(p)) { old?.let { tell(c, it) }; return }; val u = keep(c, p, Telephony.Mms.Inbox.CONTENT_URI); c.contentResolver.update(u, ContentValues().apply { put("date", System.currentTimeMillis() / 1000); put("read", 0); put("seen", 0) }, null, null); old?.let { c.contentResolver.delete(it, null, null) }; tell(c, u) }
    private fun tell(c: Context, u: Uri) { val (id, t) = with(Folks) { c.contentResolver.query(u, arrayOf("_id", "thread_id"), null, null, null).each { it.getLong(0) to it.getLong(1) } }.firstOrNull() ?: return; val n = Post.notes(c, t).lastOrNull { it.mms && it.id == id } ?: return; Post.ring(c, t, n.from.ifEmpty { Post.talk(c, t)?.to?.firstOrNull().orEmpty() }, n.text.ifEmpty { if (n.pics.isNotEmpty()) "Sent a picture" else "Picture message" }, n.time) }
}
class Push : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { P.init(c); val d = i.getByteArrayExtra("data") ?: return; val p = goAsync(); Native.run({ Mms.push(c, d) }, { p.finish() }) { p.finish() } } }
/** Hands picture messages to Android's service for them, file by file. */
class Bag : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(u: Uri, m: String): ParcelFileDescriptor { val f = File(File(context!!.cacheDir, "bag"), File(u.lastPathSegment ?: throw FileNotFoundException()).name); if (!f.isFile) throw FileNotFoundException(); return ParcelFileDescriptor.open(f, ParcelFileDescriptor.parseMode(m)) }
    override fun getType(u: Uri) = "application/vnd.wap.mms-message"; override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = null; override fun insert(u: Uri, v: ContentValues?) = null; override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0; override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
