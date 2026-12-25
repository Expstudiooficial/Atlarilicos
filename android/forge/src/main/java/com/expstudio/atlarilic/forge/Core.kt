package com.expstudio.atlarilic.forge

import android.content.Context
import android.net.ConnectivityManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.NetworkCapabilities
import com.expstudio.atlarilic.kit.EngineError
import com.expstudio.atlarilic.kit.Native
import com.expstudio.atlarilic.kit.P
import com.expstudio.atlarilic.kit.objects
import com.expstudio.atlarilic.kit.strings
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.OutputStream
import java.security.MessageDigest

class Lang(o: JSONObject) {
    val id: String = o.getString("id"); val name: String = o.getString("name"); val file: String = o.getString("file"); val hello: String = o.getString("hello")
    val build = o.getJSONArray("build").strings(); val run = o.getJSONArray("run").strings(); val get = o.getInt("get"); val keep = o.getInt("keep")
}

/** Talks to the Forge service, which owns the compilers and the sandboxes. */
object Core {
    private const val OUT = 1; private const val ERR = 2; private const val END = 3; private const val DATA = 4; private const val DONE = 5; private const val SIZE = 7
    val langs: List<Lang> by lazy { Native.obj("forge.langs").getJSONArray("languages").objects().map(::Lang) }
    fun lang(id: String) = langs.find { it.id == id }
    fun byFile(name: String) = langs.find { it.file.substringAfterLast('.').equals(name.substringAfterLast('.', ""), true) }

    /** One open question. Closing it stops whatever runs. */
    class Talk(q: JSONObject) : AutoCloseable {
        private val s = LocalSocket()
        init {
            runCatching { s.connect(LocalSocketAddress("forge", LocalSocketAddress.Namespace.RESERVED)) }.onFailure { throw EngineError("Running code needs Atlarilic OS 1.2 or newer, and its service is not running") }
            send(0, q.toString().toByteArray())
        }
        @Synchronized private fun send(k: Int, b: ByteArray, n: Int = b.size) { val m = ByteArray(n + 5); m[0] = k.toByte(); for (i in 0..3) m[1 + i] = (n ushr (24 - 8 * i)).toByte(); b.copyInto(m, 5, 0, n); s.outputStream.write(m) }
        fun data(b: ByteArray, n: Int = b.size) = send(DATA, b, n)
        fun done() = send(DONE, ByteArray(0))
        fun size(cols: Int, rows: Int) = send(SIZE, byteArrayOf((cols shr 8).toByte(), cols.toByte(), (rows shr 8).toByte(), rows.toByte()))
        fun end(out: (Boolean, ByteArray) -> Unit = { _, _ -> }): Any? {
            val i = DataInputStream(s.inputStream.buffered())
            while (true) {
                val k = runCatching { i.readUnsignedByte() }.getOrElse { throw EngineError("Stopped") }; val b = ByteArray(i.readInt()); i.readFully(b)
                when (k) { OUT, ERR -> out(k == ERR, b); END -> { val o = JSONObject(String(b)); if (o.has("error")) throw EngineError(o.getString("error")); return o.opt("ok") } }
            }
        }
        /** Hanging up also wakes a reader. */
        override fun close() { runCatching { s.shutdownInput() }; runCatching { s.shutdownOutput() }; runCatching { s.close() } }
    }
    fun ask(cmd: String, vararg a: Pair<String, Any?>, body: ByteArray? = null, out: (Boolean, ByteArray) -> Unit = { _, _ -> }): Any? {
        val q = JSONObject().put("cmd", cmd); for ((k, v) in a) q.put(k, if (v is Collection<*>) JSONArray(v) else v)
        return Talk(q).use { t -> if (body != null) { var i = 0; while (i < body.size) { val n = minOf(1 shl 20, body.size - i); t.data(body.copyOfRange(i, i + n)); i += n }; t.done() }; t.end(out) }
    }
    fun state() = ask("state") as JSONObject
    fun has(id: String) = runCatching { id in state().getJSONArray("languages").strings() }.getOrDefault(false)

