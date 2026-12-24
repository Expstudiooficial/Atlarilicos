package com.expstudio.atlarilic.harbor

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import com.expstudio.atlarilic.kit.*
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Leaving should be as easy as arriving: one ZIP file in formats that every other phone and computer understands.
 * This lives in Files because Files has no right to use the internet: what it reads here cannot leave the phone by itself.
 */
class Move : Screen() {
    private val s get() = this
    private val setup by lazy { intent.getStringExtra("setup") }
    override fun onRequestPermissionsResult(q: Int, p: Array<String>, r: IntArray) { super.onRequestPermissionsResult(q, p, r); if (q == 8) pick() }
    @Deprecated("Deprecated in Java") override fun onActivityResult(q: Int, r: Int, d: Intent?) { @Suppress("DEPRECATION") super.onActivityResult(q, r, d); if (q == 9 && r == RESULT_OK) d?.data?.let(::write) }
    private class Part(val key: String, val title: String, val note: String, val needs: String?)
    private val parts = listOf(
        Part("contacts", "Contacts", "One .vcf file for iPhone, Android, Google and Outlook", Manifest.permission.READ_CONTACTS), Part("sms", "Text messages", "A page to read and a file for SMS Backup & Restore", Manifest.permission.READ_SMS), Part("calls", "Call history", "A table", Manifest.permission.READ_CALL_LOG),
        Part("calendar", "Calendar", "One .ics file for every calendar app", Manifest.permission.READ_CALENDAR), Part("apps", "My apps", "The install files and a list with links to the stores", null), Part("setup", "My Atlarilic setup", "For coming back", null))
    override fun home() = Page("Move to another phone") {
        text("Take everything with you, to an iPhone, another Android or a computer. Nothing is sent anywhere: you get one file and choose where it goes.")
        val off = P.data("moveOff")?.split(',').orEmpty().toMutableSet()
        for (p in parts) if (p.key != "setup" || setup != null) switch(p.title, p.note, p.key !in off) { if (it) off -= p.key else off += p.key; P.save("moveOff", off.joinToString(",")) }
        button("Make the file", icon = R.drawable.ic_archive) { val want = parts.filter { it.key !in off && (it.key != "setup" || setup != null) }; val ask = want.mapNotNull { it.needs }.filter { s.checkSelfPermission(it) != 0 }; if (ask.isNotEmpty()) s.requestPermissions(ask.toTypedArray(), 8); else pick() }
        head("Photos, videos and other files"); text("They are ordinary files. Connect the phone to a computer with a cable and copy the folders DCIM, Pictures, Movies, Music, Documents and Download, or use Server to copy them over Wi-Fi.")
        row("Copy over Wi-Fi", "Opens Server", R.drawable.ic_server) { s.packageManager.getLaunchIntentForPackage("com.expstudio.atlarilic.beacon")?.let(s::startActivity) }
        head("Going back to the old system"); text("On a PC, close Atlarilic OS and delete it from Settings, Apps, or just delete the program and the folder AtlarilicOS in your AppData, Local folder. Nothing else on the PC was changed.\n\nOn a phone, first make the file above. Then put the maker's own system back: Google phones at flash.android.com, Samsung with Smart Switch or Odin, others with the tool from their maker. That erases the phone.")
        row("Step by step", icon = R.drawable.ic_globe) { s.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Expstudiooficial/Atlarilicos#going-back"))) }
        row("Erase this phone", "Android's own page for it", R.drawable.ic_trash, tint = Pearl.look.danger) { runCatching { s.startActivity(Intent("com.android.settings.action.FACTORY_RESET")) }.recoverCatching { s.startActivity(Intent("android.settings.PRIVACY_SETTINGS")) }.onFailure { s.note("Open Android's own pages and look for Reset") } }
    }
    fun pick() { @Suppress("DEPRECATION") s.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip").putExtra(Intent.EXTRA_TITLE, "my-phone-${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}.zip"), 9) }

    fun write(u: Uri) {
        lateinit var line: android.widget.TextView; var stop = false; val d = s.sheet("Making the file") { line = text("Starting"); text("Keep this open.") }; d.setOnDismissListener { stop = true }
        val off = P.data("moveOff")?.split(',').orEmpty(); val said = ArrayList<String>()
        Native.run({ ZipOutputStream(s.contentResolver.openOutputStream(u, "w")!!.buffered(1 shl 16)).use { z ->
            for (p in parts) if (p.key !in off && !stop && (p.key != "setup" || setup != null)) { s.runOnUiThread { line.text = p.title }
                if (p.needs != null && s.checkSelfPermission(p.needs) != 0) { said += "${p.title}: not allowed"; continue }
                said += "${p.title}: " + runCatching { when (p.key) { "contacts" -> contacts(z); "sms" -> sms(z); "calls" -> calls(z); "calendar" -> calendar(z); "apps" -> apps(z) { t -> s.runOnUiThread { line.text = t }; !stop }; else -> { z.file("atlarilic-setup.json", setup!!); "saved" } } }.getOrElse { "did not work (${it.message})" } }
            z.file("HOW TO USE THIS.html", guide(said)); if (stop) throw EngineError("Stopped") } }, { d.setOnDismissListener(null); d.dismiss(); s.note(it) }) { d.setOnDismissListener(null); d.dismiss(); s.sheet("Your file is ready") { e -> said.forEach { row(it, icon = R.drawable.ic_check, tint = Pearl.look.good, f = null) }; text("Open \"HOW TO USE THIS.html\" inside it for the next steps. It holds private things, so keep it somewhere safe."); button("Done") { e.dismiss() } } }
    }
    private fun ZipOutputStream.file(n: String, t: String) { putNextEntry(ZipEntry(n)); write(t.toByteArray()); closeEntry() }
    private fun contacts(z: ZipOutputStream): String {
        val keys = ArrayList<String>(); s.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts.LOOKUP_KEY), null, null, null)?.use { while (it.moveToNext()) keys += it.getString(0) }
        z.putNextEntry(ZipEntry("contacts.vcf")); for (k in keys) runCatching { s.contentResolver.openAssetFileDescriptor(Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_VCARD_URI, k), "r")!!.createInputStream().use { it.copyTo(z) } }; z.closeEntry(); return count(keys.size, "contact")
    }
    private fun esc(t: String?) = (t ?: "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun xml(t: String?) = esc(t).replace("\n", "&#10;").replace(Regex("[\\u0000-\\u0008\\u000b\\u000c\\u000e-\\u001f]"), "")
    private fun sms(z: ZipOutputStream): String {
        class M(val who: String, val at: Long, val type: Int, val body: String, val read: Int); val l = ArrayList<M>()
        s.contentResolver.query(Telephony.Sms.CONTENT_URI, arrayOf("address", "date", "type", "body", "read"), null, null, "date ASC")?.use { while (it.moveToNext()) l += M(it.getString(0) ?: "", it.getLong(1), it.getInt(2), it.getString(3) ?: "", it.getInt(4)) }
        z.putNextEntry(ZipEntry("messages/sms-backup-restore.xml")); z.put("<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>\n<smses count=\"${l.size}\">\n"); for (m in l) z.put("<sms protocol=\"0\" address=\"${xml(m.who)}\" date=\"${m.at}\" type=\"${m.type}\" subject=\"null\" body=\"${xml(m.body)}\" toa=\"null\" sc_toa=\"null\" service_center=\"null\" read=\"${m.read}\" status=\"-1\" locked=\"0\" />\n"); z.put("</smses>\n"); z.closeEntry()
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US); z.putNextEntry(ZipEntry("messages/messages.html")); z.put("<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'><title>Messages</title><style>body{font:16px sans-serif;max-width:640px;margin:20px auto;padding:0 12px;background:#f4f7f8}p{background:#fff;padding:10px 14px;border-radius:16px;width:fit-content;max-width:80%;white-space:pre-wrap}p.me{background:#0b6e78;color:#fff;margin-left:auto}small{display:block;opacity:.6}</style>")
        for ((who, ms) in l.groupBy { it.who }) { z.put("<h2>${esc(who)}</h2>"); for (m in ms) z.put("<p${if (m.type == 2) " class=me" else ""}>${esc(m.body)}<small>${f.format(Date(m.at))}</small></p>") }; z.closeEntry(); return count(l.size, "message")
    }
    private fun OutputStream.put(t: String) = write(t.toByteArray())
    /** For tables. A leading sign would make a spreadsheet run the text as a formula. */
    private fun cell(t: String?) = "\"" + (t ?: "").let { if (it.firstOrNull() in listOf('=', '+', '-', '@') && !it.matches(Regex("\\+?[0-9 ]+"))) "'$it" else it }.replace("\"", "\"\"") + "\""
    private fun calls(z: ZipOutputStream): String {
        var n = 0; val f = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US); z.putNextEntry(ZipEntry("calls.csv")); z.put("number,name,when,kind,seconds\n")
        s.contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf("number", "name", "date", "type", "duration"), null, null, "date DESC")?.use { while (it.moveToNext()) { n++; z.put(listOf(cell(it.getString(0)), cell(it.getString(1)), f.format(Date(it.getLong(2))), mapOf(1 to "incoming", 2 to "outgoing", 3 to "missed", 5 to "declined")[it.getInt(3)] ?: "other", it.getLong(4)).joinToString(",") + "\n") } }; z.closeEntry(); return count(n, "call")
    }
    private fun calendar(z: ZipOutputStream): String {
        var n = 0; val utc = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }; val d = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }; fun t(x: String?) = (x ?: "").replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "").replace(",", "\\,").replace(";", "\\;")
        z.putNextEntry(ZipEntry("calendar.ics")); z.put("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Exp_Studio//Atlarilic OS//EN\r\n")
        s.contentResolver.query(CalendarContract.Events.CONTENT_URI, arrayOf("_id", "title", "description", "eventLocation", "dtstart", "dtend", "allDay", "rrule", "duration"), "deleted=0", null, null)?.use { q -> while (q.moveToNext()) { n++; val all = q.getInt(6) == 1; val f = if (all) d else utc; val k = if (all) ";VALUE=DATE:" else ":"
            z.put("BEGIN:VEVENT\r\nUID:${q.getLong(0)}@atlarilic\r\nDTSTAMP:${utc.format(Date())}\r\nDTSTART$k${f.format(Date(q.getLong(4)))}\r\n"); if (!q.isNull(5)) z.put("DTEND$k${f.format(Date(q.getLong(5)))}\r\n") else q.getString(8)?.let { z.put("DURATION:$it\r\n") }
            q.getString(7)?.takeIf { it.isNotEmpty() }?.let { z.put("RRULE:$it\r\n") }; z.put("SUMMARY:${t(q.getString(1))}\r\n"); q.getString(2)?.let { z.put("DESCRIPTION:${t(it)}\r\n") }; q.getString(3)?.let { z.put("LOCATION:${t(it)}\r\n") }; z.put("END:VEVENT\r\n") } }
        z.put("END:VCALENDAR\r\n"); z.closeEntry(); return count(n, "event")
    }
    private fun apps(z: ZipOutputStream, go: (String) -> Boolean): String {
        val pm = s.packageManager; val l = pm.getInstalledApplications(0).filter { it.flags and 1 == 0 }.sortedBy { it.loadLabel(pm).toString().lowercase() }; val t = StringBuilder("<!doctype html><meta charset=utf-8><title>My apps</title><style>body{font:16px sans-serif;max-width:640px;margin:20px auto}</style><h1>My apps</h1><ul>")
        z.setLevel(0); var n = 0
        for (a in l) { val name = a.loadLabel(pm).toString(); if (!go(name)) break; n++; t.append("<li>${esc(name)} <a href=\"https://play.google.com/store/apps/details?id=${a.packageName}\">Android</a> <a href=\"https://www.apple.com/us/search/${Uri.encode(name)}?src=globalnav\">iPhone</a>")
            val files = listOf(a.sourceDir) + a.splitSourceDirs.orEmpty(); for (f in files) runCatching { val clean = name.replace(Regex("[^\\w. -]"), "_").take(60); z.putNextEntry(ZipEntry("apps/" + if (files.size == 1) "$clean.apk" else "$clean/${File(f).name}")); File(f).inputStream().use { it.copyTo(z) }; z.closeEntry() } }
        z.setLevel(6); z.file("apps/list.html", "$t</ul>"); return count(n, "app")
    }
    private fun guide(said: List<String>) = """<!doctype html><html lang=en><meta charset=utf-8><meta name=viewport content="width=device-width"><title>How to use this</title><style>body{font:17px/1.55 sans-serif;max-width:680px;margin:30px auto;padding:0 16px;color:#182634;background:#f6f8fa}h2{margin-top:1.6em}li{margin:.4em 0}</style>
<h1>Your phone in one file</h1><ul>${said.joinToString("") { "<li>" + esc(it) }}</ul>
<h2>To another Android</h2><ol><li><b>Contacts:</b> open <code>contacts.vcf</code> on the new phone and choose Contacts.<li><b>Calendar:</b> on a computer, open calendar.google.com, Settings, Import, and pick <code>calendar.ics</code>.<li><b>Messages:</b> install "SMS Backup &amp; Restore", choose Restore and pick <code>messages/sms-backup-restore.xml</code>.<li><b>Apps:</b> open <code>apps/list.html</code> and tap the links, or open the .apk files. A folder with several .apk files needs an installer for split apps.</ol>
<h2>To an iPhone</h2><ol><li><b>Contacts:</b> send <code>contacts.vcf</code> to yourself by mail, open it on the iPhone and tap Add All.<li><b>Calendar:</b> do the same with <code>calendar.ics</code>.<li><b>Messages:</b> an iPhone cannot take them in, but <code>messages/messages.html</code> opens in any browser.<li><b>Apps:</b> <code>apps/list.html</code> has a link for each one.</ol>
<h2>Coming back to Atlarilic OS</h2><p>Open Control, Load a setup, and pick <code>atlarilic-setup.json</code>.</p></html>"""
}
