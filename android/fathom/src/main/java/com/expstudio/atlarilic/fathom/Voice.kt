package com.expstudio.atlarilic.fathom

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.util.Base64
import com.expstudio.atlarilic.kit.*
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads answers aloud, when the phone has a voice. */
class Voice(c: Context) {
    private var ready = false; private var next: String? = null; private val t: TextToSpeech = TextToSpeech(c.applicationContext) { ready = it == TextToSpeech.SUCCESS; next?.let(::speak) }
    fun speak(s: String) { if (!ready) { next = s; return }; next = null; t.speak(s.replace(Regex("[*_`#]"), "").take(3500), TextToSpeech.QUEUE_FLUSH, null, "atla") }
    fun hush() { next = null; if (ready) t.stop() }
    fun close() = t.shutdown()
}

/** Turns speech into text: with the phone's own service if there is one, otherwise with Gemini. It listens only after a tap or when Atla was just opened, never in the background. */
class Ear(private val c: Context, private val level: (Float) -> Unit, private val part: (String) -> Unit, private val done: (String, String?) -> Unit) {
    private var r: SpeechRecognizer? = null; @Volatile private var on = false
    val open get() = on
    fun start() {
        on = true
        if (SpeechRecognizer.isRecognitionAvailable(c)) { r = SpeechRecognizer.createSpeechRecognizer(c).apply { setRecognitionListener(object : RecognitionListener {
            private fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: ""
            override fun onRmsChanged(v: Float) = level((v / 10f).coerceIn(0f, 1f)); override fun onPartialResults(b: Bundle?) = part(best(b)); override fun onResults(b: Bundle?) = end(best(b), null)
            override fun onError(e: Int) = end("", if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || e == SpeechRecognizer.ERROR_CLIENT) null else if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) "The speech service may not use the microphone" else "The speech service did not answer. You can type instead.")
            override fun onReadyForSpeech(b: Bundle?) {}; override fun onBeginningOfSpeech() {}; override fun onBufferReceived(b: ByteArray?) {}; override fun onEndOfSpeech() = level(0f); override fun onEvent(e: Int, b: Bundle?) {}
        }); startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)) }; return }
        Thread(::record, "ear").start()
    }
    private fun end(t: String, err: String?) { on = false; r?.destroy(); r = null; level(0f); done(t, err) }
    /** Ends early and takes what was heard so far. */
    fun finish() { on = false; r?.stopListening() }
    fun drop() { on = false; gone = true; r?.destroy(); r = null }
    @Volatile private var gone = false
    /** Records until it has been quiet for a moment, then Gemini writes it down. Nothing is saved. */
    @android.annotation.SuppressLint("MissingPermission") private fun record() {
        val rate = 16000; val out = java.io.ByteArrayOutputStream(); var err: String? = null
        try { val a = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 16000); if (a.state != AudioRecord.STATE_INITIALIZED) throw EngineError("The microphone is not free"); a.startRecording()
            try { val b = ShortArray(800); var quiet = 0; var spoke = false; var floor = 400.0; var n = 0
                while (on && n++ < 20 * 30) { val k = a.read(b, 0, b.size); if (k <= 0) break; var s = 0.0; for (i in 0 until k) s += b[i].toDouble() * b[i]; val v = kotlin.math.sqrt(s / k); if (!spoke) floor = minOf(floor, v + 60); val loud = v > floor * 2.5 + 120; if (loud) { spoke = true; quiet = 0 } else quiet++
                    Native.ui.post { level((v / 4000).toFloat().coerceIn(0f, 1f)) }; val bb = ByteBuffer.allocate(k * 2).order(ByteOrder.LITTLE_ENDIAN); for (i in 0 until k) bb.putShort(b[i]); out.write(bb.array()); if (spoke && quiet > 24 || !spoke && quiet > 120) break }
                if (!spoke) out.reset() } finally { a.stop(); a.release() }
        } catch (e: Exception) { err = e.message }
        if (gone) return; var t = ""
        if (err == null && out.size() > 0) { Native.ui.post { part("…") }; runCatching { val d = out.toByteArray(); val w = ByteBuffer.allocate(44 + d.size).order(ByteOrder.LITTLE_ENDIAN); w.put("RIFF".toByteArray()).putInt(36 + d.size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(d.size).put(d)
            val (c, b, _) = Net.ask(Native.obj("atla.hear", "service" to "gemini", "key" to Keys.get("gemini"), "model" to (P.data("model.gemini") ?: ""), "text" to Base64.encodeToString(w.array(), Base64.NO_WRAP))); if (c == 200) t = Native.ask("atla.heard_words", "text" to b) as String else err = "Gemini could not listen just now. You can type instead." }.onFailure { err = it.message } }
        if (!gone) Native.ui.post { if (!gone) end(t, err) }
    }
    companion object { /** Whether anything here can understand speech. */ fun can(c: Context) = SpeechRecognizer.isRecognitionAvailable(c) || Keys.has("gemini") }
}
