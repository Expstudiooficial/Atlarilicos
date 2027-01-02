package com.expstudio.atlarilic.shutter

import android.Manifest.permission.*
import android.app.*
import android.content.*
import android.content.pm.ActivityInfo
import android.graphics.*
import android.hardware.camera2.CameraCharacteristics as Of
import android.media.ExifInterface
import android.media.MediaActionSound
import android.net.Uri
import android.os.*
import android.provider.MediaStore
import android.view.*
import android.widget.*
import com.expstudio.atlarilic.kit.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.*

/** The screen of the camera. */
class Main : Activity() {
    private lateinit var eye: Eye; private lateinit var root: FrameLayout; private lateinit var face: SurfaceView; private lateinit var over: Over; private var top: LinearLayout? = null; private var low: LinearLayout? = null; private var thumb: ImageView? = null; private var push: Push? = null; private var clock: TextView? = null
    private var front = false; private var video = false; private var busy = false; private var on = false; private var began = 0L; private var last: Uri? = null; private var lastVideo = false; private var file: ParcelFileDescriptor? = null; private var saving: Uri? = null
    private val pics = java.util.concurrent.Executors.newSingleThreadExecutor(); private val noise by lazy { MediaActionSound() }; private var edge = Rect(); private var asked = false; private var shown = false
    /** Another app waits for one picture or one video. */
    private val forApp get() = intent.action == MediaStore.ACTION_IMAGE_CAPTURE || intent.action == MediaStore.ACTION_IMAGE_CAPTURE_SECURE || intent.action == MediaStore.ACTION_VIDEO_CAPTURE
    private val locked get() = getSystemService(KeyguardManager::class.java).isKeyguardLocked

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); P.init(this); Pearl.load(this); if (intent.action?.endsWith("_SECURE") == true) setShowWhenLocked(true)
        video = b?.getBoolean("video") ?: (intent.action == MediaStore.ACTION_VIDEO_CAPTURE || intent.action == MediaStore.INTENT_ACTION_VIDEO_CAMERA); front = b?.getBoolean("front") ?: (intent.getIntExtra("android.intent.extras.CAMERA_FACING", 0) == 1)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false); @Suppress("DEPRECATION") run { window.statusBarColor = 0; window.navigationBarColor = 0 }
        over = Over(this); eye = Eye(this, ::tell, { if (!isDestroyed) controls() }) { t -> over.tilt(t); if (on) clock?.text = "● %d:%02d".format((SystemClock.elapsedRealtime() - began) / 60000, (SystemClock.elapsedRealtime() - began) / 1000 % 60) }
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }; face = SurfaceView(this); root.addView(face, -1, -1); root.addView(over, -1, -1); setContentView(root)
        face.holder.addCallback(object : SurfaceHolder.Callback { override fun surfaceCreated(h: SurfaceHolder) { shown = true }; override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, t: Int) = fitPicture(); override fun surfaceDestroyed(h: SurfaceHolder) { shown = false; eye.show(null, Rect(), 1) } })
        root.setOnApplyWindowInsetsListener { _, i -> edge = if (Build.VERSION.SDK_INT >= 30) i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()).let { Rect(it.left, it.top, it.right, it.bottom) } else @Suppress("DEPRECATION") Rect(i.systemWindowInsetLeft, i.systemWindowInsetTop, i.systemWindowInsetRight, i.systemWindowInsetBottom); controls(); i }
        val pinch = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() { override fun onScale(d: ScaleGestureDetector): Boolean { zoom(eye.zoom * d.scaleFactor); return true } })
        val tap = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() { override fun onDown(e: MotionEvent) = true; override fun onSingleTapUp(e: MotionEvent): Boolean { eye.touch(e.x, e.y); over.focus(e.x, e.y); return true }
            override fun onFling(a: MotionEvent?, e: MotionEvent, x: Float, y: Float): Boolean { if (abs(x) > abs(y) * 2 && !on && !forApp) mode(x < 0); return true } })
        face.setOnTouchListener { v, e -> pinch.onTouchEvent(e); if (!pinch.isInProgress) tap.onTouchEvent(e); if (e.action == MotionEvent.ACTION_UP) v.performClick(); true }
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(0) { leave() }
    }
    override fun onSaveInstanceState(b: Bundle) { super.onSaveInstanceState(b); b.putBoolean("video", video); b.putBoolean("front", front) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); intent = i; if (i.action == MediaStore.INTENT_ACTION_VIDEO_CAMERA || i.action == MediaStore.ACTION_VIDEO_CAPTURE) video = true else if (i.action != Intent.ACTION_MAIN) video = false }
    @Deprecated("Deprecated in Java") override fun onBackPressed() = leave()
    private fun leave() { if (on) record() else finish() }
    override fun onResume() { super.onResume(); start(); newest() }
    override fun onPause() { super.onPause(); if (on) finishVideo(); eye.close() }
    override fun onDestroy() { super.onDestroy(); eye.quit(); pics.shutdown() }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); controls() }
    private fun tell(t: String) = over.say(t)

    private fun start() {
        if (checkSelfPermission(CAMERA) != 0) { controls(); if (!asked) { asked = true; requestPermissions(arrayOf(CAMERA, RECORD_AUDIO), 1) } else tell("The camera is not allowed yet. Tap the round button to change that."); return }
        val id = eye.pick(front); if (id == null) { controls(); tell("This device has no camera"); return }
        eye.level = P.b("level"); eye.flash = P.data("flash") ?: "off"; eye.open(id, video)
    }
    override fun onRequestPermissionsResult(r: Int, p: Array<out String>, g: IntArray) { super.onRequestPermissionsResult(r, p, g); if (checkSelfPermission(CAMERA) == 0) start() else tell("The camera is not allowed yet. Tap the round button to change that.") }
    private val turned get() = @Suppress("DEPRECATION") (if (Build.VERSION.SDK_INT >= 30) display?.rotation else windowManager.defaultDisplay.rotation) ?: 0
    private fun fitPicture() {
        if (!shown || root.width == 0) return; eye.screen = turned; val w = face.width; val h = face.height; val r = Rect(0, 0, w, h)
        if (w > h) r.right -= low?.width ?: 0 else if (!video) { r.top = edge.top + dp(56); r.bottom = h - (low?.height ?: 0); if (r.height() < h / 3) r.set(0, 0, w, h) }
        eye.show(face.holder.surface, r, h); over.area = r; over.invalidate()
    }
    private fun mode(v: Boolean) { if (v == video || on || busy) return; video = v; start(); controls() }

    private fun round(res: Int, about: String, lit: Boolean = false, f: () -> Unit) = iconButton(res, about, f).apply { setColorFilter(if (lit) LIT else Color.WHITE); background = drop(0x40000000) }
    private fun controls() {
        top?.let(root::removeView); low?.let(root::removeView); val wide = resources.configuration.orientation == 2; val i = eye.info; val lamp = i?.get(Of.FLASH_INFO_AVAILABLE) == true
        val t = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(edge.left + dp(8), edge.top + dp(4), edge.right + dp(8), dp(4)) }; top = t
        if (on) t.addView(label("● 0:00", 17f, Color.WHITE, true).apply { gravity = Gravity.CENTER; clock = this }, LinearLayout.LayoutParams(0, dp(48), 1f)) else {
            clock = null; val f = eye.flash
            if (lamp) t.addView(round(R.drawable.ic_flash, "Flash: ${if (video && f != "on") "off" else f}", f == "on" || f == "auto" && !video) { val n = if (video) (if (f == "on") "off" else "on") else when (f) { "off" -> "auto"; "auto" -> "on"; else -> "off" }; P.save("flash", n); eye.flash = n; eye.again(); tell(if (video) "Light $n" else "Flash $n"); controls() }, dp(48), dp(48))
            if (video) t.addView(round(R.drawable.ic_level, "Keep level", P.b("level")) { P.set("level", !P.b("level")); tell(if (P.b("level")) "The video stays level, however you turn the phone" else "Level is off"); start(); controls() }, dp(48), dp(48))
            if (video) t.addView(round(R.drawable.ic_wave, "Steady", P.s("steady") == "ours") { val on = P.s("steady") != "ours"; P.set("steady", if (on) "ours" else "off"); tell(if (on) "Steady: the bright frame moves against a shaking hand" else "Steady is off"); start(); controls() }, dp(48), dp(48))
            else t.addView(round(R.drawable.ic_clock, "Timer: ${P.s("timer")} seconds", P.s("timer") != "0") { val l = P.def("timer").choices; val n = l[(l.indexOf(P.s("timer")) + 1) % l.size]; P.set("timer", n); tell(if (n == "0") "No timer" else "Photo after $n seconds"); controls() }, dp(48), dp(48))
            t.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)); t.addView(round(R.drawable.ic_sun, "Set by hand", !eye.hand.off || eye.hand.bright != 0 || eye.hand.focus != null || eye.hand.white != 1) { byHand() }, dp(48), dp(48)); if (!locked) t.addView(round(R.drawable.ic_sliders, "Options") { startActivity(Intent(this, More::class.java)) }, dp(48), dp(48))
        }
        root.addView(t, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val b = LinearLayout(this).apply { orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(8), dp(8), dp(8), dp(8)); if (wide) setPadding(dp(8), edge.top, edge.right + dp(8), edge.bottom) else setPadding(0, dp(8), 0, edge.bottom + dp(12)) }; low = b
        val z = eye.zooms(); val steps = listOf(z.lower, 1f, 2f, 5f, 10f).distinct().filter { it in z.lower..z.upper }
        fun lane(gap: Int, vararg v: Pair<View, Int>) = LinearLayout(this).apply { orientation = if (wide) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; for ((x, s) in v) addView(x, LinearLayout.LayoutParams(if (s > 0) dp(s) else -2, if (s > 0) dp(s) else -2).apply { setMargins(dp(gap), dp(gap), dp(gap), dp(gap)) }) }
        if (steps.size > 1) b.addView(lane(3, *steps.map { s -> chip((if (s < 1) "%.1f" else "%.0f").format(s) + "×", abs(eye.zoom - s) < 0.05f) { zoom(s); controls() } to 0 }.toTypedArray()))
        if (!on && !forApp) b.addView(lane(3, chip("Photo", !video) { mode(false) } to 0, chip("Video", video) { mode(true) } to 0))
        val p = Push(this, video, on).apply { contentDescription = if (!video) "Take photo" else if (on) "Stop" else "Record"; setOnClickListener { Pearl.tick(it); press() } }; push = p
        val im = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = pearl(0x33FFFFFF, 28, false); clipToOutline = true; outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: Outline) = o.setOval(0, 0, v.width, v.height) }; contentDescription = "Last picture"; setOnClickListener { last() } }; thumb = im
        val flip = round(R.drawable.ic_refresh, "Turn the camera around") { if (!on && !busy) { front = !front; start() } }.apply { background = pearl(0x33FFFFFF, 28, false) }; if (on) { flip.visibility = View.INVISIBLE; im.visibility = View.INVISIBLE }; if (forApp) im.visibility = View.INVISIBLE
        b.addView(if (wide) lane(18, flip to 56, p to 78, im to 56) else lane(22, im to 56, p to 78, flip to 56)); picture()
        root.addView(b, if (wide) FrameLayout.LayoutParams(-2, -1, Gravity.END) else FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM)); b.addOnLayoutChangeListener { _, l, t0, r, bt, ol, ot, or, ob -> if (r - l != or - ol || bt - t0 != ob - ot) face.post { fitPicture() } }; face.post { fitPicture() }
    }
    private fun chip(t: String, lit: Boolean, f: () -> Unit) = label(t, 14f, if (lit) Color.BLACK else Color.WHITE, true).apply { gravity = Gravity.CENTER; minWidth = dp(48); minHeight = dp(40); setPadding(dp(14), 0, dp(14), 0); background = pearl(if (lit) LIT else 0x55000000, 20, false); isSelected = lit; setOnClickListener { Pearl.tick(it); f() } }
    private fun zoom(v: Float) { val r = eye.zooms(); eye.zoom = v.coerceIn(r.lower, r.upper); eye.again() }

    override fun onKeyDown(k: Int, e: KeyEvent): Boolean = if (k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_CAMERA) { if (e.repeatCount == 0) press(); true } else super.onKeyDown(k, e)
    private fun press() {
        if (checkSelfPermission(CAMERA) != 0) { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))); return }
        if (video) return record(); if (busy) return; busy = true; val n = P.s("timer").toInt(); count(n)
    }
    private fun count(n: Int) { if (isFinishing || !hasWindowFocus() && n > 0) { busy = false; over.big(""); return }; if (n > 0) { over.big("$n"); Native.ui.postDelayed({ count(n - 1) }, 1000); return }; over.big(""); photo() }

    private fun photo() {
        eye.shoot { s -> busy = false; if (s == null) { tell("That did not work. Try again."); return@shoot }; if (P.b("click")) noise.play(MediaActionSound.SHUTTER_CLICK); over.blink()
            pics.execute { val r = runCatching { val j = better(s); if (forApp) j to null else j to save(j) }; val small = r.getOrNull()?.let { small(it.first) }
                Native.ui.post { r.onSuccess { (j, u) -> if (u == null) offer(j, small) else { last = u; lastVideo = false; thumb?.setImageBitmap(small) } }.onFailure { tell("The photo could not be saved. Is the phone full?") } } } }
    }
    /** Straightens a photo that is a little crooked, and turns a selfie around if that is wanted. */
    private fun better(s: Shot): ByteArray {
        val deg = Math.toDegrees(s.crooked); val fix = P.b("straight") && abs(deg) in 0.7..12.0; val flip = s.front && P.b("mirror"); if (!fix && !flip || Build.VERSION.SDK_INT < 28) return s.jpeg
        val a = ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(s.jpeg))) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }; val o = Bitmap.createBitmap(a.width, a.height, Bitmap.Config.ARGB_8888); val w = a.width.toDouble(); val h = a.height.toDouble()
        Canvas(o).apply { translate(a.width / 2f, a.height / 2f); if (flip) scale(-1f, 1f); if (fix) { val k = (Native.ask("shutter.fit", "w" to w, "h" to h, "pw" to w, "ph" to h, "range" to abs(s.crooked)) as Number).toDouble(); val z = (1 / k).toFloat(); scale(z, z); rotate((if (s.front) deg else -deg).toFloat()) }; drawBitmap(a, -a.width / 2f, -a.height / 2f, Paint(Paint.FILTER_BITMAP_FLAG)) }; a.recycle()
        val out = java.io.ByteArrayOutputStream(); o.compress(Bitmap.CompressFormat.JPEG, 95, out); o.recycle(); val f = File(cacheDir, "one.jpg"); f.writeBytes(out.toByteArray())
        // The notes about time, light and lens move over. The picture is already upright.
        val old = ExifInterface(s.jpeg.inputStream()); ExifInterface(f.path).apply { for (t in NOTES) old.getAttribute(t)?.let { setAttribute(t, it) }; setAttribute(ExifInterface.TAG_ORIENTATION, "1"); saveAttributes() }; return f.readBytes().also { f.delete() }
    }
    private fun small(j: ByteArray): Bitmap? = runCatching { ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(j))) { d, i, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val k = max(1, max(i.size.width, i.size.height) / 512); d.setTargetSampleSize(k) } }.getOrNull()
    private fun name(k: String) = "${k}_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(Date())
    private fun row(video: Boolean): Uri { val v = ContentValues().apply { put("_display_name", name(if (video) "VID" else "IMG") + if (video) ".mp4" else ".jpg"); put("mime_type", if (video) "video/mp4" else "image/jpeg"); put("datetaken", System.currentTimeMillis()); if (Build.VERSION.SDK_INT >= 29) { put("relative_path", "DCIM/Camera"); put("is_pending", 1) } }
        return checkNotNull(contentResolver.insert(if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)) }
    private fun seal(u: Uri) { if (Build.VERSION.SDK_INT >= 29) contentResolver.update(u, ContentValues().apply { put("is_pending", 0) }, null, null) }
    private fun save(j: ByteArray): Uri { val u = row(false); try { contentResolver.openOutputStream(u)!!.use { it.write(j) }; seal(u); return u } catch (e: Throwable) { contentResolver.delete(u, null, null); throw e } }
    @Suppress("DEPRECATION") private val target: Uri? get() = intent.getParcelableExtra(MediaStore.EXTRA_OUTPUT) ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
    /** The app that asked gets the picture only after a yes. */
    private fun offer(j: ByteArray, small: Bitmap?) { if (isFinishing) return; sheet("Use this photo?") { d -> put(ImageView(context), h = dp(300)) { setImageBitmap(small); scaleType = ImageView.ScaleType.FIT_CENTER }
        button("Use it") { d.dismiss(); val t = target; Native.run({ if (t != null) contentResolver.openOutputStream(t, "wt")!!.use { it.write(j) } }, { tell("The other app did not take the photo") }) { setResult(RESULT_OK, if (t != null) Intent() else Intent().putExtra("data", small?.let { b -> val k = 200f / max(b.width, b.height); Bitmap.createScaledBitmap(b, max(1, (b.width * k).toInt()), max(1, (b.height * k).toInt()), true) })); finish() } }
        button("Take another", false) { d.dismiss() } } }

    private fun record() {
        if (busy) return; if (on) { finishVideo(); return }; busy = true; val t = if (intent.action == MediaStore.ACTION_VIDEO_CAPTURE) target else null
        val room = StatFs(Environment.getExternalStorageDirectory().path).availableBytes - 300_000_000; if (room < 50_000_000) { busy = false; tell("The phone is nearly full. Make some room first."); return }
        val u = runCatching { t ?: row(true) }.getOrNull(); val f = u?.let { runCatching { contentResolver.openFileDescriptor(it, "rw") }.getOrNull() }; if (f == null) { busy = false; tell("The video has no place to go"); return }
        saving = u; file = f; val sound = P.b("sound") && checkSelfPermission(RECORD_AUDIO) == 0; val limit = intent.getLongExtra(MediaStore.EXTRA_SIZE_LIMIT, 0).let { if (it > 0) min(it, room) else room }
        // Turning the screen in the middle of a video would only disturb.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        eye.record(f.fileDescriptor, sound, limit, intent.getIntExtra(MediaStore.EXTRA_DURATION_LIMIT, 0), { if (on) finishVideo() }) { ok -> busy = false; if (ok && !isDestroyed) { on = true; began = SystemClock.elapsedRealtime(); if (P.b("click")) noise.play(MediaActionSound.START_VIDEO_RECORDING); if (P.b("sound") && !sound) tell("No sound: the microphone is not allowed"); controls() } else { drop(); tell("This phone cannot record in that quality. Pick a smaller one in Options.") } }
    }
    private fun drop() { runCatching { file?.close() }; file = null; saving?.let { if (it != target) runCatching { contentResolver.delete(it, null, null) } }; saving = null; requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    private fun finishVideo() {
        if (!on) return; on = false; busy = true; val u = saving; val f = file
        eye.stop { ok -> busy = false; if (P.b("click")) noise.play(MediaActionSound.STOP_VIDEO_RECORDING); if (!ok || u == null) { drop(); tell("The video was too short"); controls(); return@stop }
            runCatching { f?.close() }; file = null; saving = null; requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            if (intent.action == MediaStore.ACTION_VIDEO_CAPTURE) { if (u != target) seal(u); setResult(RESULT_OK, Intent().setData(u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); finish() } else { seal(u); last = u; lastVideo = true; controls(); peek(u) } }
        controls()
    }

    /** The picture that was taken last, from this app only. Nothing from before shows over the lock screen. */
    private fun newest() { if (last != null || locked || forApp) return; Native.run({ listOf(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Video.Media.EXTERNAL_CONTENT_URI).flatMapIndexed { n, t -> contentResolver.query(t, arrayOf("_id", "date_added"), null, null, "date_added DESC")?.use { c -> if (c.moveToFirst()) listOf(Triple(ContentUris.withAppendedId(t, c.getLong(0)), c.getLong(1), n == 1)) else null }.orEmpty() }.maxByOrNull { it.second } }, {}) { r -> if (r != null && last == null) { last = r.first; lastVideo = r.third; peek(r.first) } } }
    private fun peek(u: Uri) { if (Build.VERSION.SDK_INT >= 29) Native.run({ contentResolver.loadThumbnail(u, android.util.Size(256, 256), null) }, {}) { now = it; picture() } }
    private var now: Bitmap? = null
    private fun picture() { thumb?.setImageBitmap(now) }
    private fun last() { val u = last ?: return tell("No pictures yet"); val open = { if (runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, if (lastVideo) "video/mp4" else "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.isFailure) tell("No app here shows pictures") }
        if (locked) getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() { override fun onDismissSucceeded() { open() } }) else open() }

    private fun byHand() { val i = eye.info ?: return; sheet("Set by hand") { d -> val n = eye.hand; fun go() = eye.again()
        i.get(Of.CONTROL_AE_COMPENSATION_RANGE)?.takeIf { it.upper > it.lower }?.let { r -> slider("Brightness", n.bright, r.lower..r.upper) { n.bright = it; n.iso = null; n.time = null; go() } }
        if (1 in (i.get(Of.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf())) {
            i.get(Of.SENSOR_INFO_SENSITIVITY_RANGE)?.let { r -> slider("Sensitivity (ISO)", n.iso ?: r.clamp(400), r.lower..min(r.upper, 12800)) { n.iso = it; go() } }
            i.get(Of.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let { r -> val l = listOf(4000, 2000, 1000, 500, 250, 125, 60, 30, 15, 8, 4, 2, 1).filter { 1_000_000_000L / it in r.lower..r.upper }; row("Time for one picture", n.time?.let { "1/${1_000_000_000L / it} s" } ?: "The phone decides") { d.dismiss(); choose("Time for one picture", listOf("The phone decides") + l.map { "1/$it s" }) { x -> n.time = if (x == 0) null else 1_000_000_000L / l[x - 1]; go(); controls() } } }
        }
        val near = i.get(Of.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f; if (near > 0) slider("Focus, 0 is far away", ((n.focus ?: 0f) / near * 100).toInt(), 0..100) { n.focus = near * it / 100f; go() }
        val w = listOf(1 to "The phone decides", 2 to "Light bulb", 3 to "Office light", 5 to "Sun", 6 to "Clouds", 8 to "Shade").filter { it.first in (i.get(Of.CONTROL_AWB_AVAILABLE_MODES) ?: intArrayOf(1)) }; if (w.size > 1) row("Colour of the light", w.firstOrNull { it.first == n.white }?.second ?: "") { d.dismiss(); choose("Colour of the light", w.map { it.second }) { x -> n.white = w[x].first; go(); controls() } }
        button("Leave it all to the phone") { n.clear(); go(); d.dismiss() } }.setOnDismissListener { controls() } }

    companion object { const val LIT = 0xFFFFD54A.toInt()
        /** What the helper knows, in words. */
        fun learned(): String { val l = listOf("0", "1", "2", "3").flatMap { id -> listOf("helper.$id", "helper.$id.wide", "helper.$id.main", "helper.$id.tele") }.mapNotNull { k -> P.data(k)?.let { runCatching { org.json.JSONObject(it) }.getOrNull() } }; val k = l.maxByOrNull { it.optDouble("sure") }
            if (k == null || k.optDouble("sure") < 0.5) return "It learns while you film with Steady on: move a little, in a place with things to see. Nothing leaves the phone."
            val g = k.getJSONArray("gain"); val flip = g.getDouble(0) < 0 || g.getDouble(1) < 0; val late = k.optLong("late") / 1_000_000
            return "It knows this camera: pictures come ${if (late > 0) "$late ms late" else if (late < 0) "${-late} ms early" else "right on time"}, and the frame moves ${(abs(g.getDouble(0)) * 100).roundToInt()}% and ${(abs(g.getDouble(1)) * 100).roundToInt()}% as far as first thought" + if (flip) ". It also turned a direction around that was wrong." else "." }
        val NOTES = listOf("DateTime", "DateTimeOriginal", "DateTimeDigitized", "OffsetTime", "OffsetTimeOriginal", "SubSecTime", "SubSecTimeOriginal", "Make", "Model", "FNumber", "ExposureTime", "PhotographicSensitivity", "ISOSpeedRatings", "FocalLength", "FocalLengthIn35mmFilm", "Flash", "WhiteBalance", "ApertureValue", "ShutterSpeedValue") }
}
class More : Screen() {
    override fun home() = Page("Camera options") { text("Level and Steady are buttons above the video. The bright frame shows what gets recorded: Level keeps it straight however you turn the phone, Steady moves it against a shaking hand. Each works without the other."); settings(this) { k -> if (k == "own_lock" && P.b(k)) note("Used only if this phone lets other apps have its own lock. If the video turns out crooked, switch it off again.")
            if (k == "helper" && P.b(k)) note(Main.learned()) } }
}
/** The big round button. */
class Push(c: Context, private val video: Boolean, private val on: Boolean) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) { val r = width / 2f; p.style = Paint.Style.STROKE; p.strokeWidth = context.dpf(4); p.color = Color.WHITE; c.drawCircle(r, r, r - context.dpf(3), p); p.style = Paint.Style.FILL; p.color = if (video) 0xFFE53935.toInt() else Color.WHITE; val i = r - context.dpf(9); if (on) { val q = i * 0.5f; c.drawRoundRect(r - q, r - q, r + q, r + q, q / 3, q / 3, p) } else c.drawCircle(r, r, if (isPressed) i * 0.9f else i, p) }
    override fun drawableStateChanged() { super.drawableStateChanged(); invalidate() }
}
/** Everything that is drawn over the picture: horizon, grid, countdown, focus and short messages. */
class Over(c: Context) : View(c) {
    var area = Rect(); private var tilt = 0.0; private var big = ""; private var word = ""; private var gone = 0L; private var spot: PointF? = null; private var spotTill = 0L; private var flash = 0L; private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { setShadowLayer(c.dpf(2), 0f, 0f, 0x99000000.toInt()) }
    fun tilt(t: Double) { if (abs(t - tilt) > 0.002) { tilt = t; invalidate() } }
    fun big(t: String) { big = t; if (t.isNotEmpty()) announceForAccessibility(t); invalidate() }
    fun say(t: String) { word = t; gone = SystemClock.uptimeMillis() + 3500; announceForAccessibility(t); invalidate(); postDelayed({ invalidate() }, 3600) }
    fun focus(x: Float, y: Float) { spot = PointF(x, y); spotTill = SystemClock.uptimeMillis() + 1200; invalidate(); postDelayed({ invalidate() }, 1300) }
    fun blink() { flash = SystemClock.uptimeMillis() + 90; invalidate(); postDelayed({ invalidate() }, 100) }
    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis(); val w = area.width().toFloat(); val h = area.height().toFloat(); val x = area.exactCenterX(); val y = area.exactCenterY(); p.style = Paint.Style.STROKE
        if (P.b("grid")) { p.strokeWidth = context.dpf(1); p.color = 0x88FFFFFF.toInt(); for (i in 1..2) { c.drawLine(area.left + w * i / 3, area.top.toFloat(), area.left + w * i / 3, area.bottom.toFloat(), p); c.drawLine(area.left.toFloat(), area.top + h * i / 3, area.right.toFloat(), area.top + h * i / 3, p) } }
        if (P.b("line")) { val d = Math.toDegrees(tilt); val near = d - (d / 90).roundToInt() * 90; if (abs(near) < 20) { p.strokeWidth = context.dpf(2); p.color = if (abs(near) < 0.7) Main.LIT else Color.WHITE; val l = context.dpf(46); c.save(); c.rotate(d.toFloat(), x, y); c.drawLine(x - l, y, x - l / 3, y, p); c.drawLine(x + l / 3, y, x + l, y, p); c.restore() } }
        spot?.let { if (now < spotTill) { p.strokeWidth = context.dpf(2); p.color = Main.LIT; c.drawCircle(it.x, it.y, context.dpf(34), p) } }
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.color = Color.WHITE; p.typeface = Pearl.look.font
        if (big.isNotEmpty()) { p.textSize = context.dpf(110); c.drawText(big, x, y + context.dpf(38), p) }
        if (now < gone) { p.textSize = context.dpf(15); val room = w - context.dpf(32); val lines = ArrayList<String>(); for (s in word.split(' ')) { val t = lines.lastOrNull(); if (t != null && p.measureText("$t $s") < room) lines[lines.size - 1] = "$t $s" else lines.add(s) }; lines.forEachIndexed { i, s -> c.drawText(s, x, area.top + context.dpf(80 + 21 * i), p) } }
        if (now < flash) c.drawColor(0xAA000000.toInt())
    }
}
