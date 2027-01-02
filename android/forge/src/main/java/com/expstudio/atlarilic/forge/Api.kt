package com.expstudio.atlarilic.forge

import android.app.PendingIntent
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import com.expstudio.atlarilic.kit.EngineError
import com.expstudio.atlarilic.kit.Native
import com.expstudio.atlarilic.kit.P
import com.expstudio.atlarilic.kit.strings
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Who may run code. An answer belongs to an app and its maker's signature, so a fake with the same name starts from nothing. */
/** Programs the person shared with Atla, by file name. Only Atla, signed like this app, can see or run them. */
object Shared {
    fun dir(c: Context) = java.io.File(c.filesDir, "programs")
    fun names(c: Context): List<String> = (P.data("atla")?.let(::JSONArray)?.strings().orEmpty()).filter { java.io.File(dir(c), it).isFile }
    fun set(c: Context, n: String, on: Boolean) = P.save("atla", JSONArray((names(c) - n + if (on) listOf(n) else emptyList()).distinct()).toString())
}

object Allowed {
    fun key(c: Context, pkg: String): String? = runCatching { val s = c.packageManager.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo!!.apkContentsSigners.first(); "$pkg ${Core.hash(s.toCharsString()).take(40)}" }.getOrNull()
    private fun all() = P.data("allowed")?.let(::JSONObject) ?: JSONObject()
    fun get(k: String): JSONObject? = all().optJSONObject(k)
    fun list(): List<Pair<String, JSONObject>> = all().let { o -> o.keys().asSequence().map { it to o.getJSONObject(it) }.toList() }
    @Synchronized fun set(k: String, v: JSONObject?) { val o = all(); if (v == null) o.remove(k) else o.put(k, v); P.save("allowed", o.toString()) }
    /** Odd-looking code the user read and accepted, by its fingerprint. */
    fun seen(k: String, hash: String) = P.data("seen")?.let(::JSONArray)?.strings()?.contains("$k $hash") == true
    @Synchronized fun see(k: String, hash: String) { val l = (P.data("seen")?.let(::JSONArray)?.strings().orEmpty() + "$k $hash").takeLast(200); P.save("seen", JSONArray(l).toString()) }
    /** What apps ran, newest first. */
    @Synchronized fun log(app: String, lang: String, how: String) { val l = listOf(JSONObject().put("t", System.currentTimeMillis() / 1000).put("app", app).put("lang", lang).put("how", how)) + history(); P.save("history", JSONArray(l.take(100)).toString()) }
    fun history(): List<JSONObject> = P.data("history")?.let(::JSONArray)?.let { a -> List(a.length()) { a.getJSONObject(it) } }.orEmpty()
}

/** The door for other apps. FORGE.md shows how to use it. */
class Api : ContentProvider() {
    private class Job(val uid: Int, val work: Core.Work) { val over = CountDownLatch(1); @Volatile var end = Bundle() }
    private val jobs = ConcurrentHashMap<String, Job>()
    override fun onCreate(): Boolean { P.init(context!!); return true }
    override fun call(m: String, a: String?, x: Bundle?): Bundle = try {
        when (m) {
            "state" -> state()
            "run" -> run(x ?: Bundle())
            "tools" -> { atla(); Bundle().apply { putStringArray("names", Shared.names(context!!).toTypedArray()) } }
            "tool" -> tool(x ?: Bundle())
            "exec" -> exec(x ?: Bundle())
            "install" -> install(x?.getStringArray("what")?.ifEmpty { null } ?: throw EngineError("Say what to install"), "install")
            "size" -> { mine(a).work.size(x?.getInt("columns") ?: 80, x?.getInt("rows") ?: 24); Bundle() }
            "put", "get", "list", "remove", "wipe" -> file(m, a ?: "", x ?: Bundle())
            "result" -> mine(a).let { j -> if (j.over.await(x?.getLong("wait", 60_000)?.coerceIn(0, 600_000) ?: 60_000, TimeUnit.MILLISECONDS)) { jobs.remove(a); j.end } else Bundle().apply { putBoolean("running", true) } }
            "stop" -> { mine(a).work.stop(); Bundle() }
            else -> throw EngineError("Code does not know $m")
        }
    } catch (e: Exception) { Bundle().apply { putString("error", e.message ?: "Something went wrong") } }
    private fun mine(id: String?) = jobs[id ?: ""]?.takeIf { it.uid == Binder.getCallingUid() } ?: throw EngineError("There is no such job")

