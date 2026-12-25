package com.expstudio.atlarilic.porthole

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Surface
import com.expstudio.atlarilic.kit.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The Rust side draws straight onto this surface. */
object Glass { @JvmStatic external fun pane(id: Long, s: Surface?) }

/** One program the user can start. [path] is its place in the sandbox. */
class App(val o: JSONObject) {
    val id: String get() = o.getString("id"); val path: String get() = o.getString("path"); val kind: String get() = o.optString("kind"); val maker: String get() = o.optString("maker"); val dir: String get() = o.optString("dir")
    var name: String get() = o.getString("name"); set(v) { o.put("name", v) }
    fun icon(c: Context) = File(c.filesDir, "icons/$id").takeIf { it.exists() }
    /** The buttons the user arranged for this program, or the ready-made ones. */
    var pad: JSONArray get() = o.optJSONArray("pad") ?: Native.arr("porthole.preset", "kind" to P.s("pad")); set(v) { o.put("pad", v); Shelf.save(this) }
}
object Shelf {
    fun all(): List<App> = P.data("apps")?.let(::JSONArray)?.objects()?.map(::App).orEmpty()
    fun get(id: String) = all().find { it.id == id } ?: Box.links().find { it.id == id }
    @Synchronized private fun put(l: List<App>) = P.save("apps", JSONArray(l.map { it.o }).toString())
    fun save(a: App) { val l = all(); put(if (l.any { it.id == a.id }) l.map { if (it.id == a.id) a else it } else listOf(a) + l) }
    fun drop(a: App) = put(all().filter { it.id != a.id })
}

/** The sandbox in which Windows programs live. Everything here waits, so it runs off the main thread. */
object Box {
    const val KEY = "atlarilic_exe"
    /** The switch in Control. */
    fun on(c: Context) = runCatching { Settings.Global.getString(c.contentResolver, KEY) == "1" }.getOrDefault(false)
    val arm get() = Build.SUPPORTED_ABIS.first().startsWith("arm")
    fun ready(f: Forge) = "wine" in f.state().installed

    /** Puts the start script in its place, and on ARM phones the translator for programs made for PC chips. */
    fun prepare(c: Context, f: Forge) {
        f.put("start.sh", c.assets.open("start.sh").use { it.readBytes() })
        if (!arm || P.data("fex") == "2612.1" && runCatching { JSONArray(f.list("fex")).length() > 0 }.getOrDefault(false)) return
        for (d in listOf("aarch64-windows", "aarch64-unix")) for (n in c.assets.list("fex/$d").orEmpty()) hand(f, "fex/$d/$n", File(c.cacheDir, "fex").also { t -> c.assets.open("fex/$d/$n").use { i -> t.outputStream().use { i.copyTo(it) } } })
        P.save("fex", "2612.1")
    }
    private fun hand(f: Forge, path: String, t: File) = try { ParcelFileDescriptor.open(t, ParcelFileDescriptor.MODE_READ_ONLY).use { f.put(path, it, true) } } finally { t.delete() }
    /** A few words from a tool in the sandbox. */
    fun words(f: Forge, vararg argv: String): String { val p = f.exec(*argv, seconds = 600); p.input.close(); val t = ParcelFileDescriptor.AutoCloseInputStream(p.output).use { String(it.readBytes()) }; val e = p.end(); if (!e.ok) throw EngineError(e.why.ifEmpty { "That did not work" }); return t }

    private fun plain(n: String) = n.map { if (it.isLetterOrDigit() && it.code < 128 || it in "._- ") it else '_' }.joinToString("").trim('.', ' ', '-').take(60).ifEmpty { "program" }
    /** Takes in a program, an installer, or a ZIP with a program. Gives back what can be started; with several, the user picks. */
    fun take(c: Context, f: Forge, u: Uri): List<App> {
        val name = c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: u.lastPathSegment?.substringAfterLast('/') ?: "program.exe"
        val end = name.substringAfterLast('.', "").lowercase(); if (end !in listOf("exe", "msi", "zip")) throw EngineError("PC Apps opens .exe, .msi and .zip files. This one is called $name")
        val t = File(c.cacheDir, "in"); (c.contentResolver.openInputStream(u) ?: throw EngineError("That file could not be opened")).use { i -> t.outputStream().use { i.copyTo(it) } }
        val dir = "apps/" + plain(name.substringBeforeLast('.')); val at = "$dir/${plain(name)}"
        if (end == "zip") {
            hand(f, "$dir.zip", t); try { words(f, "sh", "-c", "mkdir -p \"\$1\" && unzip -o -q \"\$1.zip\" -d \"\$1\"", "x", dir) } finally { runCatching { f.remove("$dir.zip") } }
            val l = words(f, "find", dir, "-maxdepth", "5", "-iname", "*.exe").lines().filter { it.isNotBlank() }.sortedBy { it.count { c -> c == '/' } }.take(60); if (l.isEmpty()) throw EngineError("There is no Windows program in this ZIP")
            return l.map { p -> App(JSONObject().put("id", Integer.toHexString(p.hashCode())).put("name", p.substringAfterLast('/').substringBeforeLast('.')).put("path", p).put("dir", dir)) }
        }
        val a = App(JSONObject().put("id", Integer.toHexString(at.hashCode())).put("name", name.substringBeforeLast('.')).put("path", at).put("dir", dir)); if (end == "exe") try { read(c, a, t) } catch (e: Exception) { t.delete(); throw e }
        hand(f, at, t); return listOf(a)
    }
    /** Name, maker and picture from the file itself. */
    private fun read(c: Context, a: App, t: File) {
        val i = File(c.filesDir, "icons").apply { mkdirs() }.resolve(a.id); val o = Native.obj("porthole.look", "path" to t.path, "icon" to i.path)
        when (o.getString("kind")) { "" -> throw EngineError("This is not a Windows program"); "dos" -> throw EngineError("This program is from the days before Windows 95. It does not work here") }
        if (o.getBoolean("library")) throw EngineError("This is a part of a program, not one that can be started")
        o.getString("name").takeIf { it.isNotBlank() }?.let { a.name = it }; a.o.put("kind", o.getString("kind")).put("maker", o.getString("maker")).put("dotnet", o.getBoolean("dotnet")).put("installer", o.getBoolean("installer"))
    }
    /** After choosing from a ZIP: fetch the program back once to read its name and picture. */
    fun learn(c: Context, f: Forge, a: App) { val t = File(c.cacheDir, "in"); try { f.get(a.path).use { i -> t.outputStream().use { i.copyTo(it) } }; read(c, a, t) } finally { t.delete() } }

    /** What installers put into the Start menu and on the desktop of Windows. */
    fun links(): List<App> = P.data("links")?.let(::JSONArray)?.objects()?.map(::App).orEmpty()
    fun search(f: Forge) {
        val l = words(f, "sh", "-c", "find win/drive_c/ProgramData win/drive_c/users -iname '*.lnk' 2>/dev/null; true").lines().filter { it.isNotBlank() }; val old = links().associateBy { it.path }
        P.save("links", JSONArray(l.distinctBy { it.substringAfterLast('/').lowercase() }.map { p -> (old[p] ?: App(JSONObject().put("id", "l" + Integer.toHexString(p.hashCode())).put("name", p.substringAfterLast('/').dropLast(4)).put("path", p))).o }).toString())
    }
}
