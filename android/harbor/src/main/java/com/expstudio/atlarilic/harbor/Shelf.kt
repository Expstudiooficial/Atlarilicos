package com.expstudio.atlarilic.harbor

import android.view.*
import android.widget.*
import com.expstudio.atlarilic.kit.*
import java.io.File

/** A tray for files. Drop things on it from any folder or app, go somewhere else, and pull them out again, all at once or one by one. */
class Shelf(private val a: Main) : LinearLayout(a) {
    companion object {
        fun all() = P.data("shelf")?.split('\n')?.filter { it.isNotEmpty() && File(it).exists() } ?: emptyList()
        fun save(l: List<String>) = P.save("shelf", l.distinct().take(500).joinToString("\n"))
    }
    private val l = Pearl.look; private var over = false
    init { orientation = VERTICAL; setPadding(a.dp(12), a.dp(6), a.dp(12), a.dp(8)); draw()
        setOnDragListener { _, e -> when (e.action) {
            DragEvent.ACTION_DRAG_STARTED -> { over = true; draw() }; DragEvent.ACTION_DRAG_ENDED -> { over = false; post { draw() } }
            DragEvent.ACTION_DROP -> { val own = e.localState as? Drag; if (own != null) { if (own.from != "shelf") add(own.paths) } else a.take(e, File(a.home, "Download/Shelf").path) { add(it) } } }; true } }
    fun add(p: List<String>) { save(all() + p); draw(); a.note("On the shelf: ${count(all().size, "item")}") }
    fun draw() {
        removeAllViews(); val x = all(); visibility = if (x.isEmpty() && !over || !P.b("shelf_on")) { if (over && P.b("shelf_on")) View.VISIBLE else View.GONE } else View.VISIBLE; if (visibility == View.GONE) return
        val box = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; background = a.pearl(if (over) l.soft else l.raised, 26); setPadding(a.dp(8), a.dp(6), a.dp(6), a.dp(6)); minimumHeight = a.dp(60) }; addView(box, -1, -2)
        if (x.isEmpty()) { box.addView(a.label("Drop here to carry it along", 15f, l.ink).apply { gravity = Gravity.CENTER }, LayoutParams(0, -2, 1f)); return }
        val line = LinearLayout(a); for (p in x) line.addView(ImageView(a).apply { val k = kind(p); setImageResource(ICON[k] ?: R.drawable.ic_file); setColorFilter(l.accent); setPadding(a.dp(6), a.dp(6), a.dp(6), a.dp(6)); contentDescription = File(p).name; if (k in setOf("image", "video", "app")) Thumbs.show(this, p, k, a.dp(44), File(p).lastModified())
            setOnClickListener { a.sheet(File(p).name) { d -> text(File(p).parent ?: ""); row("Open its folder", icon = R.drawable.ic_folder) { d.dismiss(); a.pane()?.go(File(p).parent!!) }; row("Take it off the shelf", icon = R.drawable.ic_close) { d.dismiss(); save(all() - p); draw() } } }
            setOnLongClickListener { a.lift(it, listOf(p), "shelf"); true } }, LayoutParams(a.dp(48), a.dp(48)))
        box.addView(HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(line) }, LayoutParams(0, -2, 1f))
        box.addView(a.label("${x.size}", 15f, l.onAccent, true).apply { gravity = Gravity.CENTER; background = a.pearl(l.accent, 20); contentDescription = "Shelf with ${count(x.size, "item")}. Hold to drag all of them"; setOnClickListener { menu() }; setOnLongClickListener { a.lift(it, all(), "shelf"); true } }, LayoutParams(a.dp(46), a.dp(40)))
    }
    private fun menu() = a.sheet("Shelf") { d -> val x = all(); val to = a.pane()?.dir.orEmpty(); text("Hold the number and drag to put everything somewhere, or use these.")
        if (to.isNotEmpty()) { row("Move everything here", File(to).name, R.drawable.ic_cut) { d.dismiss(); a.put(x, to, true); save(emptyList()); draw() }; row("Copy everything here", File(to).name, R.drawable.ic_copy) { d.dismiss(); a.put(x, to, false) } }
        row("Send to an app", icon = R.drawable.ic_share) { d.dismiss(); a.pane()?.act("f_share", x) }; row("Make a ZIP", icon = R.drawable.ic_archive) { d.dismiss(); a.job("Compressing", "harbor.compress", "paths" to x, "to" to "${to.ifEmpty { a.home + "/Download" }}/Shelf.zip") }
        row("Clear the shelf", "The files stay where they are", R.drawable.ic_close) { d.dismiss(); save(emptyList()); draw() } }
}
/** The same table as in the engine, for single names. */
fun kind(p: String): String = if (File(p).isDirectory) "folder" else Files.mime(p).let { m -> when { m == "application/vnd.android.package-archive" -> "app"; m.startsWith("image/") -> "image"; m.startsWith("video/") -> "video"; m.startsWith("audio/") -> "audio"; m.contains("zip") || m.contains("tar") -> "archive"; m.startsWith("text/") -> "text"; else -> "other" } }
