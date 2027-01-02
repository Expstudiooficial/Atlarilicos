package com.expstudio.atlarilic.forge

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.TextView
import com.expstudio.atlarilic.kit.*
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/** Write a program, press Run. It is built and runs on the phone's own processor, nothing is emulated. */
class Main : Screen() {
    private val dir by lazy { File(filesDir, "programs").apply { mkdirs() } }
    private var state: JSONObject? = null; private var problem = ""
    private var work: Core.Work? = null; private val said = StringBuilder(); private var ended = ""; private var view: TextView? = null
    private fun has(id: String) = state?.getJSONArray("languages")?.strings()?.contains(id) == true

    override fun onCreate(b: Bundle?) { super.onCreate(b); look { take(intent) } }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); intent = i; look { take(i) } }
    override fun onPause() { super.onPause(); keep() }
    override fun onDestroy() { super.onDestroy(); work?.stop() }
    override fun back() { keep(); super.back() }
    private var save: (() -> Unit)? = null
    private fun keep() { save?.invoke() }
    private fun look(then: () -> Unit = {}) = Native.run({ Core.state() }, { problem = it; refresh(); then() }) { state = it; problem = ""; refresh(); then() }

    override fun home() = Page("Code") {
        save = null
        if (problem.isNotEmpty()) card { text(problem, Pearl.look.warn) }
        val mine = dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }
        if (mine.isEmpty()) text("Write a program and run it on the phone's own processor. Python, C, C++, Rust, Go, Java and more.")
        button("New program", icon = R.drawable.ic_plus) { fresh() }
        for (f in mine) row(f.name, (Core.byFile(f.name)?.name ?: "Text") + ", " + day(f.lastModified() / 1000), R.drawable.ic_code, hold = { manage(f) }) { edit(f) }
        head("More")
        val n = state?.getJSONArray("languages")?.length() ?: 0
        row("Languages", if (n == 0) "None installed yet" else count(n, "language") + " ready", R.drawable.ic_download) { open("Languages") { languages() } }
        row("Apps that run code", Allowed.list().count { it.second.optBoolean("run") }.let { if (it == 0) "No app is allowed yet" else count(it, "app") + " allowed" }, R.drawable.ic_shield) { open("Apps that run code") { apps() } }
        row("Settings", "Limits, internet and safety", R.drawable.ic_sliders) { open("Settings") { settings(this) } }
    }

    private fun fresh() = choose("Which language?", Core.langs.map { it.name + if (has(it.id)) "" else ", ${it.get} MB to download" }) { i ->
        val l = Core.langs[i]; ask("Name", "A name for it", "hello") { t ->
            val n = t.trim().ifEmpty { "hello" }.replace(Regex("[^\\w. -]"), "_"); val e = l.file.substringAfterLast('.'); var f = File(dir, "$n.$e"); var k = 2; while (f.exists()) f = File(dir, "$n ${k++}.$e")
            f.writeText(l.hello); edit(f)
        }
    }
    private fun manage(f: File) = choose(f.name, listOf("Rename", "Share", "Delete", if (f.name in Shared.names(this)) "Atla may not run it" else "Let Atla run it", "Put on the home screen")) { i -> when (i) {
        0 -> ask("Rename", "Name", f.name) { t -> val to = File(dir, t.trim().replace('/', '_')); if (t.isBlank() || to.exists() || !f.renameTo(to)) note("That name does not work"); refresh() }
        1 -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, f.readText()).putExtra(Intent.EXTRA_SUBJECT, f.name), null))
        2 -> confirm("Delete ${f.name}?", "It cannot be brought back.", "Delete") { f.delete(); refresh() }
        3 -> { val on = f.name !in Shared.names(this); Shared.set(this, f.name, on); note(if (on) "Atla can run ${f.name} now. Ask it to." else "Atla cannot run ${f.name} anymore") }
        4 -> pin(f)
    } }
    /** A button on the home screen that runs the program. The key stops other apps from starting it through the button's door. */
    private fun pin(f: File) {
        val key = P.data("pin.${f.name}") ?: java.util.UUID.randomUUID().toString().also { P.save("pin.${f.name}", it) }
        val i = Intent(this, Main::class.java).setAction(RUN).putExtra("name", f.name).putExtra("key", key).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val s = android.content.pm.ShortcutInfo.Builder(this, "run.${f.name}").setShortLabel(f.name.substringBeforeLast('.').take(20).ifEmpty { f.name }).setLongLabel("Run ${f.name}").setIcon(android.graphics.drawable.Icon.createWithResource(this, R.mipmap.icon_forge)).setIntent(i).build()
        val m = getSystemService(android.content.pm.ShortcutManager::class.java); if (m?.isRequestPinShortcutSupported != true) return note("This home screen cannot take buttons")
        m.requestPinShortcut(s, null)
    }

    private fun edit(f: File) {
        work?.stop(); work = null; said.setLength(0); ended = ""; val l = Core.byFile(f.name)
        open(f.name) {
            val t = put(EditText(context), 4) {
                setText(f.readText()); typeface = Typeface.MONOSPACE; textSize = P.i("text").toFloat(); setTextColor(Pearl.look.ink); background = pearl(Pearl.look.raised); gravity = Gravity.TOP; minLines = 12
                setPadding(dp(16), dp(14), dp(16), dp(14)); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD; typeface = Typeface.MONOSPACE; setHorizontallyScrolling(!P.b("wrap")); contentDescription = "Program text"
                filters = arrayOf(android.text.InputFilter { s, a, b, d, x, _ -> if (P.b("indent") && b - a == 1 && s[a] == '\n') { val line = d.subSequence(d.lastIndexOf('\n', x - 1) + 1, x).toString(); "\n" + line.takeWhile { it == ' ' || it == '\t' } + if (line.trimEnd().lastOrNull() in listOf(':', '{')) "    " else "" } else null })
            }
            save = { runCatching { if (f.exists() && f.readText() != t.text.toString()) f.writeText(t.text.toString()) } }
            if (l == null) { text("Code does not know this kind of file. Give it an ending such as .py or .rs."); return@open }
            if (work != null) button("Stop", false, R.drawable.ic_stop) { work?.stop() } else button("Run", icon = R.drawable.ic_play) { keep(); go(f, l) }
            view = null
            if (work != null || said.isNotEmpty() || ended.isNotEmpty()) {
                head(ended.ifEmpty { "Running" })
                put(HorizontalScrollView(context), 4) { background = pearl(0xff101820.toInt()); setPadding(dp(14), dp(12), dp(14), dp(12)); addView(TextView(context).apply { typeface = Typeface.MONOSPACE; textSize = P.i("text").toFloat(); setTextColor(0xffe6f1f3.toInt()); setTextIsSelectable(true); text = said.ifEmpty { " " }; view = this }) }
                if (work != null) field("Type here for the program") { x -> work?.type((x + "\n").toByteArray()); add(x + "\n"); refresh() }
                else if (said.isNotEmpty()) row("Copy the output", icon = R.drawable.ic_copy) { copy(said.toString()) }
            }
        }
    }
    private fun add(s: String) { said.append(s.replace(Regex("\u001b\\[[0-9;?]*[A-Za-z]"), "")); if (said.length > 60_000) said.delete(0, said.length - 50_000); view?.text = said }

    private fun go(f: File, l: Lang) {
        if (!has(l.id)) return install(listOf(l.id)) { go(f, l) }
        val code = f.readText(); val v = Core.check(code)
        if (v.level == "blocked") { sheet("This will not run") { d -> text("The safety check found:"); v.why.forEach { row(it, icon = R.drawable.ic_shield, tint = Pearl.look.danger, f = null) }; text("It judges by the words in the code, so it can be wrong. If your program means no harm, write that part another way."); button("All right") { d.dismiss() } }; return }
        if (v.level == "careful") { sheet("Look at this first") { d -> v.why.forEach { row(it, icon = R.drawable.ic_warn, tint = Pearl.look.warn, f = null) }; text("It runs in a sandbox and cannot reach your files."); if (P.s("odd") != "block") button("Run anyway") { d.dismiss(); start(f, l, v) }; button("Cancel", false) { d.dismiss() } }; return }
        start(f, l, v)
    }
    private fun start(f: File, l: Lang, v: Core.Verdict) {
        val net = if (P.b("net")) runCatching { Core.dns(this) }.onFailure { note(it.message ?: "") }.getOrNull() else { if (v.network) note("This program may need the internet. Turn it on in Settings."); null }
        val w = Core.Work(l, mapOf(l.file to f.readBytes()), emptyList(), android.os.Process.myUid() % 100_000, net, P.i("secs"), P.i("mem")); work = w; said.setLength(0); ended = ""; refresh()
        thread {
            val r = runCatching { w.go { _, b -> val s = String(b); runOnUiThread { if (work === w) add(s) } } }
            runOnUiThread { if (work === w) { work = null; ended = r.fold({ o -> val s = o.getLong("ms") / 1000.0; o.getString("why").ifEmpty { if (o.getString("stage") == "build") "It could not be built" else if (o.getInt("code") == 0) "Done in %.2f seconds".format(s) else "Ended with code ${o.getInt("code")}" } }) { it.message ?: "Stopped" }; if (!isDestroyed) refresh() } }
        }
    }

    private fun Col.languages() {
        val s = state; if (s == null) { text(problem.ifEmpty { "Looking" }); return }
        text("Tools come straight from Alpine Linux, signed by its makers. ${size(s.getLong("free"))} free.")
        val got = s.getJSONArray("languages").strings(); val more = s.getJSONArray("extra").strings()
        for (l in Core.langs.sortedBy { it.id !in got }) row(l.name, if (l.id in got) "Ready" else "${l.get} MB to download, ${l.keep} MB on the phone", R.drawable.ic_code, tint = if (l.id in got) Pearl.look.good else Pearl.look.muted) { if (l.id in got) remove(l.id) else install(listOf(l.id)) { refresh() } }
        head("Tools")
        for (x in Core.extras) row(x.name, if (x.id in more) "Ready" else "${x.keep} MB on the phone", R.drawable.ic_app, tint = if (x.id in more) Pearl.look.good else Pearl.look.muted) { if (x.id in more) remove(x.id) else install(listOf(x.id)) { refresh() } }
        row("Something else", "Any of about 27,000 Alpine packages, by name", R.drawable.ic_plus) { ask("Package name", "For example ffmpeg", ok = "Install") { t -> if (t.isNotBlank()) install(t.trim().split(Regex("[\\s,]+"))) { refresh() } } }
    }
    private fun remove(id: String) = confirm("Remove ${Core.nameOf(id)}?", "It can be downloaded again at any time.", "Remove") { busy("Removing") { Core.ask("drop", "what" to listOf(id), "dns" to emptyList<String>()) } }
    private fun install(what: List<String>, then: () -> Unit) = busy("Installing " + what.joinToString { Core.nameOf(it) }, then) { say -> Core.install(this, what, say) }
    private fun busy(title: String, then: () -> Unit = {}, f: ((String) -> Unit) -> Unit) {
        lateinit var line: TextView; val d = sheet(title) { line = text("Starting"); text("This can take some minutes. Leave this open.") }; d.setCancelable(false); (d.window?.decorView as? android.view.ViewGroup)?.keepScreenOn = true
        Native.run({ f { s -> runOnUiThread { line.text = s } } }, { d.dismiss(); note(it); look() }) { d.dismiss(); look(then) }
    }

    private fun Col.apps() {
        text("Apps may ask you to run programs of their own. Each app gets its own sandbox and is checked every time.")
        for ((k, v) in Allowed.list()) { val p = k.substringBefore(' '); val name = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString() }.getOrDefault(p)
            row(name, if (!v.optBoolean("run")) "Never" else if (v.optBoolean("net")) "Allowed, with internet" else "Allowed, without internet", R.drawable.ic_app) { choose(name, listOf("Allow", "Allow with internet", "Never", "Ask again next time")) { i -> Allowed.set(k, if (i == 3) null else JSONObject().put("run", i < 2).put("net", i == 1).put("never", i == 2)); refresh() } } }
        val h = Allowed.history(); if (h.isNotEmpty()) { head("What they ran"); h.take(40).forEach { row(it.getString("lang") + " for " + it.getString("app").substringAfterLast('.'), it.getString("how") + ", " + day(it.getLong("t")), f = null) } }
        head("For developers"); row("How to use this from your app", "FORGE.md on the Atlarilic page", R.drawable.ic_globe) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/Expstudiooficial/Atlarilicos/blob/main/FORGE.md"))) } }
    }

    private fun take(i: Intent) {
        if (i.action == RUN) { val n = i.getStringExtra("name").orEmpty(); val k = i.getStringExtra("key"); i.action = null
            val f = File(dir, n); if (n.contains('/') || !f.isFile || k == null || k != P.data("pin.$n")) return note("That program is not here anymore")
            while (stack.size > 1) stack.removeAt(stack.size - 1); edit(f); Core.byFile(n)?.let { go(f, it) }; return }
        val what = i.getStringArrayExtra("install"); if (what != null) {
            i.removeExtra("install"); val by = i.getStringExtra("for")?.let { p -> runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(p, 0)).toString() }.getOrNull() } ?: "An app"
            confirm("Install ${what.joinToString { Core.nameOf(it) }}?", "$by needs it. It is downloaded from Alpine Linux and stays inside the sandbox. ${what.mapNotNull { Core.lang(it)?.get }.sum().let { if (it > 0) "About $it MB." else "" }}", "Install") { install(what.toList()) { note("Installed. You can go back to the app now."); setResult(RESULT_OK) } }; return
        }
        val u = i.data; if (u != null && i.action in listOf(Intent.ACTION_VIEW, Intent.ACTION_EDIT)) {
            i.data = null
            Native.run({ val name = contentResolver.query(u, arrayOf("_display_name"), null, null, null)?.use { q -> if (q.moveToFirst()) q.getString(0) else null }?.replace('/', '_') ?: "program.txt"
                val b = contentResolver.openInputStream(u)!!.use { it.readBytes() }; if (b.size > 1 shl 20) throw EngineError("That file is too big to edit"); File(dir, name).apply { writeBytes(b) } }, { note(it) }) { f -> while (stack.size > 1) stack.removeAt(stack.size - 1); edit(f) }
        }
    }
    companion object { const val RUN = "com.expstudio.atlarilic.forge.RUN" }
}
