package com.expstudio.atlarilic.porthole

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import java.io.InputStream
import java.io.OutputStream

/**
 * The file from examples/hello-forge, with two changes: a program's output and input are bare pipes here, and the user's answer comes to onActivityResult.
 * Every function waits for an answer, so call them from a background thread. FORGE.md explains the details.
 */
class Forge(private val c: Context) {
    companion object {
        private const val WHO = "com.expstudio.atlarilic.forge"; private val DOOR: Uri = Uri.parse("content://$WHO")
        const val ASKED = 7
        /** Is this Atlarilic OS, with Forge in it? */
        fun here(c: Context) = c.packageManager.hasSystemFeature("com.expstudio.atlarilic.forge")
    }
    /** Something the user has to do first: allow your app, look at odd code, or install a language. Call [show], then try again. */
    class Needs(val what: String, message: String, val ask: PendingIntent, val reasons: List<String>) : Exception(message) {
        /** Opens the screen for it. Since Android 15 the app that sends such a request has to say that it may open one. */
        fun show(a: Activity) = a.startIntentSenderForResult(ask.intentSender, ASKED, null, 0, 0, 0, if (Build.VERSION.SDK_INT >= 34) ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle() else null)
    }
    /** The safety checker said no. [reasons] says why, with line numbers. Trying again with the same code gives the same answer. */
    class Blocked(message: String, val reasons: List<String>) : Exception(message)
    class Failed(message: String) : Exception(message)

    class State(val languages: List<String>, val installed: List<String>, val folder: String, val freeBytes: Long, val allowed: Boolean, val network: Boolean, val detailsJson: String)
    fun state() = ask("state").run { State(getStringArray("languages")!!.toList(), getStringArray("installed")!!.toList(), getString("folder")!!, getLong("free"), getBoolean("allowed"), getBoolean("network"), getString("details")!!) }

    /** One finished program. [code] is what it returned, [stage] is "build" or "run", [why] says if a limit ended it. */
    class End(val code: Int, val stage: String, val why: String, val millis: Long) { val ok get() = code == 0 && why.isEmpty() }
    /** A running program. In a terminal, errors come through [output] as well. Close [input] to say that nothing more follows. */
    inner class Program(b: Bundle) {
        private val id = b.getString("id")!!
        @Suppress("DEPRECATION") private fun pipe(b: Bundle, k: String) = b.getParcelable<ParcelFileDescriptor>(k)!!
        /** The bare ends of the pipes: the Rust engine reads the picture from one and writes touches into the other. */
        val output = pipe(b, "output"); val input = pipe(b, "input"); val errors: InputStream = ParcelFileDescriptor.AutoCloseInputStream(pipe(b, "errors"))
        /** Waits for the end. Read [output] and [errors] first or at the same time: a full pipe stops the program. */
        fun end(): End { while (true) { val r = ask("result", id, Bundle().apply { putLong("wait", 30_000) }); if (!r.getBoolean("running")) return End(r.getInt("code"), r.getString("stage") ?: "", r.getString("why") ?: "", r.getLong("ms")) } }
        fun size(columns: Int, rows: Int) { ask("size", id, Bundle().apply { putInt("columns", columns); putInt("rows", rows) }) }
        fun stop() { ask("stop", id) }
    }
    /** Source code in, running program out. */
    fun run(lang: String, code: String, args: List<String> = emptyList(), files: Map<String, ByteArray> = emptyMap(), network: Boolean = false, seconds: Int = 60, memoryMb: Int = 512, terminal: Boolean = false, columns: Int = 80, rows: Int = 24) = Program(ask("run", null, Bundle().apply {
        putString("lang", lang); putString("code", code); putStringArray("args", args.toTypedArray()); putBundle("files", Bundle().apply { files.forEach { (n, b) -> putByteArray(n, b) } }); limits(network, seconds, memoryMb, terminal, columns, rows) }))
    /** A program from your own folder, or an installed tool such as gcc or git. With [stream] it may print without end, for programs that send sound or pictures. */
    fun exec(vararg argv: String, cwd: String = "", env: Map<String, String> = emptyMap(), network: Boolean = false, seconds: Int = 3600, memoryMb: Int = 1024, terminal: Boolean = false, columns: Int = 80, rows: Int = 24, stream: Boolean = false) = Program(ask("exec", null, Bundle().apply {
        putStringArray("argv", arrayOf(*argv)); putBoolean("stream", stream); putString("cwd", cwd); putBundle("env", Bundle().apply { env.forEach { (k, v) -> putString(k, v) } }); limits(network, seconds, memoryMb, terminal, columns, rows) }))
    private fun Bundle.limits(net: Boolean, s: Int, m: Int, t: Boolean, c: Int, r: Int) { putBoolean("network", net); putInt("seconds", s); putInt("memory", m); putBoolean("terminal", t); putInt("columns", c); putInt("rows", r) }

    /** Asks the user to install languages, tools, or any package of Alpine Linux. Always throws [Needs], since the user decides. */
    fun install(vararg what: String) { ask("install", null, Bundle().apply { putStringArray("what", arrayOf(*what)) }) }

    /** Your folder in the sandbox. It stays until you remove it or the app is uninstalled. */
    fun put(path: String, data: ByteArray, run: Boolean = false) { ask("put", path, Bundle().apply { putByteArray("data", data); putBoolean("run", run) }) }
    /** For files over 500 KB: hand over an open file. */
    fun put(path: String, file: ParcelFileDescriptor, run: Boolean = false) { ask("put", path, Bundle().apply { putParcelable("file", file); putBoolean("run", run) }) }
    @Suppress("DEPRECATION") fun get(path: String): InputStream = ParcelFileDescriptor.AutoCloseInputStream(ask("get", path).getParcelable("file")!!)
    fun list(path: String = ""): String = ask("list", path).getString("files")!!
    fun remove(path: String) { ask("remove", path) }

    private fun ask(m: String, a: String? = null, x: Bundle? = null): Bundle {
        val b = try { c.contentResolver.call(DOOR, m, a, x) } catch (e: SecurityException) { throw Failed("Add the RUN_CODE permission to your manifest") } catch (e: IllegalArgumentException) { null } ?: throw Failed("This phone has no Forge")
        val why = b.getStringArray("reasons")?.toList().orEmpty(); @Suppress("DEPRECATION")
        b.getString("need")?.let { throw Needs(it, b.getString("message") ?: it, b.getParcelable("ask")!!, why) }
        if (b.getBoolean("blocked")) throw Blocked(b.getString("error")!!, why); b.getString("error")?.let { throw Failed(it) }; return b
    }
}
