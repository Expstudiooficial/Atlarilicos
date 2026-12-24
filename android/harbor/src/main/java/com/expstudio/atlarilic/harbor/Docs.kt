package com.expstudio.atlarilic.harbor

import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/**
 * The phone's folders for apps that asked for a file or a folder and were given one by the user. Android checks before every call
 * that the app was given this file, or a folder around it. Nobody else gets in.
 */
class Docs : DocumentsProvider() {
    override fun onCreate() = true
    /** Nothing to show in Android's own list: it has the same folders already. */
    override fun queryRoots(p: Array<String>?): Cursor = MatrixCursor(p ?: arrayOf(DocumentsContract.Root.COLUMN_ROOT_ID))
    override fun queryDocument(id: String, p: Array<String>?): Cursor = MatrixCursor(p ?: COLUMNS).also { line(it, file(id)) }
    override fun queryChildDocuments(id: String, p: Array<String>?, sort: String?): Cursor = MatrixCursor(p ?: COLUMNS).also { c -> file(id).listFiles()?.forEach { line(c, it) } }
    override fun getDocumentType(id: String) = kind(file(id))
    override fun isChildDocument(parent: String, id: String) = runCatching { val a = file(parent).path; val b = file(id).path; b == a || b.startsWith("$a/") }.getOrDefault(false)
    // "w" alone would leave the end of a longer old file behind the new one.
    override fun openDocument(id: String, mode: String, s: CancellationSignal?): ParcelFileDescriptor = ParcelFileDescriptor.open(file(id), ParcelFileDescriptor.parseMode(if (mode == "w") "wt" else mode))
    override fun createDocument(parent: String, mime: String, name: String): String {
        val d = file(parent); if (!d.isDirectory) throw FileNotFoundException(parent); val f = free(File(d, if (mime == Document.MIME_TYPE_DIR) clean(name) else ending(clean(name), mime)))
        if (!(if (mime == Document.MIME_TYPE_DIR) f.mkdir() else f.createNewFile())) throw IllegalStateException("${f.name} could not be created"); return id(f)
    }
    override fun deleteDocument(id: String) { val f = file(id); if (id.endsWith(":") || !f.deleteRecursively()) throw IllegalStateException("${f.name} could not be deleted"); revokeDocumentPermission(id) }
    override fun renameDocument(id: String, name: String): String { val f = file(id); val to = File(f.parentFile, clean(name)); if (id.endsWith(":") || to.exists() || !f.renameTo(to)) throw IllegalStateException("${f.name} could not be renamed"); return id(to) }

    private fun kind(f: File) = if (f.isDirectory) Document.MIME_TYPE_DIR else Files.mime(f.name)
    private fun line(c: MatrixCursor, f: File) { val dir = f.isDirectory; val r = c.newRow()
        for (k in c.columnNames) r.add(when (k) { Document.COLUMN_DOCUMENT_ID -> id(f); Document.COLUMN_DISPLAY_NAME -> f.name; Document.COLUMN_MIME_TYPE -> kind(f); Document.COLUMN_LAST_MODIFIED -> f.lastModified(); Document.COLUMN_SIZE -> if (dir) null else f.length()
            Document.COLUMN_FLAGS -> Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME or (if (dir) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE) or (if (dir && !whole(f)) Document.FLAG_DIR_BLOCKS_OPEN_DOCUMENT_TREE else 0); else -> null }) }

    companion object {
        const val OWN = "com.expstudio.atlarilic.harbor.documents"
        private val COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS, Document.COLUMN_SIZE)
        private val home: String get() = Environment.getExternalStorageDirectory().canonicalPath
        /** "primary:Download/a.txt" or "1A2B-3C4D:a.txt", the same names Android uses. */
        fun file(id: String): File {
            val at = id.indexOf(':'); val v = if (at > 0) id.substring(0, at) else ""; val top = if (v == "primary") home else if (Regex("[0-9A-Za-z]+-[0-9A-Za-z-]+").matches(v)) "/storage/$v" else throw FileNotFoundException(id)
            val f = File(top, id.substring(at + 1)).canonicalFile; if (f.path != top && !f.path.startsWith("$top/") || !f.exists()) throw FileNotFoundException(id); return f
        }
        fun id(f: File): String { val p = f.path; val h = home; if (p == h) return "primary:"; if (p.startsWith("$h/")) return "primary:" + p.substring(h.length + 1); val (v, rest) = (p.removePrefix("/storage/") + "/").split("/", limit = 2); return "$v:" + rest.trimEnd('/') }
        fun uri(f: File): Uri = DocumentsContract.buildDocumentUri(OWN, id(f.canonicalFile))
        /** Like Android itself, no app gets everything at once: not a whole storage, not Downloads, not the folders of other apps. */
        fun whole(f: File): Boolean { val i = id(f).lowercase(); return !i.endsWith(":") && i != "primary:download" && !i.substringAfter(':').let { it == "android" || it.startsWith("android/") } }
        fun clean(n: String): String = n.map { if (it.code < 32 || it.code == 127 || it in "\"*/:<>?\\|") '_' else it }.joinToString("").trim().let { if (it.all { c -> c == '.' }) "" else it }.let { t -> var s = t; while (s.toByteArray().size > 240) s = s.dropLast(1); s }.ifEmpty { "File" }
        /** Adds the ending that belongs to this kind of file, if the name has none that fits. */
        fun ending(n: String, mime: String?): String { val e = n.substringAfterLast('.', "").lowercase(); val m = MimeTypeMap.getSingleton(); val want = mime?.takeIf { it != "application/octet-stream" }?.let { m.getExtensionFromMimeType(it) } ?: return n; return if (e == want || e.isNotEmpty() && m.getMimeTypeFromExtension(e) == mime) n else "$n.$want" }
        fun free(f: File): File { if (!f.exists()) return f; val e = f.extension.let { if (it.isEmpty() || f.nameWithoutExtension.isEmpty()) "" else ".$it" }; val b = f.name.removeSuffix(e); return generateSequence(1) { it + 1 }.map { File(f.parentFile, "$b ($it)$e") }.first { !it.exists() } }
    }
}
