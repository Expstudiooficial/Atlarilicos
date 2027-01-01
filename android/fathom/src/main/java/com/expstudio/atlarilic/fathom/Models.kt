package com.expstudio.atlarilic.fathom

import android.app.*
import android.content.*
import android.net.Uri
import android.os.*
import com.expstudio.atlarilic.kit.*
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class Offer(val name: String, val about: String, val url: String, val size: Long, val sha: String) { val file get() = url.substringAfterLast('/') }
object Models {
    private const val U = "https://huggingface.co/unsloth"
    /** One fixed version, so nobody can swap the file later. */
    private const val G = "gemma-4-E4B-it-qat-GGUF/resolve/8c5a9e4fd5482e2be20fe0bf013b4c262a8f4265"
    /** What Gemma sees with. The file also holds ears we do not use, so only the other two parts of it are fetched: 370 MB, not 990. */
    const val EYES = "gemma-4-E4B.eyes"
    private val eyes = Offer("Gemma's eyes", "", "$U/$G/mmproj-F16.gguf", 370320064, "8d280c60c68c3f41de53cc3cd9983eeb15a16e575e84d68198054dd9da67ae10")
    private val seen = listOf(0L to 84672L, 620137280L to 990372672L)
    @Volatile var now: String? = null; @Volatile var ctx = 0; @Volatile var info: org.json.JSONObject? = null
    /** All Apache 2.0. Size and checksum are fixed here, so a changed file is refused. */
    val offers = listOf(
        Offer("Qwen3 0.6B", "Quick on any phone. Also the helper for the bigger ones.", "$U/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_K_M.gguf", 396705472, "ac2d97712095a558e31573f62f466a3f9d93990898b0ec79d7c974c1780d524a"),
        Offer("Qwen3 1.7B", "Good everyday answers.", "$U/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf", 1107409472, "b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897"),
        Offer("Qwen3 4B", "Stronger. Fits in memory on 8 GB phones.", "$U/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf", 2497281312, "f6f851777709861056efcdad3af01da38b31223a3ba26e61a4f8bf3a2195813a"),
        Offer("Qwen3 8B", "Strong. Streams from storage on most phones.", "$U/Qwen3-8B-GGUF/resolve/main/Qwen3-8B-Q4_K_M.gguf", 5027784512, "120307ba529eb2439d6c430d94104dabd578497bc7bfe7e322b5d9933b449bd4"),
        Offer("Qwen3 30B (experts)", "The big one. Made for streaming: it only reads the parts it needs.", "$U/Qwen3-30B-A3B-GGUF/resolve/main/Qwen3-30B-A3B-Q4_0.gguf", 17379988032, "8b8e9febb6ed326d91a016f5d465cf5b55a0b328d157a43e2242fda71fde9c40"),
        Offer("Gemma 4 E4B", "For Atla. Uses tools and can look at the screen. Fast with 8 GB of memory, streams with less.", "$U/$G/gemma-4-E4B-it-qat-UD-Q4_K_XL.gguf", 4215695776, "df0fd4ee07072c607c29a0a1cb4f98918426cca12f45a2776bdd6ee6d09a4de3"),
    )
    fun dir(c: Context) = File(c.getExternalFilesDir(null) ?: c.filesDir, "models").apply { mkdirs() }
    fun have(c: Context) = dir(c).listFiles()?.filter { it.name.endsWith(".gguf") }?.sortedBy { it.length() } ?: emptyList()
    fun ram(c: Context): ActivityManager.MemoryInfo = ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
    @Volatile var stop = false; @Volatile var got = 0L; @Volatile var busy: String? = null
    fun fetch(c: Context, o: Offer) { pull(c, o, o.file, listOf(0L to o.size)); if (o.file.startsWith("gemma-4") && !File(dir(c), EYES).exists()) pull(c, eyes, EYES, seen) }
    /** Continues where it stopped, then checks every byte before the model may be used. */
    private fun pull(c: Context, o: Offer, name: String, parts: List<Pair<Long, Long>>) {
        val out = File(dir(c), name); if (out.exists()) return; val part = File(out.path + ".part"); val whole = parts.size == 1; if (dir(c).usableSpace < (if (whole) o.size else o.size * 2) - part.length() + (500L shl 20)) throw EngineError("This needs ${size(o.size)} and there is ${size(dir(c).usableSpace)} free")
        stop = false; busy = o.name; try {
            var tries = 0
            while (part.length() < o.size) {
                got = part.length(); var past = 0L; val (from, to) = parts.first { (a, b) -> (got < past + b - a).also { if (!it) past += b - a } }; val at = from + got - past; val end = past + to - from
                try {
                    val u = URL(o.url).openConnection() as HttpURLConnection; u.connectTimeout = 20_000; u.readTimeout = 30_000; if (at > 0 || !whole) u.setRequestProperty("Range", "bytes=$at-${to - 1}")
                    if (u.responseCode == 200 && (at > 0 || !whole)) { if (!whole) throw EngineError("The download site cannot send parts of a file"); part.delete(); got = 0 } else if (u.responseCode !in listOf(200, 206)) throw EngineError("The download site answered ${u.responseCode}")
                    RandomAccessFile(part, "rw").use { f -> f.seek(got); u.inputStream.use { i -> val b = ByteArray(1 shl 18); while (true) { if (stop) throw EngineError("Paused. Start it again to continue."); val n = i.read(b); if (n < 0) break; if (got + n > end) throw EngineError("The file is not the expected size"); f.write(b, 0, n); got += n } } }; tries = 0
                } catch (e: java.io.IOException) { if (++tries > 5) throw EngineError("The connection keeps dropping. Start it again to continue."); Thread.sleep(2000L * tries) }
            }
            busy = "${o.name}, checking"; val d = MessageDigest.getInstance("SHA-256"); got = 0; part.inputStream().use { i -> val b = ByteArray(1 shl 20); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n); got += n } }
            if (d.digest().joinToString("") { "%02x".format(it) } != o.sha) { part.delete(); throw EngineError("The download was damaged and has been removed. Please try again.") }
            if (whole) { if (!part.renameTo(out)) throw EngineError("The model could not be saved"); return }
            // Each part goes back to its own place. What was left out stays an empty space that takes no room.
            val t = File(out.path + ".new"); t.delete(); RandomAccessFile(t, "rw").use { f -> f.setLength(parts.last().second); part.inputStream().use { i -> val b = ByteArray(1 shl 20); for ((a, z) in parts) { f.seek(a); var left = z - a; while (left > 0) { val n = i.read(b, 0, minOf(left, b.size.toLong()).toInt()); if (n < 0) throw EngineError("The model could not be saved"); f.write(b, 0, n); left -= n } } } }
            if (!t.renameTo(out)) throw EngineError("The model could not be saved"); part.delete()
        } finally { busy = null }
    }
    /** Full speed when the whole model fits in free memory with room to spare, streaming otherwise. */
    fun fits(c: Context, f: File) = f.length() * 5 / 4 < ram(c).availMem - ram(c).threshold
    @Synchronized fun load(c: Context, f: File, ctx: Int = 0): org.json.JSONObject { now = null; info = null; return Native.obj("fathom.load", "path" to f.path, "full" to when (P.s("mode")) { "fast" -> true; "stream" -> false; else -> fits(c, f) }, "ram_mb" to P.i("ram_mb"), "ctx" to maxOf(P.i("ctx"), ctx), "threads" to P.i("threads"), "drop_cache" to P.b("drop_cache"),
        "helper" to P.s("helper").let { h -> if (h.isEmpty()) (if (P.s("mode") != "fast" && !fits(c, f)) have(c).firstOrNull { it != f && it.length() < 700_000_000 && it.length() * 6 < f.length() }?.path ?: "" else "") else File(dir(c), h).takeIf { it.exists() && it != f }?.path ?: "" }).also { now = f.name; info = it; this.ctx = maxOf(P.i("ctx"), ctx) } }
}

/** Keeps downloads, answers and the server going when Fathom is not on screen. */
class Work : Service() {
    private var lock: PowerManager.WakeLock? = null
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        P.init(this); if (i?.action == "stop") { Models.stop = true; runCatching { Native.ask("fathom.unserve") }; runCatching { Native.ask("fathom.stop") }; stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY }
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("work", "Working", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "work").setSmallIcon(R.drawable.mark_fathom).setContentTitle("AI Chat is working").setContentText(i?.getStringExtra("what") ?: "").setOngoing(true).setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, Main::class.java), 67108864)).addAction(Notification.Action.Builder(null, "Stop", PendingIntent.getService(this, 1, Intent(this, Work::class.java).setAction("stop"), 67108864)).build()).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n)
        if (lock == null) lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fathom:work").apply { acquire(12 * 3_600_000L) }
        return START_NOT_STICKY
    }
    override fun onDestroy() { lock?.release(); lock = null }
    companion object { fun on(c: Context, what: String) { runCatching { c.startForegroundService(Intent(c, Work::class.java).putExtra("what", what)) } }; fun off(c: Context) { c.stopService(Intent(c, Work::class.java)) } }
}
