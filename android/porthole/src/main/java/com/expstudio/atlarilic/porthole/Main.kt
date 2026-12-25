package com.expstudio.atlarilic.porthole

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.widget.ImageView
import com.expstudio.atlarilic.kit.*

/** The programs, and everything around them. */
class Main : Screen() {
    private val forge by lazy { Forge(this) }
    /** null while looking, otherwise whether the parts for Windows programs are there. */
    private var ready: Boolean? = null; private var problem = ""; private var wait: Uri? = null; /** Goes on once the user has said yes. */ private var later: Uri? = null; private var busy = ""
    override fun onCreate(b: Bundle?) { super.onCreate(b); if (b == null) take(intent) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); take(i) }
    override fun onResume() { super.onResume(); look() }
    private fun take(i: Intent) { if (i.action == Intent.ACTION_VIEW && i.data?.scheme == "content") { wait = i.data; if (ready != null) next() } }
    private fun look() { if (!Box.on(this)) { ready = null; return }; if (!Forge.here(this)) { problem = "This needs Atlarilic OS with the app Code"; refresh(); return }; Native.run({ Box.ready(forge) }, { problem = it; refresh() }) { r -> problem = ""; if (r != ready) { ready = r; refresh() }; next() } }
    /** A file from another app comes in as soon as everything is ready for it. */
    private fun next() { val u = wait ?: return; if (ready == true && Box.on(this)) { wait = null; bring(u) } }

    override fun tools(p: Page): List<Triple<Int, String, () -> Unit>> = if (stack.size == 1 && ready == true && Box.on(this)) listOf(Triple(R.drawable.ic_plus, "Add a program") { pick() }, Triple(R.drawable.ic_sliders, "Options") { options() }) else emptyList()
    override fun home() = Page("PC Apps") {
        if (!Box.on(this@Main)) { ring("Off", "experimental", 0f); text("This opens Windows programs (.exe) on your phone. It is an experiment, so it stays off until you switch it on in Control."); button("Open Control", icon = R.drawable.ic_sliders) { runCatching { startActivity(Intent().setClassName("com.expstudio.atlarilic.shore", "com.expstudio.atlarilic.shore.Helm").putExtra("page", "exe").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { note("Control could not be opened") } }; return@Page }
        if (problem.isNotEmpty()) { text(problem, Pearl.look.danger); button("Try again", false) { look() }; return@Page }
        if (busy.isNotEmpty()) { text(busy); return@Page }
        when (ready) {
            null -> text("Looking")
            false -> {
                ring(if (Box.arm) "330 MB" else "170 MB", "to download once", 0f); text("Windows programs need Wine, a free copy of the inside of Windows. On the phone it takes ${if (Box.arm) "1.5 GB" else "0.9 GB"}. The app Code installs it and asks you first.")
                button("Set it up", icon = R.drawable.ic_download) { ask({ forge.install("wine") }) {} }
                text("Small and older programs work best. New big games mostly do not, and programs run slower than on a PC.")
            }
            true -> list()
        }
    }
    private fun Col.list() {
        val mine = Shelf.all(); val links = Box.links()
        if (mine.isEmpty() && links.isEmpty()) { text("No programs yet. Add an .exe, an installer, or a ZIP with a program in it. They stay in a sandbox and see none of your files."); button("Add a program", icon = R.drawable.ic_plus) { pick() } }
        for (a in mine) app(a); if (links.isNotEmpty()) { head("Installed in Windows"); for (a in links) app(a) }
        if (mine.isNotEmpty() || links.isNotEmpty()) text("Hold a program for more.")
    }
    private fun Col.app(a: App) {
        val pic = a.icon(this@Main)?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }
        val sub = listOfNotNull(a.maker.takeIf { P.b("names") && it.isNotBlank() }, if (a.o.optBoolean("installer")) "Installer" else null, if (a.o.optBoolean("dotnet")) "Needs .NET, may not start" else null).joinToString(" · ")
        row(a.name, sub, if (pic == null) R.drawable.ic_window else 0, end = pic?.let { p -> ImageView(context).apply { setImageBitmap(p); minimumWidth = dp(36); minimumHeight = dp(36); maxHeight = dp(36); maxWidth = dp(36); adjustViewBounds = true } }, hold = { more(a) }) { play(a) }
    }
    private fun play(a: App) = startActivity(Intent(this, Play::class.java).putExtra("app", a.id))
    private fun more(a: App) { val own = Shelf.all().any { it.id == a.id }; sheet(a.name) { d ->
        row("Open", icon = R.drawable.ic_play) { d.dismiss(); play(a) }
        row("Rename", icon = R.drawable.ic_edit) { d.dismiss(); ask("Rename", "Name", a.name) { t -> if (t.isNotBlank()) { a.name = t.trim(); Shelf.save(a); refresh() } } }
        if (own) row("Remove", "Its folder and what it saved there go too", R.drawable.ic_trash, tint = Pearl.look.danger) { d.dismiss(); confirm("Remove ${a.name}?", "Its folder in the sandbox is deleted, with everything the program saved in it.", "Remove") { work("Removing", { if (a.dir.isNotEmpty() && Shelf.all().none { it.id != a.id && it.dir == a.dir }) runCatching { forge.remove(a.dir) }; a.icon(this@Main)?.delete(); Shelf.drop(a) }) {} } }
    } }
    private fun options() = open("Options") {
        settings(this); head("Windows")
        row("Look for installed programs", "What installers put into the Start menu", R.drawable.ic_search) { work("Looking", { Box.search(forge) }) { back(); note(count(Box.links().size, "program") + " found") } }
        row("Start Windows afresh", "Settings and installed programs go, your own list stays", R.drawable.ic_refresh, tint = Pearl.look.danger) { confirm("Start Windows afresh?", "Everything installed inside Windows is deleted, with its settings and saved games. Programs you added yourself stay.", "Start afresh") { work("Cleaning", { runCatching { forge.remove("win") }; P.save("links", null) }) { back(); note("Windows is new again") } } }
        text("To get rid of Windows programs completely, open Code, go to Languages and tools, and remove Windows programs.")
    }

    @Suppress("DEPRECATION") private fun pick() = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1)
    @Deprecated("Deprecated in Java") override fun onActivityResult(q: Int, r: Int, d: Intent?) { super.onActivityResult(q, r, d); if (q == Forge.ASKED) { val u = later; later = null; if (r == Activity.RESULT_OK) { if (u != null) { wait = u; next() } } else if (u != null) note("Not added: it needs your permission in Code"); return }; if (r == Activity.RESULT_OK && q == 1) d?.data?.let { wait = it; next() } }
    private fun bring(u: Uri) = work("Taking the program in", { Box.prepare(this, forge); Box.take(this, forge, u) }, { later = u }) { l -> if (l.size == 1) add(l[0]) else choose("Which one starts the program?", l.map { it.path.removePrefix(it.dir + "/") }) { i -> work("Reading the program", { runCatching { Box.learn(this, forge, l[i]) }; l[i] }) { add(it) } } }
    private fun add(a: App) { Shelf.get(a.id)?.o?.optJSONArray("pad")?.let { a.o.put("pad", it) }; Shelf.save(a); refresh(); play(a) }

    /** Work with a line on the screen that says what goes on. */
    private fun <T> work(say: String, f: () -> T, again: () -> Unit = {}, done: (T) -> Unit) { busy = say; refresh(); ask(f, { again(); busy = ""; refresh() }) { r -> busy = ""; refresh(); done(r) } }
    /** Forge may want the user to decide something first. Then its own screen opens. */
    private fun <T> ask(f: () -> T, fail: () -> Unit = {}, done: (T) -> Unit) = Native.run({ runCatching(f) }) { r -> r.onSuccess(done).onFailure { e -> fail(); if (e !is Forge.Needs) later = null; when (e) { is Forge.Needs -> runCatching { e.show(this) }.onFailure { note(e.message ?: "") }; is Forge.Blocked -> sheet("This file was stopped") { d -> text(e.reasons.joinToString("\n").ifEmpty { e.message.orEmpty() }); button("Close") { d.dismiss() } }; else -> { android.util.Log.w("PCApps", e); sheet("That did not work") { d -> text(e.message ?: "Something went wrong"); button("Close") { d.dismiss() } } } } } }
}