    private fun state(): Bundle {
        val k = who().second; val s = Core.state()
        return Bundle().apply { putInt("api", 1); putStringArray("languages", Core.langs.map { it.id }.toTypedArray()); putStringArray("installed", (s.getJSONArray("languages").strings() + s.getJSONArray("extra").strings()).toTypedArray()); putString("details", Native.obj("forge.langs").toString()); putString("folder", "/home/b${2_000_100_000 + box}"); putLong("free", s.getLong("free")); Allowed.get(k).let { putBoolean("allowed", it?.optBoolean("run") == true || own()); putBoolean("network", it?.optBoolean("net") == true || own()) } }
    }
    /** Only AI Chat, made by us, may run the programs the person shared with it. */
    private fun atla() { val c = context!!; val p = callingPackage ?: throw EngineError("Unknown app"); if (p != "com.expstudio.atlarilic.fathom" || c.packageManager.checkSignatures(c.packageName, p) != PackageManager.SIGNATURE_MATCH) throw EngineError("Only Atla may do this") }
    private fun tool(x: Bundle): Bundle {
        atla(); val c = context!!; val n = x.getString("name").orEmpty(); if (n !in Shared.names(c)) throw EngineError("The person has not shared this program with Atla")
        val f = java.io.File(Shared.dir(c), n); val l = Core.byFile(n) ?: throw EngineError("Code does not know this kind of file"); val code = f.readBytes()
        val v = Core.check(String(code)); if (v.level == "blocked") throw EngineError("The safety check blocked this program: " + v.why.joinToString(". "))
        if (!Core.has(l.id)) throw EngineError("${l.name} is not installed in Code yet")
        val net = if (P.b("net")) runCatching { Core.dns(c) }.getOrNull() else null
        val w = Core.Work(l, mapOf(l.file to code), listOfNotNull(x.getString("input")?.takeIf { it.isNotBlank() }), android.os.Process.myUid() % 100_000, net, minOf(P.i("secs"), 120), P.i("mem"))
        val out = StringBuilder(); val r = w.go { _, b -> synchronized(out) { if (out.length < 20_000) out.append(String(b)) } }; Allowed.log("Atla", l.name, n)
        return Bundle().apply { putString("out", out.toString().replace(Regex("\u001b\\[[0-9;?]*[A-Za-z]"), "").takeLast(8000)); putInt("code", r.optInt("code")); putString("why", r.optString("why")) }
    }
    private fun own() = Binder.getCallingUid() == android.os.Process.myUid()
    private fun who(): Pair<String, String> { val p = callingPackage ?: throw EngineError("Unknown app"); return p to (Allowed.key(context!!, p) ?: throw EngineError("Unknown app")) }
    /** Tells the app what is missing and gives it the screen where the user can sort it out. */
    private fun need(what: String, message: String, i: Intent) = Bundle().apply { putString("need", what); putString("message", message); putParcelable("ask", PendingIntent.getActivity(context, i.toUri(0).hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)) }

