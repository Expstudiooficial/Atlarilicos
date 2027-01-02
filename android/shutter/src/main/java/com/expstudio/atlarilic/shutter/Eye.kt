package com.expstudio.atlarilic.shutter

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.hardware.*
import android.hardware.camera2.*
import android.hardware.camera2.CameraCharacteristics as Of
import android.hardware.camera2.CaptureRequest as Ask
import android.hardware.camera2.params.*
import android.media.*
import android.opengl.EGLSurface
import android.os.*
import android.util.Range
import android.util.Size
import android.view.Surface
import com.expstudio.atlarilic.kit.*
import kotlin.math.*

/** What the user set by hand. Null leaves it to the phone. */
class Hand { var iso: Int? = null; var time: Long? = null; var focus: Float? = null; var white: Int = 1; var bright = 0; val off get() = iso == null && time == null; fun clear() { iso = null; time = null; focus = null; white = 1; bright = 0 } }
class Shot(val jpeg: ByteArray, val crooked: Double, val front: Boolean)

/** The camera, the picture on the screen and the recording. Everything runs on one thread of its own. */
class Eye(private val c: Context, private val say: (String) -> Unit, private val ready: (Of) -> Unit, private val seen: (tilt: Double) -> Unit) {
    private val thread = HandlerThread("eye").apply { start() }; private val h = Handler(thread.looper); private val man = c.getSystemService(CameraManager::class.java); private val sensors = c.getSystemService(SensorManager::class.java)
    private var draw: Draw? = null; private var win: EGLSurface? = null; private var film: SurfaceTexture? = null; private var from: Surface? = null; private var cam: CameraDevice? = null; private var session: CameraCaptureSession? = null; private var still: ImageReader? = null
    private var rec: MediaRecorder? = null; private var out: EGLSurface? = null; private var recQ = 0; private var size = Size(1920, 1080); private var turned = false; private var round = 0
    private val st = FloatArray(16); private val said = ArrayList<List<Any>>(); private var tilt = 0.0; private var q = 0; private var kept = ""; private var k = 1.0; private var told = 0L; private var waiting: ((Shot?) -> Unit)? = null; private var own = false; private var frames = 0; private var frames0 = 0
    private var area = Rect(); private var tall = 1
    /** The focal length of the lens in pixels of the picture stream. */
    private var lens = 1000.0; private var camId = ""; private var lensKey = ""
    /** Which lens the zoom uses on phones that join several behind one camera: wide, main or tele. Each learns on its own. */
    private fun band() = if (zoom < 0.95f) "wide" else if (zoom >= 2.5f) "tele" else "main"
    private fun saved(k: String) = (P.data(k) ?: P.data(k.substringBeforeLast('.')))?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
    /** How hot the phone says it is, 0 is cool. When it gets hot, the helper looks less often and 60 pictures a second become 30. */
    private val heat get() = if (Build.VERSION.SDK_INT >= 29 && P.b("cool")) c.getSystemService(PowerManager::class.java).currentThermalStatus else 0
    /** How the screen itself is turned, in quarters. */
    @Volatile var screen = 0
    @Volatile var level = true
    @Volatile var video = false; private set
    @Volatile var info: Of? = null; private set
    @Volatile var fps = 30; private set
    var zoom = 1f; val hand = Hand(); var flash = "off"; private var spot: MeteringRectangle? = null
    val front get() = info?.get(Of.LENS_FACING) == Of.LENS_FACING_FRONT
    /** Without a chip for it, recording is work for the processor, and then a smaller video is a smoother one. */
    private fun chip(kind: String) = Build.VERSION.SDK_INT < 29 || MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { it.isEncoder && it.isHardwareAccelerated && it.supportedTypes.any { t -> t.equals(kind, true) } }
    private val quick by lazy { chip("video/avc") }; private val small by lazy { chip("video/hevc") }; private val lines get() = P.s("quality").toInt().let { if (quick) it else min(it, 720) }
    /** Our own steadying: the recorded frame follows the picture when a hand shakes. It needs a little spare picture around it. */
    private val steady get() = video && P.s("steady") == "ours"
    private val turnsBy get() = info?.get(Of.SENSOR_ORIENTATION) ?: 90
    private val pw get() = (if (turned) size.height else size.width).toDouble(); private val ph get() = (if (turned) size.width else size.height).toDouble()

