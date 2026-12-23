package com.expstudio.atlarilic.kit

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

class EngineError(message: String) : Exception(message)

/** The Rust engines. Every call is a JSON question and a JSON answer. */
object Native {
    init { System.loadLibrary("bridge") }
    @JvmStatic private external fun call(q: ByteArray): ByteArray

    private val pool = Executors.newCachedThreadPool()
    val ui = Handler(Looper.getMainLooper())

    fun ask(method: String, vararg args: Pair<String, Any?>): Any {
        val q = JSONObject().put("m", method)
        for ((k, v) in args) q.put(k, wrap(v))
        val r = JSONObject(String(call(q.toString().toByteArray()), Charsets.UTF_8))
        if (r.has("error")) throw EngineError(r.getString("error"))
        return r.get("ok")
    }
    fun obj(method: String, vararg args: Pair<String, Any?>) = ask(method, *args) as JSONObject
    fun arr(method: String, vararg args: Pair<String, Any?>) = ask(method, *args) as JSONArray

    private fun wrap(v: Any?): Any = when (v) {
        null -> JSONObject.NULL
        is Collection<*> -> JSONArray().also { a -> v.forEach { a.put(wrap(it)) } }
        is Map<*, *> -> JSONObject().also { o -> v.forEach { (k, x) -> o.put(k.toString(), wrap(x)) } }
        else -> v
    }
    /** Work off the main thread, then come back to it. */
    fun <T> run(work: () -> T, fail: (String) -> Unit = {}, done: (T) -> Unit) {
        pool.execute {
            val r = runCatching(work)
            ui.post { r.fold(done) { fail(it.message ?: "Something went wrong") } }
        }
    }
}
fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }
fun JSONArray.strings(): List<String> = List(length()) { getString(it) }
