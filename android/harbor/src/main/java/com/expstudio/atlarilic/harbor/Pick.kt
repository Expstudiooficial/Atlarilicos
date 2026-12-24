package com.expstudio.atlarilic.harbor

import android.content.*
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.*
import com.expstudio.atlarilic.kit.*
import java.io.File

/** Another app wants to open a file, save one, or use a folder: the same explorer, and the answer goes to that app. */
class Pick : Main() {
    override val picking = true
    private val saves by lazy { intent.action == Intent.ACTION_CREATE_DOCUMENT }; private val tree by lazy { intent.action == Intent.ACTION_OPEN_DOCUMENT_TREE }
    override val plain get() = saves || tree
    override val many get() = !plain && intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
    override val hint get() = if (saves) "Open the folder where the file should go." else if (tree) "Open the folder that ${who()} may use." else "Tap a file to give it to ${who()}."
    private var typed: String? = null; private var name: EditText? = null; private var where: TextView? = null
    private val wanted by lazy { runCatching { intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList() }.getOrNull()?.filterNotNull()?.takeIf { it.isNotEmpty() } ?: listOf(intent.type ?: "*/*") }
    private fun who() = callingPackage?.let { p -> runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString() }.getOrNull() } ?: "the app that asked"

    override fun onCreate(b: Bundle?) { typed = b?.getString("typed"); super.onCreate(b); if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true) }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putString("typed", typed) }
    /** The folder the app would like, or the one that was used last. */
    override fun first(): String {
        @Suppress("DEPRECATION") val at = runCatching { val u = intent.getParcelableExtra<Uri>(DocumentsContract.EXTRA_INITIAL_URI)!!; require(u.authority == Docs.OWN || u.authority == "com.android.externalstorage.documents")
            Docs.file(if (DocumentsContract.isDocumentUri(this, u) || !DocumentsContract.isTreeUri(u)) DocumentsContract.getDocumentId(u) else DocumentsContract.getTreeDocumentId(u)).let { if (it.isDirectory) it else it.parentFile!! }.path }.getOrNull()
        return at ?: if (saves) P.data("saved_in")?.takeIf { File(it).isDirectory } ?: "$home/Download".also { File(it).mkdirs() } else if (tree) home else ""
    }
    /** What the asking app can open. Folders always show, and so do files of a kind that Android has no name for. */
    override fun fits(name: String): Boolean { if (plain) return saves; val m = Files.mime(name); return m == "application/octet-stream" || wanted.any { it == "*/*" || it == m || it.endsWith("/*") && m.startsWith(it.dropLast(1)) } }
    override fun hand(ps: List<String>) {
        if (saves) { name?.setText(File(ps[0]).name); return }; val f = ps.map(::File).filter { it.isFile }; if (tree || f.isEmpty()) return note("Choose a file, not a folder")
        val u = runCatching { f.map(Docs::uri) }.getOrElse { return note("This file is gone") }
        // An app that only wants a copy may read it. One that opens a file to work on it may also change it, and come back to it later.
        give(Intent().apply { if (u.size == 1) setDataAndType(u[0], Files.mime(f[0].name)); clipData = ClipData("Files", arrayOf("*/*"), ClipData.Item(u[0])).apply { u.drop(1).forEach { addItem(ClipData.Item(it)) } } }, if (intent.action == Intent.ACTION_OPEN_DOCUMENT) ALL else Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    private fun give(i: Intent, flags: Int) { setResult(RESULT_OK, i.addFlags(flags)); finish() }

    // --- the bar below: a name and Save, or the folder and Allow ---
    private fun to() = File(pane()?.dir?.ifEmpty { null } ?: "$home/Download")
    private fun said(f: File) = if (f.path == home) "Phone storage" else f.path.removePrefix("$home/").removePrefix("/storage/")
    override fun under(): View? { if (!plain) return null; val l = Pearl.look
        return LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = pearl(l.surface, 24); setPadding(dp(16), dp(10), dp(12), dp(12))
            addView(label("", 13f, l.muted).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.START }.also { where = it }, -1, -2)
            addView(LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL
                if (saves) addView(EditText(context).apply { setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; imeOptions = EditorInfo.IME_ACTION_DONE; hint = "Name of the file"; setHintTextColor(l.muted); setTextColor(l.ink); typeface = l.font; textSize = 16f * l.textScale; background = pearl(l.raised, 16); setPadding(dp(14), dp(11), dp(14), dp(11))
                    setText(typed ?: Docs.clean(intent.getStringExtra(Intent.EXTRA_TITLE) ?: "File")); typed = text.toString(); addTextChangedListener(object : TextWatcher { override fun afterTextChanged(s: Editable) { typed = s.toString() }; override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} })
                    setOnFocusChangeListener { _, on -> if (on) post { val dot = text.lastIndexOf('.'); setSelection(0, if (dot > 0) dot else text.length) } }; setOnEditorActionListener { _, _, k -> if (k == null || k.action == KeyEvent.ACTION_DOWN) save(); true } }.also { name = it }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(label(if (saves) "Save" else "Use this folder", 16f, l.onAccent, true).apply { gravity = Gravity.CENTER; background = pearl(l.accent, 24); setPadding(dp(24), 0, dp(24), 0); isFocusable = true; setOnClickListener { Pearl.tick(it); if (saves) save() else allow() } }, LinearLayout.LayoutParams(if (saves) -2 else -1, dp(48)).apply { if (saves) marginStart = dp(10) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }) }.also { said() } }
    override fun said() { where?.text = if (saves) "Save in ${said(to())}" else "For ${who()}: " + if (pane()?.dir.isNullOrEmpty()) "no folder open" else said(to()) }
    private fun save() {
        val t = name?.text?.toString()?.trim().orEmpty(); if (t.isEmpty()) return note("Type a name first"); val n = Docs.clean(t).let { if ('.' in it) it else Docs.ending(it, intent.type) }; val f = File(to(), n)
        if (f.isDirectory) return note("A folder already has this name")
        if (f.exists()) sheet("$n is there already") { d -> text("In ${said(to())}. Replacing it cannot be undone."); button("Keep both") { d.dismiss(); make(Docs.free(f)) }; button("Replace it", false) { d.dismiss(); make(f) }; button("Cancel", false) { d.dismiss() } } else make(f)
    }
    private fun make(f: File) = Native.run({ if (!f.exists() && !runCatching { f.createNewFile() }.getOrDefault(false)) throw EngineError("Nothing can be saved in this folder. Choose another one"); Docs.uri(f) }, ::note) { u -> P.save("saved_in", f.parent); give(Intent().setData(u), ALL) }
    private fun allow() {
        val d = pane()?.dir.orEmpty(); if (d.isEmpty()) return note("Open the folder first"); val f = File(d).canonicalFile
        if (!Docs.whole(f)) return note("No app gets all of ${said(f)}. Open a folder inside it, or make one")
        confirm("Let ${who()} use ${f.name}?", "It can see, change and delete everything in this folder.", "Allow") { give(Intent().setData(DocumentsContract.buildTreeDocumentUri(Docs.OWN, Docs.id(f))), ALL or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION) }
    }

    // --- other places files can come from ---
    override fun others(c: Col) {
        if (!plain && Build.VERSION.SDK_INT >= 33 && wanted.all { it.startsWith("image/") || it.startsWith("video/") }) c.row("Photos and videos", "All of them, newest first", R.drawable.ic_image) {
            pass(Intent(MediaStore.ACTION_PICK_IMAGES).apply { if (wanted.size == 1) type = wanted[0]; if (many) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, minOf(100, MediaStore.getPickImagesMaxLimit())) }) }
        val apps = packageManager.queryIntentContentProviders(Intent(DocumentsContract.PROVIDER_INTERFACE), 0).map { it.providerInfo }.filter { it.packageName != packageName && !it.packageName.startsWith("com.android.") }.map { it.applicationInfo.loadLabel(packageManager).toString() }.distinct()
        val old = packageManager.queryIntentActivities(Intent(intent.action).apply { if (!tree) { type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE) } }, 0).map { it.activityInfo }.firstOrNull { it.packageName.endsWith(".documentsui") && it.name.endsWith(".PickActivity") }
        if (apps.isNotEmpty() && old != null) c.row("Other apps", apps.joinToString(", "), R.drawable.ic_app) { pass(Intent(intent.action).setClassName(old.packageName, old.name).apply { if (!tree) { type = intent.type ?: "*/*"; addCategory(Intent.CATEGORY_OPENABLE); putExtra(Intent.EXTRA_MIME_TYPES, wanted.toTypedArray()); putExtra(Intent.EXTRA_ALLOW_MULTIPLE, many) }; if (saves) putExtra(Intent.EXTRA_TITLE, typed) }) }
    }
    private fun pass(i: Intent) = runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT)); finish() }.onFailure { note("This place cannot be opened") }
    private companion object { const val ALL = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION }
}
