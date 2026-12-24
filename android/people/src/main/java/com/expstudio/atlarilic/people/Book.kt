package com.expstudio.atlarilic.people

import android.content.*
import android.graphics.*
import android.net.Uri
import android.provider.ContactsContract as C
import android.provider.ContactsContract.CommonDataKinds as K
import com.expstudio.atlarilic.kit.*
import com.expstudio.atlarilic.kit.Folks.each
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** One thing that is known about a person. [id] is 0 for a new one. */
class Fact(var id: Long, val mime: String, var value: String, var type: Int, var label: String, val more: MutableMap<String, String?> = HashMap())
class Someone(val id: Long, val key: String, val name: String, val photo: String?, val star: Boolean, val raws: List<Triple<Long, String?, String?>>, val facts: List<Fact>, val tone: String?, val mute: Boolean) {
    val uri: Uri get() = C.Contacts.getLookupUri(id, key); fun of(m: String) = facts.filter { it.mime == m && it.value.isNotBlank() }
    fun birthday() = facts.firstOrNull { it.mime == K.Event.CONTENT_ITEM_TYPE && it.type == K.Event.TYPE_BIRTHDAY }?.value.orEmpty()
}
/** The address book of Android, which every app shares. */
object Book {
    const val PHONE = K.Phone.CONTENT_ITEM_TYPE; const val MAIL = K.Email.CONTENT_ITEM_TYPE; const val PLACE = K.StructuredPostal.CONTENT_ITEM_TYPE; const val SITE = K.Website.CONTENT_ITEM_TYPE; const val FIRM = K.Organization.CONTENT_ITEM_TYPE; const val NOTE = K.Note.CONTENT_ITEM_TYPE; const val NAME = K.StructuredName.CONTENT_ITEM_TYPE; const val DAY = K.Event.CONTENT_ITEM_TYPE; const val PHOTO = K.Photo.CONTENT_ITEM_TYPE
    private val COLS = arrayOf("_id", "mimetype", "data1", "data2", "data3", "data4", "raw_contact_id", "is_super_primary")
    fun load(c: Context, u: Uri): Someone? { val r = c.contentResolver; val look = when { C.AUTHORITY != u.authority -> return null; "raw_contacts" in u.pathSegments -> C.RawContacts.getContactLookupUri(r, u); "data" in u.pathSegments -> C.Data.getContactLookupUri(r, u); else -> C.Contacts.lookupContact(r, u) ?: u } ?: return null
        return r.query(look, arrayOf("_id", "lookup", "display_name", "photo_uri", "starred", "custom_ringtone", "send_to_voicemail"), null, null, null).each { x -> val id = x.getLong(0); Someone(id, x.getString(1).orEmpty(), x.getString(2) ?: "No name", x.getString(3), x.getInt(4) != 0, r.query(C.RawContacts.CONTENT_URI, arrayOf("_id", "account_name", "account_type"), "contact_id=? AND deleted=0", arrayOf("$id"), "_id").each { Triple(it.getLong(0), it.getString(1), it.getString(2)) },
            r.query(C.Data.CONTENT_URI, COLS, "contact_id=? AND mimetype!=?", arrayOf("$id", PHOTO), "is_super_primary DESC, _id").each { val m = it.getString(1).orEmpty(); val t = it.getString(3)?.toIntOrNull() ?: 0; val l = it.getString(4); Fact(it.getLong(0), m, it.getString(2).orEmpty(), t, when (m) { PHONE -> K.Phone.getTypeLabel(c.resources, t, l).toString(); MAIL -> K.Email.getTypeLabel(c.resources, t, l).toString(); PLACE -> K.StructuredPostal.getTypeLabel(c.resources, t, l).toString(); else -> "" }, hashMapOf("raw" to it.getString(6), "2" to it.getString(3), "3" to l, "4" to it.getString(5), "main" to it.getString(7))) }, x.getString(5), x.getInt(6) != 0) }.firstOrNull() }
    /** Places new people can be saved: the accounts that already hold some, and the phone itself. */
    fun homes(c: Context): List<Pair<String?, String?>> = (c.contentResolver.query(C.RawContacts.CONTENT_URI, arrayOf("DISTINCT account_name", "account_type"), "deleted=0", null, null).runCatching { each { it.getString(0) to it.getString(1) } }.getOrDefault(emptyList()) + c.contentResolver.query(C.Settings.CONTENT_URI, arrayOf("account_name", "account_type"), null, null, null).runCatching { each { it.getString(0) to it.getString(1) } }.getOrDefault(emptyList())).filter { it.second != null && "sim" !in it.second!!.lowercase() }.distinct() + (null to null)
    fun home(): Pair<String?, String?> = P.data("home")?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { it.getString("n") to it.getString("t") } ?: (null to null)
    private fun data(raw: Long?, m: String): ContentProviderOperation.Builder { val b = ContentProviderOperation.newInsert(C.Data.CONTENT_URI).withValue("mimetype", m); return if (raw == null) b.withValueBackReference("raw_contact_id", 0) else b.withValue("raw_contact_id", raw) }