    private val feel = object : SensorEventListener {
        override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        override fun onSensorChanged(e: SensorEvent) { if (said.size < 2000) said.add(listOf(e.timestamp, if (e.sensor.type == Sensor.TYPE_GYROSCOPE) 1 else 0, e.values[0].toDouble(), e.values[1].toDouble(), e.values[2].toDouble())) }
    }
    private fun safe(f: () -> Unit) = h.post { runCatching(f).onFailure { android.util.Log.w("Camera", it); Native.ui.post { say(it.message ?: "The camera did not answer") } } }

    /** The place on the screen for the picture. [r] is the part that no button covers. */
    fun show(s: Surface?, r: Rect, height: Int) {
        val done = java.util.concurrent.CountDownLatch(1)
        h.post { runCatching { val d = draw ?: Draw().also { draw = it }; if (s == null || win == null) { win?.let(d::drop); win = s?.let(d::window) }; area = r; tall = height }.onFailure { android.util.Log.w("Camera", it) }; done.countDown() }
        if (s == null) done.await(800, java.util.concurrent.TimeUnit.MILLISECONDS)
    }
    fun ids(): List<String> = runCatching { man.cameraIdList.toList() }.getOrDefault(emptyList())
    fun pick(front: Boolean): String? { val l = ids(); val want = if (front) Of.LENS_FACING_FRONT else Of.LENS_FACING_BACK; return l.firstOrNull { man.getCameraCharacteristics(it).get(Of.LENS_FACING) == want } ?: l.firstOrNull() }