    /** Name servers for programs in the sandbox. A VPN covers apps, not them, so with a VPN on they stay offline. */
    fun dns(c: Context): List<String> {
        val m = c.getSystemService(ConnectivityManager::class.java); val n = m.activeNetwork ?: throw EngineError("There is no internet connection")
        if (m.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true) throw EngineError("A VPN is on. Programs here would go around it, so they stay offline until it is off")
        return m.getLinkProperties(n)?.dnsServers.orEmpty().mapNotNull { it.hostAddress }
    }
    /** What is not a language here, but useful beside one. */
    class Extra(o: JSONObject) { val id: String = o.getString("id"); val name: String = o.getString("name"); val keep = o.getInt("keep") }
    val extras: List<Extra> by lazy { Native.obj("forge.langs").getJSONArray("extra").objects().map(::Extra) }
    fun nameOf(id: String) = lang(id)?.name ?: extras.find { it.id == id }?.name ?: id
    private const val SERVER = "https://dl-cdn.alpinelinux.org/alpine"
    /** A nearer copy of the package server, if the user named one. */
    private fun from() = P.s("server").trim().trimEnd('/').ifEmpty { SERVER }
    fun install(c: Context, all: List<String>, say: (String) -> Unit) {
        val dns = dns(c); val s = state()
        if (!s.getBoolean("base")) {
            say("Getting the base system"); val b = java.net.URL(s.getString("url").replace(SERVER, from())).openConnection().run { connectTimeout = 15000; readTimeout = 30000; getInputStream().use { it.readNBytesCompat(s.getInt("size") + 1) } }
            ask("base", body = b)
        }
        say("Downloading")
        val (what, more) = all.partition { x -> lang(x) != null || extras.any { it.id == x } }
        ask("add", "what" to what, "packages" to more, "dns" to dns, "from" to from()) { _, b -> String(b).lines().lastOrNull { it.isNotBlank() }?.let { say(it.take(80)) } }
    }
    private fun java.io.InputStream.readNBytesCompat(n: Int): ByteArray { val o = java.io.ByteArrayOutputStream(); val b = ByteArray(65536); while (o.size() < n) { val r = read(b); if (r < 0) break; o.write(b, 0, r) }; return o.toByteArray() }

    class Verdict(o: JSONObject) { val level: String = o.getString("level"); val network = o.getBoolean("network"); val why = o.getJSONArray("reasons").objects().map { val l = it.getInt("line"); it.getString("what") + if (l > 0) " (line $l)" else "" } }
    fun check(code: String) = Verdict(Native.obj("forge.check", "code" to code))
    /** Looks at a file on its way into the sandbox: programs by the words inside, scripts as text. */
    fun checkFile(f: java.io.File) = Verdict(Native.obj("forge.file", "path" to f.path))
    fun hash(b: String) = MessageDigest.getInstance("SHA-256").digest(b.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Builds and runs. `ended` says how it went; the output arrives while it runs. */
    class Work(val lang: Lang?, val files: Map<String, ByteArray>, val args: List<String>, val box: Int, val net: List<String>?, val secs: Int, val mem: Int, val cwd: String = "", val env: Map<String, String> = emptyMap(), private var tty: Pair<Int, Int>? = null, val flow: Boolean = false) {
        @Volatile private var talk: Talk? = null; @Volatile var stopped = false; private set
        private val early = java.io.ByteArrayOutputStream(); private var shut = false
        fun stop() { stopped = true; talk?.close() }
        fun type(b: ByteArray, n: Int = b.size) { synchronized(early) { val t = talk; if (t != null && running) runCatching { t.data(b, n) } else early.write(b, 0, n) } }
        fun noMore() { synchronized(early) { shut = true; if (running) runCatching { talk?.done() } } }
        private var running = false
        fun size(cols: Int, rows: Int) = synchronized(early) { if (tty == null) throw EngineError("This program has no terminal"); tty = cols to rows; if (running) runCatching { talk?.size(cols, rows) } }
        private fun step(argv: List<String>, last: Boolean, out: (Boolean, ByteArray) -> Unit): JSONObject {
            val q = JSONObject().put("cmd", "run").put("box", box).put("argv", JSONArray(argv)).put("secs", if (last) secs else 600).put("mem", (if (last) mem else maxOf(mem, 3000)).toLong() shl 20)
            if (cwd.isNotEmpty()) q.put("cwd", cwd); if (env.isNotEmpty()) q.put("env", JSONObject(env)); tty?.let { if (last) q.put("tty", JSONArray(listOf(it.first, it.second))).put("max", Long.MAX_VALUE) }
            if (flow && last) q.put("max", Long.MAX_VALUE).put("files", 4L shl 30).put("chip", true)
            if (net != null) q.put("net", true).put("dns", JSONArray(net)); if (stopped) throw EngineError("Stopped")
            val t = Talk(q); talk = t; if (stopped) t.close()
            synchronized(early) { if (last) { running = true; if (early.size() > 0) t.data(early.toByteArray()); if (shut) t.done() } else t.done() }
            return try { t.end(out) as JSONObject } finally { t.close(); talk = null }
        }
        fun go(out: (Boolean, ByteArray) -> Unit): JSONObject {
            for ((n, b) in files) ask("put", "box" to box, "path" to n, body = b)
            if (lang == null) return step(args, true, out).put("stage", "run")
            if (lang.build.isNotEmpty()) { val r = step(lang.build, false, out); if (r.getInt("code") != 0) return r.put("stage", "build") }
            return step(lang.run + args, true, out).put("stage", "run")
        }
    }
}
fun OutputStream.put(b: ByteArray) { write(b); flush() }