    /** Asks what the checker and the user think. Gives back what to tell the app, or nothing if all is well. */
    private fun check(x: Bundle, name: String, text: String, net: Boolean): Bundle? {
        if (own()) return null
        val c = context!!; val (pkg, key) = who(); if (!P.b("apps")) throw EngineError("The user does not let apps run code")
        val v = Core.check(text); val h = Core.hash(text)
        if (v.level == "blocked" || v.level == "careful" && P.s("odd") == "block") { Allowed.log(pkg, name, "Blocked: " + v.why.first()); return refuse(v) }
        val may = Allowed.get(key); val ask = Intent(c, Ask::class.java).putExtra("pkg", pkg).putExtra("lang", name).putExtra("net", net)
        if (may?.optBoolean("never") == true) throw EngineError("The user does not let this app run code")
        if (net && c.checkPermission(android.Manifest.permission.INTERNET, Binder.getCallingPid(), Binder.getCallingUid()) != 0) throw EngineError("Your app needs the INTERNET permission before its code may go online")
        if (may?.optBoolean("run") != true) return need("permission", "The user has to allow this first", ask)
        if (net && !may.optBoolean("net")) return need("permission", "The user has to allow the internet for your code first", ask)
        if (v.level == "careful" && !Allowed.seen(key, h)) return need("review", "This code looks unusual, so the user has to look at it first", ask.putExtra("hash", h).putExtra("why", v.why.toTypedArray()).setData(Uri.parse("review:$h"))).apply { putStringArray("reasons", v.why.toTypedArray()) }
        return null
    }
    private fun refuse(v: Core.Verdict) = Bundle().apply { putBoolean("blocked", true); putString("error", "This code was blocked. " + v.why.joinToString(". ")); putStringArray("reasons", v.why.toTypedArray()) }
    private val box get() = Binder.getCallingUid() % 100_000

    /** Source in, output out: builds and runs one program. */
    private fun run(x: Bundle): Bundle {
        val lang = Core.lang(x.getString("lang") ?: "") ?: throw EngineError("Code does not know that language. It knows: " + Core.langs.joinToString { it.id })
        val code = x.getString("code") ?: throw EngineError("There is no code"); val files = linkedMapOf(lang.file to code.toByteArray())
        x.getBundle("files")?.let { b -> for (n in b.keySet()) files[n] = b.getByteArray(n) ?: throw EngineError("$n is not a byte array") }
        val net = x.getBoolean("network"); check(x, lang.name, files.values.joinToString("\n") { String(it) }, net)?.let { return it }
        if (!Core.has(lang.id)) return install(arrayOf(lang.id), "language")
        return start(x, lang.name, Core.Work(lang, files, x.getStringArray("args")?.toList().orEmpty(), box, if (net) Core.dns(context!!) else null, secs(x), mem(x), tty = tty(x)))
    }
    /** Any program in the app's own folder, or any installed tool, with a real terminal if asked for. */
    private fun exec(x: Bundle): Bundle {
        val argv = x.getStringArray("argv")?.toList()?.ifEmpty { null } ?: throw EngineError("Say what to start"); val net = x.getBoolean("network"); check(x, argv[0].substringAfterLast('/'), argv.joinToString(" "), net)?.let { return it }
        if (!Core.state().getBoolean("base")) return install(arrayOf("bash"), "language")
        val env = x.getBundle("env")?.let { b -> b.keySet().associateWith { b.getString(it) ?: "" } }.orEmpty()
        return start(x, argv[0].substringAfterLast('/'), Core.Work(null, emptyMap(), argv, box, if (net) Core.dns(context!!) else null, secs(x), mem(x), x.getString("cwd") ?: "", env, tty(x), x.getBoolean("stream")))
    }
    private fun secs(x: Bundle) = x.getInt("seconds", P.i("secs")).coerceIn(1, 90 * 86_400)
    private fun mem(x: Bundle) = x.getInt("memory", P.i("mem")).coerceIn(16, P.i("mem"))
    private fun tty(x: Bundle) = if (x.getBoolean("terminal")) x.getInt("columns", 80) to x.getInt("rows", 24) else null
    private fun install(what: Array<String>, need: String) = need(need, what.joinToString { Core.nameOf(it) } + " is not installed yet", Intent(context, Main::class.java).putExtra("install", what).putExtra("for", callingPackage).setData(Uri.parse("install:" + what.joinToString(","))))

