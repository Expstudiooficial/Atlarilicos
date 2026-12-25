package com.expstudio.atlarilic.porthole

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.ParcelFileDescriptor
import com.expstudio.atlarilic.kit.*
import kotlin.concurrent.thread

/** One running program: its picture, its sound and its end. */
class Session(private val c: Context, val app: App, val w: Int, val h: Int) {
    private val forge = Forge(c); private var job: Forge.Program? = null; private var tone: Forge.Program? = null
    @Volatile var id = 0L; private set
    /** "start", "windows" while Windows is being set up, "run" once the program itself starts. */
    @Volatile var stage = "start"; private set
    @Volatile var end: String? = null; private set
    @Volatile private var closed = false
    private val last = ArrayDeque<String>()

    /** Starts it. Off the main thread. */
    fun start() {
        Box.prepare(c, forge); val sound = P.b("sound")
        val p = forge.exec("sh", "start.sh", env = mapOf("PROGRAM" to app.path, "SCREEN" to "${w}x$h", "SOUND" to if (sound) "1" else "0"), network = P.b("net"), seconds = 30 * 86_400, memoryMb = 8192, stream = true); job = p
        if (closed) { p.stop(); return }
        id = (Native.ask("porthole.open", "read" to p.output.detachFd(), "write" to p.input.detachFd()) as Number).toLong()
        thread { runCatching { p.errors.bufferedReader().forEachLine { l -> when (l) { "@windows" -> stage = "windows"; "@run" -> { stage = "run"; if (sound && tone == null) thread { runCatching { listen() } } }; else -> synchronized(last) { last.add(l); if (last.size > 40) last.removeFirst() } } } } }
        thread { val e = runCatching { p.end() }.getOrNull(); runCatching { Box.search(forge) }; end = when { closed -> ""; e == null -> "Lost sight of the program"; "memory" in e.why -> "It needed more memory than Code allows. You can raise the limit in Code, under Options."; e.why.isNotEmpty() -> e.why; stage != "run" -> synchronized(last) { last.lastOrNull { it.isNotBlank() } } ?: "Windows did not start"; else -> "" } }
    }
    /** Sound comes as plain numbers through a second program. Whatever piles up is skipped, so sound stays with the picture. */
    private fun listen() {
        val p = forge.exec("sh", "-c", "n=0; while [ ! -p .x/sound ] && [ \$n -lt 100 ]; do n=\$((n+1)); sleep 0.1; done; exec cat .x/sound", seconds = 30 * 86_400, stream = true); tone = p; if (closed) { p.stop(); return }; p.input.close(); thread { runCatching { p.errors.use { it.readBytes() } } }
        val size = maxOf(AudioTrack.getMinBufferSize(44100, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT), 8192)
        val t = AudioTrack.Builder().setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).setAudioFormat(AudioFormat.Builder().setSampleRate(44100).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()).setBufferSizeInBytes(size).setTransferMode(AudioTrack.MODE_STREAM).build()
        try { t.play(); ParcelFileDescriptor.AutoCloseInputStream(p.output).use { i -> val b = ByteArray(4096); while (!closed) { if (i.available() > 48_000) i.skip(i.available() / 4 * 4L); var n = 0; while (n < b.size) { val r = i.read(b, n, b.size - n); if (r < 0) return; n += r }; t.write(b, 0, n) } } } finally { t.release() }
    }
    fun state() = if (id == 0L) null else runCatching { Native.obj("porthole.state", "id" to id) }.getOrNull()
    fun point(x: Int, y: Int, b: Int) = tell("porthole.point", "x" to x.coerceIn(0, w - 1), "y" to y.coerceIn(0, h - 1), "b" to b)
    fun key(name: String, down: Boolean) = tell("porthole.key", "key" to name, "down" to down)
    fun key(code: Int, sign: Int, down: Boolean) = tell("porthole.key", "code" to code, "sign" to sign, "down" to down)
    fun text(t: String) = tell("porthole.text", "text" to t)
    private fun tell(m: String, vararg a: Pair<String, Any?>) { if (id != 0L) runCatching { Native.ask(m, "id" to id, *a) } }
    fun close() { if (closed) return; closed = true; val i = id; val j = listOf(tone, job); id = 0; thread { j.forEach { runCatching { it?.stop() } }; if (i != 0L) runCatching { Native.ask("porthole.close", "id" to i) } } }
}
