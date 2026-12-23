package com.expstudio.atlarilic.harbor

import android.content.*
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/** Lends single files to other apps, only when Harbor hands them the address. */
class Files : ContentProvider() {
    override fun onCreate() = true
    private fun file(u: Uri): File {
        val f = File(u.path ?: "").canonicalFile
        // Never lend anything outside shared storage, such as Harbor's own settings.
        val ok = f.path.startsWith("/storage/") || f.path.startsWith(Environment.getExternalStorageDirectory().canonicalPath + "/")
        if (!ok || !f.isFile) throw FileNotFoundException(u.toString()); return f
    }
    override fun openFile(u: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.parseMode(mode))
    override fun getType(u: Uri) = mime(u.lastPathSegment ?: "")
    override fun query(u: Uri, p: Array<String>?, a: String?, b: Array<String>?, c: String?): Cursor { val f = file(u); val cols = p ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE); return MatrixCursor(cols).apply { addRow(cols.map { when (it) { OpenableColumns.DISPLAY_NAME -> f.name; OpenableColumns.SIZE -> f.length(); else -> null } }) } }
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, a: String?, b: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, a: String?, b: Array<String>?) = 0
    companion object {
        fun mime(n: String): String = MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
        fun uri(path: String): Uri = Uri.Builder().scheme("content").authority("com.expstudio.atlarilic.harbor.files").path(path).build()
    }
}