    private fun start(x: Bundle, name: String, work: Core.Work): Bundle {
        val uid = Binder.getCallingUid(); val pkg = callingPackage ?: ""; if (jobs.values.count { it.uid == uid && it.over.count > 0 } >= 8) throw EngineError("Eight programs of your app are running already")
        val (outR, outW) = ParcelFileDescriptor.createPipe(); val (errR, errW) = ParcelFileDescriptor.createPipe(); val (inR, inW) = ParcelFileDescriptor.createPipe()
        val id = java.util.UUID.randomUUID().toString(); val j = Job(uid, work); jobs[id] = j
        thread { ParcelFileDescriptor.AutoCloseInputStream(inR).use { i -> val b = ByteArray(8192); runCatching { while (true) { val n = i.read(b); if (n < 0) break; work.type(b, n) } } }; work.noMore() }
        thread {
            val o = ParcelFileDescriptor.AutoCloseOutputStream(outW); val e = ParcelFileDescriptor.AutoCloseOutputStream(errW)
            // An app that stops reading ends its program.
            val r = runCatching { work.go { err, b -> runCatching { (if (err) e else o).put(b) }.onFailure { work.stop() } } }
            j.end = Bundle().apply { r.onSuccess { putInt("code", it.getInt("code")); putString("stage", it.getString("stage")); putString("why", it.getString("why")); putLong("ms", it.getLong("ms")) }.onFailure { putInt("code", -1); putString("why", it.message) } }
            Allowed.log(pkg, name, j.end.getString("why")?.ifEmpty { null } ?: "Ended with ${j.end.getInt("code")}"); j.over.countDown()
            runCatching { o.close() }; runCatching { e.close() }
        }
        return Bundle().apply { putString("id", id); putParcelable("output", outR); putParcelable("errors", errR); putParcelable("input", inW) }
    }

    /** The app's own folder in the sandbox. Programs and scripts are checked on their way in. */
    private fun file(m: String, path: String, x: Bundle): Bundle {
        if (!own() && Allowed.get(who().second)?.optBoolean("run") != true) check(x, "File", "", false)?.let { return it }
        when (m) {
            "remove" -> Core.ask("remove", "box" to box, "path" to path)
            "wipe" -> Core.ask("wipe", "box" to box)
            "list" -> return Bundle().apply { putString("files", Core.ask("list", "box" to box, "path" to path).toString()) }
            "get" -> { val (r, w) = ParcelFileDescriptor.createPipe(); val b = box; thread { ParcelFileDescriptor.AutoCloseOutputStream(w).use { o -> runCatching { Core.ask("get", "box" to b, "path" to path) { _, d -> o.write(d) } }.onFailure { runCatching { w.closeWithError(it.message) } } } }; return Bundle().apply { putParcelable("file", r) } }
            "put" -> {
                @Suppress("DEPRECATION") val given = x.getByteArray("data")?.inputStream() ?: (x.getParcelable("file") as ParcelFileDescriptor?)?.let { ParcelFileDescriptor.AutoCloseInputStream(it) } ?: throw EngineError("Give the file as data or as a file descriptor")
                val t = java.io.File.createTempFile("into", null, context!!.cacheDir)
                try {
                    given.use { i -> t.outputStream().use { i.copyTo(it) } }; val v = Core.checkFile(t); if (!own() && v.level == "blocked") { Allowed.log(callingPackage ?: "", path, "Blocked: " + v.why.first()); return refuse(v) }
                    Core.Talk(JSONObject().put("cmd", "put").put("box", box).put("path", path).put("exec", x.getBoolean("run"))).use { k -> t.inputStream().use { i -> val b = ByteArray(1 shl 18); while (true) { val n = i.read(b); if (n < 0) break; k.data(b, n) } }; k.done(); k.end() }
                } finally { t.delete() }
            }
        }
        return Bundle()
    }
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(u: Uri): String? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
