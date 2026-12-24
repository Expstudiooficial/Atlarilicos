package com.expstudio.atlarilic.kit

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.view.Surface
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** How the system apps reach Crew, the helper that may tap, type and change Android's settings. Works only on Atlarilic OS. */
object Grip {
    const val BELL = "atlarilic.crew"; const val NAME = "com.expstudio.atlarilic.Crew"
    /** Lets Crew notice when this app dies, so nothing keeps tapping without a way to stop it. */
    private val me = Binder()
    @Volatile private var now: IBinder? = null; @Volatile private var wait = CountDownLatch(1)
    internal fun take(b: IBinder) { now = b; wait.countDown() }
    /** Crew hands its connection to this app's own door, so a stranger listening on the same name gets nothing. Never call this on the main thread. */
    @Synchronized private fun reach(): IBinder {
        now?.let { if (it.pingBinder()) return it }; now = null; wait = CountDownLatch(1)
        runCatching { LocalSocket().use { s -> s.connect(LocalSocketAddress(BELL)); s.soTimeout = 5000; s.inputStream.read() } }.onFailure { throw EngineError("This needs Atlarilic OS, and its helper is not running") }
        wait.await(5, TimeUnit.SECONDS); return now ?: throw EngineError("The system helper did not answer")
    }
    fun ask(m: String, vararg a: Pair<String, Any?>, surface: Surface? = null): Any? {
        val q = JSONObject().put("m", m); for ((k, v) in a) q.put(k, v ?: JSONObject.NULL)
        val b = reach(); val d = Parcel.obtain(); val r = Parcel.obtain()
        try { d.writeInterfaceToken(NAME); d.writeString(q.toString()); if (surface != null) { d.writeInt(1); surface.writeToParcel(d, 0) } else d.writeInt(0); d.writeStrongBinder(me); b.transact(1, d, r, 0); r.readException(); val o = JSONObject(r.readString()!!); if (o.has("error")) throw EngineError(o.getString("error")); return o.opt("ok").takeIf { it != JSONObject.NULL } }
        finally { d.recycle(); r.recycle() }
    }
    fun arr(m: String, vararg a: Pair<String, Any?>) = ask(m, *a) as? JSONArray ?: JSONArray()
    val here: Boolean get() = runCatching { reach() }.isSuccess
}
/** Where Crew delivers. Only Android's shell, which Crew runs as, may use it. */
class Door : ContentProvider() {
    override fun onCreate() = true
    override fun call(m: String, a: String?, x: Bundle?): Bundle? { if (Binder.getCallingUid() != 2000 || m != "grip") throw SecurityException("no"); x?.getBinder("grip")?.let(Grip::take); return null }
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun getType(u: Uri): String? = null
    override fun insert(u: Uri, v: ContentValues?): Uri? = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}