    /** Saves what changed and leaves alone what this app does not show, such as entries of messengers. */
    fun save(c: Context, old: Someone?, first: String, last: String, facts: List<Fact>, photo: ByteArray?, noPhoto: Boolean): Uri {
        val r = c.contentResolver; val ops = ArrayList<ContentProviderOperation>(); val raw = old?.raws?.firstOrNull()?.first
        if (raw == null) { val (n, t) = home(); ops += ContentProviderOperation.newInsert(C.RawContacts.CONTENT_URI).withValue("account_name", n).withValue("account_type", t).build() }
        val name = old?.facts?.firstOrNull { it.mime == NAME }; if (name == null) { if (first.isNotBlank() || last.isNotBlank()) ops += data(raw, NAME).withValue("data2", first.trim()).withValue("data3", last.trim()).build() } else if (first.trim() != name.more["2"].orEmpty() || last.trim() != name.more["3"].orEmpty()) ops += ContentProviderOperation.newUpdate(ContentUris.withAppendedId(C.Data.CONTENT_URI, name.id)).withValue("data1", "$first $last".trim()).withValue("data2", first.trim()).withValue("data3", last.trim()).withValue("data4", null).withValue("data5", null).withValue("data6", null).build()
        val keep = facts.map { it.id }.toSet(); for (f in old?.facts.orEmpty()) if (f.mime in listOf(PHONE, MAIL, PLACE, SITE, FIRM, NOTE, DAY) && f.id !in keep && (f.mime != DAY || f.type == K.Event.TYPE_BIRTHDAY)) ops += ContentProviderOperation.newDelete(ContentUris.withAppendedId(C.Data.CONTENT_URI, f.id)).build()
        for (f in facts) { if (f.value.isBlank() && f.more["4"].isNullOrBlank()) { if (f.id != 0L) ops += ContentProviderOperation.newDelete(ContentUris.withAppendedId(C.Data.CONTENT_URI, f.id)).build(); continue }; val b = if (f.id == 0L) data(raw, f.mime) else ContentProviderOperation.newUpdate(ContentUris.withAppendedId(C.Data.CONTENT_URI, f.id)); b.withValue("data1", f.value.trim()); if (f.mime in listOf(PHONE, MAIL, PLACE, DAY)) b.withValue("data2", f.type); if (f.mime == FIRM) b.withValue("data4", f.more["4"]); ops += b.build() }
        if (photo != null || noPhoto) { if (raw != null) ops += ContentProviderOperation.newDelete(C.Data.CONTENT_URI).withSelection("raw_contact_id=? AND mimetype=?", arrayOf("$raw", PHOTO)).build(); if (photo != null) ops += data(raw, PHOTO).withValue("data15", photo).withValue("is_super_primary", 1).build() }
        if (ops.isEmpty()) return old!!.uri; val o = r.applyBatch(C.AUTHORITY, ops); val id = raw ?: ContentUris.parseId(o[0].uri!!); return C.RawContacts.getContactLookupUri(r, ContentUris.withAppendedId(C.RawContacts.CONTENT_URI, id)) ?: throw EngineError("This person could not be saved")
    }
    fun set(c: Context, s: Someone, k: String, v: Any?) { c.contentResolver.update(ContentUris.withAppendedId(C.Contacts.CONTENT_URI, s.id), ContentValues().apply { when (v) { is Int -> put(k, v); null -> putNull(k); else -> put(k, v.toString()) } }, null, null) }
    fun main(c: Context, f: Fact) { c.contentResolver.update(ContentUris.withAppendedId(C.Data.CONTENT_URI, f.id), ContentValues().apply { put("is_primary", 1); put("is_super_primary", 1) }, null, null) }
    fun drop(c: Context, u: Uri) { c.contentResolver.delete(u, null, null) }
    /** Joins entries into one person. They stay as they are inside, so this can be taken back. */
    fun join(c: Context, ids: List<Long>, together: Boolean = true) { val raws = ids.flatMap { id -> c.contentResolver.query(C.RawContacts.CONTENT_URI, arrayOf("_id"), "contact_id=? AND deleted=0", arrayOf("$id"), null).each { it.getLong(0) } }; val ops = ArrayList<ContentProviderOperation>(); for (i in raws.indices) for (j in i + 1 until raws.size) ops += ContentProviderOperation.newUpdate(C.AggregationExceptions.CONTENT_URI).withValue("type", if (together) C.AggregationExceptions.TYPE_KEEP_TOGETHER else C.AggregationExceptions.TYPE_KEEP_SEPARATE).withValue("raw_contact_id1", raws[i]).withValue("raw_contact_id2", raws[j]).build(); ops.chunked(400).forEach { c.contentResolver.applyBatch(C.AUTHORITY, ArrayList(it)) } }
    /** The square middle of a picture, small enough for the address book. */
    fun face(c: Context, u: Uri): ByteArray { val raw = c.contentResolver.openInputStream(u)!!.use { it.readBytes() }; val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(raw, 0, raw.size, o); var s = 1; while (minOf(o.outWidth, o.outHeight) / s > 1500) s *= 2; val b = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = s }) ?: throw EngineError("This picture cannot be opened"); val turn = when (runCatching { android.media.ExifInterface(raw.inputStream()).getAttributeInt("Orientation", 1) }.getOrDefault(1)) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }; val k = minOf(b.width, b.height); val f = 720f / k; val x = Bitmap.createBitmap(b, (b.width - k) / 2, (b.height - k) / 2, k, k, Matrix().apply { postScale(f, f); postRotate(turn) }, true); return ByteArrayOutputStream().also { x.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray() }

    fun card(c: Context, s: Someone, photo: Boolean = true): JSONObject { fun kind(f: Fact) = when { f.mime == PHONE && f.type == K.Phone.TYPE_MOBILE || f.mime == MAIL && f.type == K.Email.TYPE_MOBILE -> "mobile"; f.mime == PHONE && f.type == K.Phone.TYPE_WORK || f.mime != PHONE && f.type == 2 -> "work"; f.type == 1 -> "home"; else -> "other" }
        fun l(m: String) = org.json.JSONArray(s.of(m).map { JSONObject().put("kind", kind(it)).put("value", it.value) })
        val n = s.facts.firstOrNull { it.mime == NAME }; val o = s.facts.firstOrNull { it.mime == FIRM }
        return JSONObject().put("name", s.name).put("first", n?.more?.get("2").orEmpty()).put("last", n?.more?.get("3").orEmpty()).put("numbers", l(PHONE)).put("mails", l(MAIL)).put("places", l(PLACE)).put("sites", org.json.JSONArray(s.of(SITE).map { it.value })).put("firm", o?.value.orEmpty()).put("job", o?.more?.get("4").orEmpty()).put("birthday", s.birthday()).put("note", s.of(NOTE).firstOrNull()?.value.orEmpty())
            .put("photo", if (photo && s.photo != null) runCatching { android.util.Base64.encodeToString(face(c, Uri.parse(s.photo)), android.util.Base64.NO_WRAP) }.getOrDefault("") else "") }
    fun cards(c: Context, l: List<JSONObject>) = Native.ask("strand.cards_make", "cards" to org.json.JSONArray(l)) as String
    /** Brings contact cards in. The ones that are here already, with the same name and number, are left out. */
    fun bring(c: Context, l: List<JSONObject>): Int { val have = Folks.all(c).flatMap { f -> f.numbers.map { (f.name.lowercase() to it.first.filter(Char::isDigit).takeLast(8)) } + (f.name.lowercase() to "") }.toSet(); var n = 0
        for (k in l) { val num = k.getJSONArray("numbers").objects(); val name = k.getString("name"); if (if (num.isEmpty()) (name.lowercase() to "") in have else num.all { (name.lowercase() to it.getString("value").filter(Char::isDigit).takeLast(8)) in have }) continue
            fun t(m: String, s: String) = when (s) { "mobile" -> if (m == PHONE) 2 else if (m == MAIL) 4 else 3; "work" -> if (m == PHONE) 3 else 2; "home" -> 1; else -> if (m == PHONE) 7 else 3 }
            val f = ArrayList<Fact>(); for ((key, m) in listOf("numbers" to PHONE, "mails" to MAIL, "places" to PLACE)) k.getJSONArray(key).objects().forEach { f += Fact(0, m, it.getString("value"), t(m, it.getString("kind")), "") }; k.getJSONArray("sites").strings().forEach { f += Fact(0, SITE, it, 0, "") }; if (k.getString("firm").isNotEmpty() || k.getString("job").isNotEmpty()) f += Fact(0, FIRM, k.getString("firm"), 1, "", hashMapOf("4" to k.getString("job"))); if (k.getString("note").isNotEmpty()) f += Fact(0, NOTE, k.getString("note"), 0, ""); if (k.getString("birthday").isNotEmpty()) f += Fact(0, DAY, k.getString("birthday"), K.Event.TYPE_BIRTHDAY, "")
            val (a, b) = k.getString("first") to k.getString("last"); save(c, null, if (a.isEmpty() && b.isEmpty()) name else a, b, f, runCatching { k.getString("photo").ifEmpty { null }?.let { android.util.Base64.decode(it, 0) } }.getOrNull(), false); n++ }; return n }
}
/** Gives contact cards to the app the user shares them with. */
class Lend : ContentProvider() {
    override fun onCreate() = true
    private fun file(u: Uri) = java.io.File(java.io.File(context!!.cacheDir, "cards"), java.io.File(u.lastPathSegment ?: "x").name).also { if (!it.isFile) throw java.io.FileNotFoundException() }
    override fun openFile(u: Uri, m: String) = android.os.ParcelFileDescriptor.open(file(u), android.os.ParcelFileDescriptor.MODE_READ_ONLY)!!
    override fun getType(u: Uri) = "text/x-vcard"
    override fun query(u: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?) = android.database.MatrixCursor(arrayOf("_display_name", "_size")).apply { val f = file(u); addRow(arrayOf(f.name, f.length())) }
    override fun insert(u: Uri, v: ContentValues?) = null; override fun delete(u: Uri, s: String?, a: Array<out String>?) = 0; override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}
