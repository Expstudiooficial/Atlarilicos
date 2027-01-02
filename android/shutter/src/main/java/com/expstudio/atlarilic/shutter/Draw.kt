package com.expstudio.atlarilic.shutter

import android.opengl.*
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin

/** A turn and a stretch in the plane. */
class Turn(val a: Double, val b: Double, val c: Double, val d: Double) {
    operator fun times(o: Turn) = Turn(a * o.a + b * o.c, a * o.b + b * o.d, c * o.a + d * o.c, c * o.b + d * o.d)
    companion object { fun by(r: Double) = Turn(cos(r), -sin(r), sin(r), cos(r)); fun size(x: Double, y: Double) = Turn(x, 0.0, 0.0, y) }
}
/** Puts the picture of the camera on a surface, turned and cut. All of it runs on the graphics chip. */
class Draw {
    private val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); private val conf: EGLConfig; private val ctx: EGLContext; private val none: EGLSurface; private val prog: Int; val tex: Int
    private val box = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).also { it.position(0) }
    init {
        val v = IntArray(2); check(EGL14.eglInitialize(dpy, v, 0, v, 1)) { "The graphics chip does not answer" }
        val l = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        EGL14.eglChooseConfig(dpy, intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT, 0x3142, 1, EGL14.EGL_NONE), 0, l, 0, 1, n, 0)
        conf = checkNotNull(l[0]) { "The graphics chip cannot record" }
        ctx = EGL14.eglCreateContext(dpy, conf, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        none = EGL14.eglCreatePbufferSurface(dpy, conf, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0); EGL14.eglMakeCurrent(dpy, none, none, ctx)
        prog = GLES20.glCreateProgram()
        for ((k, s) in listOf(GLES20.GL_VERTEX_SHADER to VERT, GLES20.GL_FRAGMENT_SHADER to FRAG)) { val x = GLES20.glCreateShader(k); GLES20.glShaderSource(x, s); GLES20.glCompileShader(x); GLES20.glAttachShader(prog, x) }
        GLES20.glLinkProgram(prog); val ok = IntArray(1); GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, ok, 0); check(ok[0] == 1) { GLES20.glGetProgramInfoLog(prog) }
        val t = IntArray(1); GLES20.glGenTextures(1, t, 0); tex = t[0]; GLES20.glBindTexture(OES, tex)
        for ((k, x) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE)) GLES20.glTexParameteri(OES, k, x)
    }
    fun window(s: Surface): EGLSurface = EGL14.eglCreateWindowSurface(dpy, conf, s, intArrayOf(EGL14.EGL_NONE), 0).also { check(it != EGL14.EGL_NO_SURFACE) { "No picture to draw on" } }
    fun drop(s: EGLSurface) { EGL14.eglMakeCurrent(dpy, none, none, ctx); EGL14.eglDestroySurface(dpy, s) }
    /** [to] turns a corner (1, 1) of the target into pixels of the camera picture, counted from its middle, and [ox], [oy] move it.
     *  What lies outside of [frame] (half width, half height, angle, middle x, middle y) gets darker. */
    fun put(s: EGLSurface, x: Int, y: Int, w: Int, h: Int, st: FloatArray, pw: Double, ph: Double, to: Turn, frame: DoubleArray?, line: Double, time: Long, ox: Double = 0.0, oy: Double = 0.0) {
        if (!EGL14.eglMakeCurrent(dpy, s, s, ctx)) return
        GLES20.glClearColor(0f, 0f, 0f, 1f); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT); GLES20.glViewport(x, y, w, h); GLES20.glUseProgram(prog)
        fun at(n: String) = GLES20.glGetUniformLocation(prog, n)
        GLES20.glUniformMatrix4fv(at("st"), 1, false, st, 0); GLES20.glUniform2f(at("size"), pw.toFloat(), ph.toFloat()); GLES20.glUniform4f(at("to"), to.a.toFloat(), to.b.toFloat(), to.c.toFloat(), to.d.toFloat())
        val f = frame ?: doubleArrayOf(1e6, 1e6, 0.0); GLES20.glUniform4f(at("cut"), f[0].toFloat(), f[1].toFloat(), cos(f[2]).toFloat(), sin(f[2]).toFloat()); GLES20.glUniform1f(at("line"), if (frame == null) 0f else line.toFloat())
        GLES20.glUniform2f(at("mid"), f.getOrElse(3) { 0.0 }.toFloat(), f.getOrElse(4) { 0.0 }.toFloat()); GLES20.glUniform2f(at("off"), ox.toFloat(), oy.toFloat())
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(OES, tex); GLES20.glUniform1i(at("t"), 0)
        val p = GLES20.glGetAttribLocation(prog, "a"); GLES20.glEnableVertexAttribArray(p); GLES20.glVertexAttribPointer(p, 2, GLES20.GL_FLOAT, false, 0, box); GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        if (time != 0L) EGLExt.eglPresentationTimeANDROID(dpy, s, time); EGL14.eglSwapBuffers(dpy, s)
    }
    private var small: EGLSurface? = null; private val grab = ByteBuffer.allocateDirect(SIDE * SIDE * 4).order(ByteOrder.nativeOrder())
    /** A small grey picture of the middle of the camera picture, [r] pixels from the middle to each side, as hex for the helper. */
    fun look(st: FloatArray, pw: Double, ph: Double, r: Double): String {
        val s = small ?: EGL14.eglCreatePbufferSurface(dpy, conf, intArrayOf(EGL14.EGL_WIDTH, SIDE, EGL14.EGL_HEIGHT, SIDE, EGL14.EGL_NONE), 0).also { small = it }
        put(s, 0, 0, SIDE, SIDE, st, pw, ph, Turn.size(r, r), null, 0.0, 0); grab.clear(); GLES20.glReadPixels(0, 0, SIDE, SIDE, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, grab)
        val out = StringBuilder(SIDE * SIDE * 2); val hex = "0123456789abcdef"
        for (i in 0 until SIDE * SIDE) { val v = ((grab.get(i * 4).toInt() and 255) * 77 + (grab.get(i * 4 + 1).toInt() and 255) * 150 + (grab.get(i * 4 + 2).toInt() and 255) * 29) shr 8; out.append(hex[v shr 4]).append(hex[v and 15]) }
        return out.toString()
    }
    fun end() { small?.let { EGL14.eglMakeCurrent(dpy, none, none, ctx); EGL14.eglDestroySurface(dpy, it) }; small = null; EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT); EGL14.eglDestroySurface(dpy, none); EGL14.eglDestroyContext(dpy, ctx) }
    private companion object {
        const val OES = GLES11Ext.GL_TEXTURE_EXTERNAL_OES; const val SIDE = 64
        const val VERT = "attribute vec2 a; uniform vec4 to; uniform vec2 off; varying highp vec2 p; void main() { p = vec2(to.x * a.x + to.y * a.y, to.z * a.x + to.w * a.y) + off; gl_Position = vec4(a, 0.0, 1.0); }"
        const val FRAG = "#extension GL_OES_EGL_image_external : require\nprecision highp float; varying highp vec2 p; uniform samplerExternalOES t; uniform mat4 st; uniform vec2 size; uniform vec4 cut; uniform vec2 mid; uniform float line;\n" +
            "void main() { vec2 u = p / size + 0.5; if (u.x < 0.0 || u.y < 0.0 || u.x > 1.0 || u.y > 1.0) { gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0); return; } vec3 c = texture2D(t, (st * vec4(u, 0.0, 1.0)).xy).rgb;\n" +
            "vec2 r = p - mid; vec2 q = vec2(cut.z * r.x + cut.w * r.y, cut.z * r.y - cut.w * r.x); float d = max(abs(q.x) - cut.x, abs(q.y) - cut.y); if (line > 0.0 && d > 0.0) c = d < line ? vec3(1.0) : c * 0.35; gl_FragColor = vec4(c, 1.0); }"
    }
}
