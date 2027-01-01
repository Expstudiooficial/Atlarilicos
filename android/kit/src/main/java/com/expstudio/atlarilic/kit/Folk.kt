package com.expstudio.atlarilic.kit

import android.content.Context
import android.database.Cursor
import android.graphics.*
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds as Kinds
import android.view.View
import java.util.concurrent.Executors

/** One person in the address book, as the apps for calls, messages and people need it. */
class Folk(val id: Long, val key: String, val name: String, val photo: String?, val star: Boolean) {
    val numbers = ArrayList<Pair<String, String>>(); val mails = ArrayList<String>(); var more = ""; var often = 0
    val uri: Uri get() = ContactsContract.Contacts.getLookupUri(id, key)
    /** What the engine needs to look people up. */
    fun json() = mapOf("id" to id, "name" to name, "numbers" to numbers.map { it.first }, "mails" to mails, "more" to more, "often" to often, "star" to star)
}
object Folks {
    fun may(c: Context) = c.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == 0
    inline fun <T> Cursor?.each(f: (Cursor) -> T): List<T> { val o = ArrayList<T>(); this?.use { while (it.moveToNext()) o += f(it) }; return o }
    /** Everybody with a name, sorted the way the phone sorts them. Not for the main thread. */
    fun all(c: Context): List<Folk> {
        if (!may(c)) return emptyList(); val r = c.contentResolver; val o = LinkedHashMap<Long, Folk>()
        r.query(ContactsContract.Contacts.CONTENT_URI, arrayOf("_id", "lookup", "display_name", "photo_uri", "starred"), null, null, "sort_key").each { o[it.getLong(0)] = Folk(it.getLong(0), it.getString(1).orEmpty(), it.getString(2) ?: "No name", it.getString(3), it.getInt(4) != 0) }
        r.query(ContactsContract.Data.CONTENT_URI, arrayOf("contact_id", "mimetype", "data1", "data2", "data3", "data4"), "mimetype IN (?,?,?,?)", arrayOf(Kinds.Phone.CONTENT_ITEM_TYPE, Kinds.Email.CONTENT_ITEM_TYPE, Kinds.Organization.CONTENT_ITEM_TYPE, Kinds.Nickname.CONTENT_ITEM_TYPE), "is_super_primary DESC, is_primary DESC, _id").each {
            val f = o[it.getLong(0)]; val v = it.getString(2); if (f == null) return@each
            when (it.getString(1)) { Kinds.Phone.CONTENT_ITEM_TYPE -> if (v != null && f.numbers.none { n -> android.telephony.PhoneNumberUtils.compare(n.first, v) && n.first.length == v.length }) f.numbers += v to Kinds.Phone.getTypeLabel(c.resources, it.getInt(3), it.getString(4)).toString(); Kinds.Email.CONTENT_ITEM_TYPE -> if (v != null) f.mails += v; else -> f.more = listOf(f.more, v, if (it.getString(1) == Kinds.Organization.CONTENT_ITEM_TYPE) it.getString(5) else null).filter { s -> !s.isNullOrEmpty() }.joinToString(", ") }
        }
        return o.values.toList()
    }
    /** Who has this number. Uses the phone's own rules for which numbers are the same. */
    fun who(c: Context, number: String): Folk? = if (!may(c) || number.isBlank()) null else runCatching { c.contentResolver.query(Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)), arrayOf("contact_id", "lookup", "display_name", "photo_uri", "starred"), null, null, null).each { Folk(it.getLong(0), it.getString(1).orEmpty(), it.getString(2) ?: number, it.getString(3), it.getInt(4) != 0) }.firstOrNull() }.getOrNull()
    /** The way this country writes it. */
    fun pretty(c: Context, n: String): String { val land = c.getSystemService(android.telephony.TelephonyManager::class.java)?.networkCountryIso?.ifEmpty { null } ?: java.util.Locale.getDefault().country; return android.telephony.PhoneNumberUtils.formatNumber(n, land.uppercase())?.toString() ?: n }
    val COLORS = intArrayOf(0xFF0B6E78.toInt(), 0xFF2F6FDE.toInt(), 0xFF7A5BD0.toInt(), 0xFFB5478A.toInt(), 0xFFC4553A.toInt(), 0xFF9A7412.toInt(), 0xFF3E8A4A.toInt(), 0xFF4F6475.toInt())
}
/** A round picture, or the first letters on a colour that stays with the name. */
class Face(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private var name = ""; private var pic: Bitmap? = null; private var want: String? = null
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    /** An app has the shape of an app, a person is round. */
    var app = false
    fun show(n: String, photo: String?): Face { name = n; pic = photo?.let { seen.get(it) }; want = photo; invalidate(); if (photo != null && pic == null) pool.execute { if (want != photo) return@execute; val b = runCatching { (web?.takeIf { photo.startsWith("https://") }?.invoke(context, photo) ?: context.contentResolver.openInputStream(Uri.parse(photo))!!).use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 1 }) }?.let { val s = minOf(it.width, it.height); val k = Bitmap.createBitmap(it, (it.width - s) / 2, (it.height - s) / 2, s, s); if (s > 512) Bitmap.createScaledBitmap(k, 512, 512, true) else k } }.getOrNull() ?: return@execute; seen.put(photo, b); post { if (want == photo) { pic = b; invalidate() } } }; return this }
    override fun onDraw(c: Canvas) {
        val r = minOf(width, height) / 2f; val (x, y) = width / 2f to height / 2f; val b = pic
        if (b != null) { p.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(2 * r / b.width, 2 * r / b.height); postTranslate(x - r, y - r) }) }; if (app) c.drawRoundRect(x - r, y - r, x + r, y + r, r * .46f, r * .46f, p) else c.drawCircle(x, y, r, p); p.shader = null; return }
        val letters = name.split(' ', '-').filter { it.isNotEmpty() && it.first().isLetter() }.let { w -> if (w.isEmpty()) "" else if (w.size == 1) w[0].take(1) else w.first().take(1) + w.last().take(1) }.uppercase()
        p.color = Folks.COLORS[(name.hashCode() and 0x7fffffff) % Folks.COLORS.size]; if (app) c.drawRoundRect(x - r, y - r, x + r, y + r, r * .46f, r * .46f, p) else c.drawCircle(x, y, r, p); p.color = Color.WHITE
        if (letters.isEmpty()) { c.drawCircle(x, y - r * .22f, r * .27f, p); c.drawArc(x - r * .5f, y + r * .15f, x + r * .5f, y + r * 1.05f, 180f, 180f, true, p) } else { p.textSize = r * .8f; p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.create(Pearl.look.font, Typeface.BOLD); c.drawText(letters, x, y - (p.ascent() + p.descent()) / 2, p) }
    }
    companion object { /** How to get pictures from the web. Most apps never do. */ var web: ((Context, String) -> java.io.InputStream)? = null
        private val pool = Executors.newFixedThreadPool(4); private val seen = object : android.util.LruCache<String, Bitmap>(12 shl 20) { override fun sizeOf(k: String, v: Bitmap) = v.byteCount } }
}
