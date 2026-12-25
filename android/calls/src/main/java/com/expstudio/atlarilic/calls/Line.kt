package com.expstudio.atlarilic.calls

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CallLog
import android.telecom.*
import android.telecom.Call
import com.expstudio.atlarilic.kit.*

/** The running calls. Android starts this service when a call begins and ends it with the last one. */
class Line : InCallService() {
    companion object {
        var me: Line? = null; private val watch = LinkedHashSet<() -> Unit>(); val who = HashMap<Call, Folk?>()
        fun listen(f: () -> Unit) { watch += f }; fun leave(f: () -> Unit) { watch -= f }; fun tell() = Native.ui.post { watch.toList().forEach { it() } }
        /** The call that matters most: one that rings, then the one being spoken on. */
        fun main(): Call? { val l = me?.calls.orEmpty().filter { it.parent == null }; return l.firstOrNull { it.state() == Call.STATE_RINGING } ?: l.firstOrNull { it.state() == Call.STATE_SELECT_PHONE_ACCOUNT } ?: l.firstOrNull { it.state() in listOf(Call.STATE_DIALING, Call.STATE_CONNECTING, Call.STATE_NEW) } ?: l.firstOrNull { it.state() == Call.STATE_ACTIVE } ?: l.firstOrNull { it.state() == Call.STATE_HOLDING } ?: l.firstOrNull() }
        @Suppress("DEPRECATION") fun Call.state() = state
        fun Call.number(): String = details?.handle?.schemeSpecificPart.orEmpty()
        fun Call.can(c: Int) = details?.can(c) == true
        fun name(c: Context, k: Call): String { val d = k.details; return if (d?.hasProperty(Call.Details.PROPERTY_CONFERENCE) == true) "Group call" else who[k]?.name ?: d?.callerDisplayName?.ifEmpty { null } ?: k.number().ifEmpty { null }?.let { if (d?.handle?.scheme == "voicemail") "Voicemail" else Folks.pretty(c, it) } ?: "Hidden number" }
    }
    private val back = object : Call.Callback() {
        override fun onStateChanged(c: Call, s: Int) { if (s == Call.STATE_ACTIVE && P.b("buzz_on")) buzz(40); if (s == Call.STATE_DISCONNECTED) { if (P.b("buzz_off")) buzz(90) }; show(); tell() }
        override fun onDetailsChanged(c: Call, d: Call.Details) { tell() }; override fun onConferenceableCallsChanged(c: Call, l: MutableList<Call>) { tell() }; override fun onChildrenChanged(c: Call, l: MutableList<Call>) { tell() }
        override fun onPostDialWait(c: Call, rest: String) { wait = c to rest; tell() }
    }
    var wait: Pair<Call, String>? = null
    private var voice: android.speech.tts.TextToSpeech? = null
    private val flip by lazy { Flip(this) { main()?.takeIf { it.state() == Call.STATE_RINGING }?.let { quiet() } } }
    override fun onCreate() { super.onCreate(); P.init(this); Pearl.load(this); me = this }
    override fun onDestroy() { me = null; who.clear(); flip.stop(); voice?.shutdown(); note.cancel(CALL); note.cancel(RING); super.onDestroy(); tell() }
    override fun onCallAdded(c: Call) {
        me = this; c.registerCallback(back); val n = c.number(); val rings = c.state() == Call.STATE_RINGING
        Native.run({ Folks.who(this, n) }) { who[c] = it; show(); tell(); if (rings && c.state() == Call.STATE_RINGING && P.b("say_name")) say("Call from " + name(this, c)) }
        if (rings) { if (P.b("flip")) flip.start() } else startActivity(Intent(this, Talk::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        show(); tell()
    }
    override fun onCallRemoved(c: Call) { c.unregisterCallback(back); who.remove(c); if (wait?.first == c) wait = null; if (calls.isEmpty()) flip.stop(); show(); tell() }
    @Deprecated("Deprecated in Java") override fun onCallAudioStateChanged(a: CallAudioState?) = tell().let { }
    override fun onBringToForeground(pad: Boolean) = startActivity(Intent(this, Talk::class.java).putExtra("pad", pad).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    override fun onSilenceRinger() { voice?.stop() }
    fun quiet() { voice?.stop(); runCatching { getSystemService(TelecomManager::class.java).silenceRinger() } }
    private fun say(t: String) { voice = android.speech.tts.TextToSpeech(this) { if (it == 0) voice?.speak(t, 0, Bundle().apply { putInt(android.speech.tts.TextToSpeech.Engine.KEY_PARAM_STREAM, android.media.AudioManager.STREAM_RING) }, "who") } }
    private fun buzz(ms: Long) { @Suppress("DEPRECATION") getSystemService(android.os.Vibrator::class.java)?.vibrate(android.os.VibrationEffect.createOneShot(ms, 180)) }

    private val note get() = getSystemService(NotificationManager::class.java)
    private fun press(what: String) = PendingIntent.getBroadcast(this, what.hashCode(), Intent(this, Press::class.java).setAction(what), PendingIntent.FLAG_IMMUTABLE)
    /** A ringing call covers the screen when the phone is locked and is a banner with two buttons when it is in use. */
    fun show() {
        note.createNotificationChannel(NotificationChannel("ring", "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); lockscreenVisibility = Notification.VISIBILITY_PUBLIC }); note.createNotificationChannel(NotificationChannel("call", "Running call", NotificationManager.IMPORTANCE_LOW))
        val c = main(); val s = c?.state(); if (c == null || s == Call.STATE_DISCONNECTED || s == Call.STATE_DISCONNECTING) { note.cancel(RING); note.cancel(CALL); return }
        val open = PendingIntent.getActivity(this, 1, Intent(this, Talk::class.java), PendingIntent.FLAG_IMMUTABLE); val name = name(this, c); val rings = s == Call.STATE_RINGING
        // Android lets a button open a screen only if the button does it itself.
        val yes = PendingIntent.getActivity(this, 2, Intent(this, Talk::class.java).setAction("yes"), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, if (rings) "ring" else "call").setSmallIcon(R.drawable.ic_phone).setContentTitle(name).setOngoing(true).setContentIntent(open).setCategory(Notification.CATEGORY_CALL).setColor(Pearl.look.accent)
        if (rings) { note.cancel(CALL); b.setContentText("is calling").setFullScreenIntent(open, true); if (Build.VERSION.SDK_INT >= 31) b.style = Notification.CallStyle.forIncomingCall(Person.Builder().setName(name).setImportant(true).build(), press("no"), yes) else b.addAction(Notification.Action.Builder(null, "Decline", press("no")).build()).addAction(Notification.Action.Builder(null, "Answer", yes).build()) }
        else { note.cancel(RING); val t = c.details.connectTimeMillis; b.setContentText(if (s == Call.STATE_HOLDING) "On hold" else if (s == Call.STATE_ACTIVE) "On the phone" else "Calling"); if (s == Call.STATE_ACTIVE && t > 0) b.setUsesChronometer(true).setWhen(t).setShowWhen(true); b.addAction(Notification.Action.Builder(null, "Hang up", press("end")).build()).addAction(Notification.Action.Builder(null, if (callAudioState?.isMuted == true) "Microphone on" else "Mute", press("mute")).build()) }
        note.notify(if (rings) RING else CALL, b.build())
    }
    @Suppress("DEPRECATION") fun mute() { setMuted(callAudioState?.isMuted != true); Native.ui.postDelayed({ show(); tell() }, 200) }
    @Suppress("DEPRECATION") fun route(r: Int) = setAudioRoute(r)
}
const val RING = 11; const val CALL = 12
/** The buttons in the banner. */
class Press : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { val k = with(Line) { main() }; when (i.action) { "no" -> k?.reject(false, null); "end" -> k?.disconnect(); "mute" -> Line.me?.mute(); "remind" -> { P.init(c); Pearl.load(c); val n = i.getStringExtra("n").orEmpty(); val m = c.getSystemService(NotificationManager::class.java); m.createNotificationChannel(NotificationChannel("main", "Alerts", NotificationManager.IMPORTANCE_HIGH)); m.notify(n.hashCode(), Notification.Builder(c, "main").setSmallIcon(R.drawable.ic_phone).setContentTitle("Call back " + i.getStringExtra("name")).setContentText("You asked to be reminded").setAutoCancel(true).setContentIntent(PendingIntent.getActivity(c, n.hashCode(), Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", n, null), c, Main::class.java), PendingIntent.FLAG_IMMUTABLE)).build()) } } } }
/** Decides before the phone rings, by the rules under Unwanted calls. */
class Sift : CallScreeningService() {
    override fun onScreenCall(d: Call.Details) {
        val r = CallResponse.Builder(); if (Build.VERSION.SDK_INT >= 29 && d.callDirection != Call.Details.DIRECTION_INCOMING) return respondToCall(d, r.build()); P.init(this); val n = d.handle?.schemeSpecificPart.orEmpty()
        Native.run({ if (n.isEmpty()) P.s("block_hidden") else if (P.s("block_strangers") != "ring" && Folks.may(this) && Folks.who(this, n) == null && !recent(n)) P.s("block_strangers") else "ring" }, { respondToCall(d, r.build()) }) { w ->
            if (w == "decline") r.setDisallowCall(true).setRejectCall(true).setSkipCallLog(false).setSkipNotification(false) else if (w == "quiet" && Build.VERSION.SDK_INT >= 29) r.setSilenceCall(true); respondToCall(d, r.build()) }
    }
    /** Somebody you called yourself in the last weeks may ring. */
    private fun recent(n: String) = checkSelfPermission(android.Manifest.permission.READ_CALL_LOG) == 0 && with(Folks) { contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf("number"), "type=2 AND date>?", arrayOf("${System.currentTimeMillis() - 30 * 86400000L}"), null).each { it.getString(0).orEmpty() } }.any { Native.ask("strand.same", "a" to it, "b" to n) == true }
}
/** Tells when the phone is laid on its face. */
class Flip(c: Context, val f: () -> Unit) : android.hardware.SensorEventListener {
    private val m = c.getSystemService(android.hardware.SensorManager::class.java); private var up = false; private var on = false
    fun start() { up = false; if (!on) m.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER)?.let { m.registerListener(this, it, 200000); on = true } }
    fun stop() { if (on) m.unregisterListener(this); on = false }
    override fun onSensorChanged(e: android.hardware.SensorEvent) { val z = e.values[2]; if (z > 3) up = true; if (up && z < -8) { up = false; f(); stop() } }
    override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
}