    /** The picture stream. A level video needs spare room around it, so it takes the biggest one that is quick enough. */
    private fun stream(i: Of, wide: Boolean): Size {
        val m = i.get(Of.SCALER_STREAM_CONFIGURATION_MAP)!!; val all = m.getOutputSizes(SurfaceTexture::class.java).toList(); val shape = if (wide) 16.0 / 9 else 4.0 / 3
        val slow = { s: Size -> m.getOutputMinFrameDuration(SurfaceTexture::class.java, s) > 1_050_000_000L / fps }; val fit = all.filter { abs(it.width.toDouble() / it.height - shape) < 0.02 && !slow(it) }.sortedBy { it.width * it.height }.ifEmpty { all.sortedBy { it.width * it.height } }
        if (!video) return fit.lastOrNull { it.width <= 1920 && it.height <= 1440 } ?: fit.first()
        if (wide) return fit.firstOrNull { it.height >= lines / (if (steady) 1 - SPARE else 1.0) } ?: fit.last()
        val need = hypot(lines.toDouble(), lines * 16 / 9.0); return fit.firstOrNull { it.height >= need } ?: fit.last()
    }
    private fun rate(i: Of): Range<Int>? { val l = i.get(Of.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList().orEmpty(); val want = if (video) P.s("fps").toInt().let { if (heat >= 3) min(it, 30) else it } else 30; val best = l.filter { it.upper <= want }.maxOfOrNull { it.upper } ?: return l.firstOrNull(); return l.filter { it.upper == best }.let { x -> if (video) x.maxByOrNull { it.lower } else x.minByOrNull { it.lower } } }

    @SuppressLint("MissingPermission") fun open(id: String, forVideo: Boolean) = safe {
        shut(); val d = draw ?: Draw().also { draw = it }; val i = man.getCameraCharacteristics(id); info = i; video = forVideo; val mine = ++round; zoom = 1f; hand.clear(); spot = null; fps = rate(i)?.upper ?: 30; val way = i.get(Of.SENSOR_ORIENTATION) ?: 90; turned = way % 180 != 0
        size = stream(i, video && !level); kept = ""
        // Sizes of streams are counted along the sensor, so its physical width matches the stream's width.
        lens = run { val f = i.get(Of.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()?.toDouble(); val w = i.get(Of.SENSOR_INFO_PHYSICAL_SIZE)?.width?.toDouble(); if (f != null && w != null && f > 0 && w > 0) f / w * size.width else size.width / 2 / tan(Math.toRadians(35.0)) }
        val f = SurfaceTexture(d.tex); f.setDefaultBufferSize(size.width, size.height); f.setOnFrameAvailableListener({ x -> if (x === film) runCatching { frame(x) }.onFailure { android.util.Log.w("Camera", it) } }, h); film = f; from = Surface(f)
        if (!video) { val m = i.get(Of.SCALER_STREAM_CONFIGURATION_MAP)!!; val j = m.getOutputSizes(ImageFormat.JPEG).filter { abs(it.width * 3.0 / it.height - 4) < 0.05 }.ifEmpty { m.getOutputSizes(ImageFormat.JPEG).toList() }.maxBy { it.width.toLong() * it.height }
            still = ImageReader.newInstance(j.width, j.height, ImageFormat.JPEG, 2).apply { setOnImageAvailableListener({ r -> r.acquireNextImage()?.use { p -> val b = p.planes[0].buffer; val a = ByteArray(b.remaining()); b.get(a); val w = waiting; waiting = null; val s = Shot(a, crooked, front); Native.ui.post { w?.invoke(s) } } }, h) } }
        // What the helper learned about this camera before comes along.
        lensKey = "helper.$id.${band()}"; Native.ask("shutter.forget", "known" to saved(lensKey)); said.clear(); camId = id
        sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sensors.registerListener(feel, it, 5000, h) }; (sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER))?.let { sensors.registerListener(feel, it, 10000, h) }
        man.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(x: CameraDevice) { if (mine != round) { x.close(); return }; cam = x; begin(x, i) }
            override fun onDisconnected(x: CameraDevice) { x.close(); if (cam === x) { cam = null; session = null } }
            override fun onError(x: CameraDevice, e: Int) { x.close(); if (cam === x || cam == null) { cam = null; session = null; Native.ui.post { say(if (e == ERROR_CAMERA_IN_USE || e == ERROR_MAX_CAMERAS_IN_USE) "Another app is using the camera" else "The camera stopped. Open the app again.") } } }
        }, h)
    }
    private fun begin(x: CameraDevice, i: Of) = runCatching {
        val pic = OutputConfiguration(from!!); if (Build.VERSION.SDK_INT >= 33) pic.timestampBase = OutputConfiguration.TIMESTAMP_BASE_MONOTONIC
        val l = listOfNotNull(pic, still?.let { OutputConfiguration(it.surface) })
        x.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, l, { h.post(it) }, object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) { if (cam !== x) return; session = s; run(); Native.ui.post { ready(i) } }
            override fun onConfigureFailed(s: CameraCaptureSession) { Native.ui.post { say("This camera cannot do that quality. Pick a smaller one in Options.") } }
        }))
    }.onFailure { e -> Native.ui.post { say(e.message ?: "The camera did not start") } }

    private fun build(kind: Int, shoot: Boolean): Ask.Builder {
        val i = info!!; val b = cam!!.createCaptureRequest(kind); b.addTarget(from!!); if (shoot) b.addTarget(still!!.surface)
        b.set(Ask.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO); rate(i)?.let { b.set(Ask.CONTROL_AE_TARGET_FPS_RANGE, it) }
        val af = i.get(Of.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf(); val want = if (hand.focus != null) 0 else if (spot != null) 1 else if (video) 3 else 4; if (want in af) b.set(Ask.CONTROL_AF_MODE, want); if (want == 0) hand.focus?.let { b.set(Ask.LENS_FOCUS_DISTANCE, it) }
        spot?.let { if ((i.get(Of.CONTROL_MAX_REGIONS_AF) ?: 0) > 0) b.set(Ask.CONTROL_AF_REGIONS, arrayOf(it)); if ((i.get(Of.CONTROL_MAX_REGIONS_AE) ?: 0) > 0) b.set(Ask.CONTROL_AE_REGIONS, arrayOf(it)) }
        if (!hand.off) { val r = i.get(Of.SENSOR_INFO_SENSITIVITY_RANGE); b.set(Ask.CONTROL_AE_MODE, 0); b.set(Ask.SENSOR_SENSITIVITY, hand.iso ?: r?.clamp(400)); b.set(Ask.SENSOR_EXPOSURE_TIME, hand.time ?: 16_666_666L) }
        else { b.set(Ask.CONTROL_AE_MODE, if (!video && flash == "auto") 2 else if (!video && flash == "on") 3 else 1); b.set(Ask.CONTROL_AE_EXPOSURE_COMPENSATION, hand.bright) }
        if (video && flash == "on") b.set(Ask.FLASH_MODE, 2)
        b.set(Ask.CONTROL_AWB_MODE, hand.white)
        if (Build.VERSION.SDK_INT >= 30 && zoom != 1f) b.set(Ask.CONTROL_ZOOM_RATIO, zoom)
        val eis = 1 in (i.get(Of.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: intArrayOf()); val ois = 1 in (i.get(Of.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION) ?: intArrayOf())
        // Our own steadying reads the turning sensor. If the phone moved the picture as well, every shake would be taken out twice.
        when (if (video) P.s("steady") else "phone") {
            "phone" -> if (video && eis) b.set(Ask.CONTROL_VIDEO_STABILIZATION_MODE, 1) else if (ois) b.set(Ask.LENS_OPTICAL_STABILIZATION_MODE, 1)
            else -> { if (eis) b.set(Ask.CONTROL_VIDEO_STABILIZATION_MODE, 0); if (ois) b.set(Ask.LENS_OPTICAL_STABILIZATION_MODE, 0) }
        }
        own = video && level && P.b("own_lock") && lock(i, b)
        return b
    }
    /** Some makers hide a horizon lock behind a key of their own. Which one it is differs, so this looks for it by name. */
    @Suppress("UNCHECKED_CAST") private fun lock(i: Of, b: Ask.Builder): Boolean {
        val key = i.availableCaptureRequestKeys.firstOrNull { val n = it.name.lowercase(); "horizon" in n && !n.startsWith("android.") } ?: return false
        return runCatching { when (val v = b.get(key as Ask.Key<Any>)) { is Byte -> b.set(key, 1.toByte()); is ByteArray -> b.set(key, ByteArray(v.size) { if (it == 0) 1 else v[it] }); is IntArray -> b.set(key, IntArray(v.size) { if (it == 0) 1 else v[it] }); is Boolean -> b.set(key, true); else -> b.set(key, 1) } }.isSuccess
    }
    /** True if this phone shows other apps a horizon lock of its own. */
    fun hasOwn() = info?.availableCaptureRequestKeys?.any { val n = it.name.lowercase(); "horizon" in n && !n.startsWith("android.") } == true
    private fun run() { val s = session ?: return; s.setRepeatingRequest(build(if (video) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW, false).build(), null, h) }
    fun again() { safe { run() } }

    private val crooked get() = wrap(tilt - q * PI / 2)
    private fun wrap(a: Double): Double { var x = a; while (x > PI) x -= 2 * PI; while (x <= -PI) x += 2 * PI; return x }
    private fun frame(f: SurfaceTexture) {
        val d = draw ?: return; f.updateTexImage(); f.getTransformMatrix(st); val t = f.timestamp; val boot = SystemClock.elapsedRealtimeNanos() - System.nanoTime(); val mono = if (abs(t - System.nanoTime()) <= abs(t - boot - System.nanoTime())) t else t - boot
        // A picture takes a moment to be taken, so its middle is a little later than its start.
        val a = (Native.ask("shutter.tilt", "s" to said, "t" to mono + boot + 10_000_000L) as Number).toDouble(); said.clear(); tilt = a; val calm = steady
        q = if (rec != null) recQ else { var n = q; if (abs(wrap(a - n * PI / 2)) > Math.toRadians(55.0)) n = Math.floorMod((a / (PI / 2)).roundToInt(), 4); n }
        val soft = video && level && !own; val lines = this.lines.toDouble(); val long = (lines * 16 / 9).roundToInt().toDouble(); val wide = q % 2 == 1; val ow = if (wide) long else lines; val oh = if (wide) lines else long
        val range = if (!soft) 0.0 else when (P.s("range")) { "full" -> PI; "some" -> 0.35; else -> 0.0 }; val key = "$ow $oh $range $pw $ph"
        if (key != kept) { k = (Native.ask("shutter.fit", "w" to ow, "h" to oh, "pw" to if (wide) ph else pw, "ph" to if (wide) pw else ph, "range" to range) as Number).toDouble(); kept = key }
        val angle = -(q * PI / 2 + if (soft) wrap(a - q * PI / 2).coerceIn(-range, range) else 0.0); val me = -screen * PI / 2
        // Against shaking the frame is a little smaller and moves inside the room that leaves, the other way than the phone went.
        val kk = if (calm) k * (1 - SPARE) else k; var mx = 0.0; var my = 0.0; val helps = calm && P.b("helper")
        if (calm) { val m = Native.arr("shutter.steady", "t" to mono + boot + 10_000_000L, "angle" to angle, "fa" to (k - kk) * ow / 2, "fb" to (k - kk) * oh / 2, "lens" to lens * max(zoom, 1f), "front" to front, "helper" to helps); mx = m.getDouble(0); my = m.getDouble(1)
            // Every other picture the helper gets a small grey look at the middle, to learn how this camera really moves.
            val k2 = "helper.$camId.${band()}"; if (k2 != lensKey) { runCatching { P.save(lensKey, Native.ask("shutter.known").toString()); Native.ask("shutter.switch", "known" to saved(k2)) }; lensKey = k2 }
            if (helps && frames0++ % (if (heat >= 2) 8 else 2) == 0) { val r = min(pw, ph) * 0.3; runCatching { Native.ask("shutter.look", "t" to mono + boot + 10_000_000L, "img" to d.look(st, pw, ph, r), "scale" to 2 * r / 64, "lens" to lens * max(zoom, 1f), "front" to front) } } }
        win?.let { w -> val r = area; if (r.width() <= 0 || r.height() <= 0) return@let
            val psi = angle - me; val s = abs(sin(psi)); val co = abs(cos(psi)); val bw: Double; val bh: Double
            if (video) { bw = k * (ow * co + oh * s); bh = k * (ow * s + oh * co) } else { val sw = screen % 2 == 1; bw = if (sw) ph else pw; bh = if (sw) pw else ph }
            val m = max(bw / r.width(), bh / r.height())
            d.put(w, r.left, tall - r.bottom, r.width(), r.height(), st, pw, ph, Turn.by(me) * Turn.size(r.width() / 2 * m, r.height() / 2 * m), if (video) doubleArrayOf(ow * kk / 2, oh * kk / 2, angle, mx, my) else null, 3 * m, 0)
            view = View(me, m, r)
        }
        out?.let { o ->
            // The recorder always gets a lying picture, because not every chip takes a standing one. A note in the file turns it back.
            var to = Turn.by(angle) * Turn.size(if (front && !P.b("mirror")) -kk else kk, kk); if (!wide) to = to * Turn.by(-PI / 2)
            d.put(o, 0, 0, long.toInt(), lines.toInt(), st, pw, ph, to * Turn.size(long / 2, lines / 2), null, 0.0, mono, mx, my); frames++
        }
        if (SystemClock.uptimeMillis() - told > 33) { told = SystemClock.uptimeMillis(); val x = wrap(a - screen * PI / 2); Native.ui.post { seen(x) } }
    }
    private class View(val me: Double, val m: Double, val r: Rect)
    private companion object { /** The part of the frame given up so it can move against shaking. */ const val SPARE = 0.15 }
    @Volatile private var view: View? = null
    /** Focus and light for the point that was touched. */
    fun touch(x: Float, y: Float) = safe {
        val v = view ?: return@safe; val i = info ?: return@safe; val a = i.get(Of.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return@safe; val sx = (x - v.r.exactCenterX()) * v.m; val sy = -(y - v.r.exactCenterY()) * v.m
        var u = (cos(v.me) * sx - sin(v.me) * sy) / pw + 0.5; val w = 0.5 - (sin(v.me) * sx + cos(v.me) * sy) / ph; if (u !in 0.0..1.0 || w !in 0.0..1.0) return@safe; if (front) u = 1 - u
        val (fx, fy) = when (turnsBy) { 90 -> w to 1 - u; 270 -> 1 - w to u; 180 -> 1 - u to 1 - w; else -> u to w }; val e = min(a.width(), a.height()) / 10
        spot = MeteringRectangle((fx * a.width() - e / 2).toInt().coerceIn(0, a.width() - e), (fy * a.height() - e / 2).toInt().coerceIn(0, a.height() - e), e, e, 1000); hand.focus = null; run()
        if (1 in (i.get(Of.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf())) session?.capture(build(if (video) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW, false).apply { set(Ask.CONTROL_AF_TRIGGER, 1) }.build(), null, h)
        val mine = spot; h.postDelayed({ if (spot === mine) { spot = null; runCatching { run() } } }, 5000)
    }
    fun zooms(): Range<Float> = (if (Build.VERSION.SDK_INT >= 30) info?.get(Of.CONTROL_ZOOM_RATIO_RANGE) else null) ?: Range(1f, 1f)

    fun shoot(done: (Shot?) -> Unit) = safe {
        val s = session; if (s == null || still == null || waiting != null) { Native.ui.post { done(null) }; return@safe }; waiting = done
        val go = { s.capture(build(CameraDevice.TEMPLATE_STILL_CAPTURE, true).apply { set(Ask.JPEG_ORIENTATION, Math.floorMod(turnsBy + (if (front) 1 else -1) * q * 90, 360)); set(Ask.JPEG_QUALITY, 95) }.build(), object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureFailed(x: CameraCaptureSession, r: Ask, f: CaptureFailure) { val w = waiting; waiting = null; Native.ui.post { w?.invoke(null) } } }, h) }
        // With the flash the phone first has to measure the light.
        if (flash == "off" || !hand.off || info?.get(Of.FLASH_INFO_AVAILABLE) != true) go() else { s.capture(build(CameraDevice.TEMPLATE_PREVIEW, false).apply { set(Ask.CONTROL_AE_PRECAPTURE_TRIGGER, 1) }.build(), null, h); h.postDelayed({ runCatching { go() }.onFailure { val w = waiting; waiting = null; Native.ui.post { w?.invoke(null) } } }, 700) }
    }

    /** Starts a recording into [file]. A phone that cannot record in the wanted way gets the next simpler one. */
    fun record(file: java.io.FileDescriptor, sound: Boolean, limit: Long, most: Int, full: () -> Unit, done: (Boolean) -> Unit) = safe {
        val lines = this.lines; val long = (lines * 16 / 9.0).roundToInt(); var r: MediaRecorder? = null; var why: Throwable? = null; val way = q
        for (kind in if (P.b("small") && small) listOf(MediaRecorder.VideoEncoder.HEVC, MediaRecorder.VideoEncoder.H264) else listOf(MediaRecorder.VideoEncoder.H264)) { val x = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(c) else @Suppress("DEPRECATION") MediaRecorder()
            val ok = runCatching {
                if (sound) x.setAudioSource(MediaRecorder.AudioSource.CAMCORDER); x.setVideoSource(MediaRecorder.VideoSource.SURFACE); x.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); x.setVideoSize(long, lines); x.setVideoFrameRate(fps)
                x.setVideoEncodingBitRate((long.toLong() * lines * fps * (if (kind == MediaRecorder.VideoEncoder.HEVC) 0.17 else 0.27)).toLong().coerceIn(2_000_000, 100_000_000).toInt()); x.setVideoEncoder(kind)
                if (sound) { x.setAudioEncoder(MediaRecorder.AudioEncoder.AAC); x.setAudioEncodingBitRate(192_000); x.setAudioSamplingRate(48_000); x.setAudioChannels(2) }
                x.setOrientationHint(if (way % 2 == 1) 0 else 90); if (limit > 0) x.setMaxFileSize(limit); if (most > 0) x.setMaxDuration(most * 1000); x.setOutputFile(file)
                x.setOnInfoListener { _, w, _ -> if (w == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED || w == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) Native.ui.post(full) }; x.setOnErrorListener { _, _, _ -> Native.ui.post(full) }; x.prepare()
                val s = draw!!.window(x.surface); try { x.start() } catch (e: Throwable) { draw!!.drop(s); throw e }; out = s
            }
            if (ok.isSuccess) { r = x; break }; why = ok.exceptionOrNull(); x.release() }
        if (r == null) { android.util.Log.w("Camera", why); Native.ui.post { done(false) } } else { frames = 0; recQ = way; rec = r; Native.ui.post { done(true) } }
    }
    fun stop(done: (Boolean) -> Unit) = safe { val r = rec; if (r == null) { Native.ui.post { done(false) }; return@safe }; val ok = end(r); Native.ui.post { done(ok) } }
    private fun end(r: MediaRecorder): Boolean { rec = null; out?.let { draw?.drop(it) }; out = null; val ok = runCatching { r.stop() }.isSuccess && frames > 0; r.release(); return ok }

    private fun shut() { if (lensKey.isNotEmpty() && video) runCatching { P.save(lensKey, Native.ask("shutter.known").toString()) }; round++; sensors.unregisterListener(feel); rec?.let(::end); waiting?.let { w -> waiting = null; Native.ui.post { w(null) } }; runCatching { session?.close() }; session = null; runCatching { cam?.close() }; cam = null; still?.close(); still = null; from?.release(); from = null; film?.let { it.setOnFrameAvailableListener(null); it.release() }; film = null }
    fun close() { safe { shut() } }
    fun quit() { h.post { runCatching { shut(); win?.let { draw?.drop(it) }; win = null; draw?.end(); draw = null }; thread.quitSafely() } }
}
