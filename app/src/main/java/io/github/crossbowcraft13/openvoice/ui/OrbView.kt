package io.github.crossbowcraft13.openvoice.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Choreographer
import android.view.TextureView
import androidx.compose.ui.graphics.Color
import io.github.crossbowcraft13.openvoice.R
import io.github.crossbowcraft13.openvoice.assistant.Phase
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * The fluid assistant on the JARVIS dashboard: a ball of glowing threads that moves with the sound of the
 * voice. A shader draws it on its own thread, so it stays smooth while the rest of the app is busy.
 */
@SuppressLint("ViewConstructor")
class OrbView(context: Context, private val palette: Palette, private val onFailure: () -> Unit) :
    TextureView(context), TextureView.SurfaceTextureListener {

    @Volatile
    var phase = Phase.OFF

    /** The loudness to follow, from 0 to 1, or null when it isn't known. Called for every frame, away from the main thread. */
    @Volatile
    var loudness: () -> Float? = { null }

    private var renderer: Renderer? = null

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        renderer = Renderer(surface, width, height).also { it.setRunning(isShown) }
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        renderer?.resize(width, height)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        renderer?.finish()
        renderer = null
        return false // The renderer releases it once it has stopped drawing.
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        renderer?.setRunning(isVisible)
    }

    private inner class Renderer(private val texture: SurfaceTexture, width: Int, height: Int) : Choreographer.FrameCallback {
        private val thread = HandlerThread("orb").apply { start() }
        private val handler = Handler(thread.looper)
        private val source = resources.openRawResource(R.raw.orb).bufferedReader().use { it.readText() }

        // Everything below is touched only by the thread above.
        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var egl: EGLContext = EGL14.EGL_NO_CONTEXT
        private var window: EGLSurface = EGL14.EGL_NO_SURFACE
        private var program = 0
        private var width = 0
        private var height = 0
        private var running = false
        private var ready = false
        private var frame = 0L
        private var last = 0L
        private val motion = OrbMotion(calm = !ValueAnimator.areAnimatorsEnabled())

        init {
            handler.post {
                try {
                    setSize(width, height)
                    start()
                    ready = true
                    if (running) Choreographer.getInstance().postFrameCallback(this)
                } catch (e: IllegalStateException) {
                    Log.w("OpenVoice", "This phone can't draw the assistant", e)
                    post { onFailure() }
                }
            }
        }

        fun resize(width: Int, height: Int) = handler.post { setSize(width, height) }

        fun setRunning(on: Boolean) = handler.post {
            if (on == running) return@post
            running = on
            last = 0
            if (on && ready) Choreographer.getInstance().postFrameCallback(this)
        }

        fun finish() = handler.post {
            running = false
            Choreographer.getInstance().removeFrameCallback(this)
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
                if (egl != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, egl)
                EGL14.eglReleaseThread()
            }
            texture.release()
            thread.quitSafely()
        }

        /** The glow is soft, so a smaller picture scaled up looks the same and saves a lot of battery. */
        private fun setSize(viewWidth: Int, viewHeight: Int) {
            val scale = (MAX_PIXELS / max(viewWidth, viewHeight).coerceAtLeast(1)).coerceAtMost(1f)
            width = (viewWidth * scale).toInt().coerceAtLeast(1)
            height = (viewHeight * scale).toInt().coerceAtLeast(1)
            texture.setDefaultBufferSize(width, height)
        }

        private fun start() {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            check(EGL14.eglInitialize(display, version, 0, version, 1)) { "No EGL" }
            val wanted = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val found = IntArray(1)
            check(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, found, 0) && found[0] > 0) { "No OpenGL ES 3" }
            egl = EGL14.eglCreateContext(
                display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
            )
            check(egl != EGL14.EGL_NO_CONTEXT) { "No OpenGL context" }
            window = EGL14.eglCreateWindowSurface(display, configs[0], texture, intArrayOf(EGL14.EGL_NONE), 0)
            check(window != EGL14.EGL_NO_SURFACE && EGL14.eglMakeCurrent(display, window, window, egl)) { "No OpenGL surface" }

            program = GLES30.glCreateProgram()
            GLES30.glAttachShader(program, compile(GLES30.GL_VERTEX_SHADER, VERTEX))
            GLES30.glAttachShader(program, compile(GLES30.GL_FRAGMENT_SHADER, source))
            GLES30.glLinkProgram(program)
            val linked = IntArray(1)
            GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linked, 0)
            check(linked[0] != 0) { GLES30.glGetProgramInfoLog(program) }
            GLES30.glUseProgram(program)
            // One triangle that covers the whole picture.
            val corners = ByteBuffer.allocateDirect(24).order(ByteOrder.nativeOrder()).asFloatBuffer()
                .apply { put(floatArrayOf(-1f, -1f, 3f, -1f, -1f, 3f)).position(0) }
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, corners)
            GLES30.glEnableVertexAttribArray(0)
            uniform("uCore", palette.core)
            uniform("uGlow", palette.glow)
            uniform("uDeep", palette.deep)
        }

        private fun compile(type: Int, text: String): Int {
            val shader = GLES30.glCreateShader(type)
            GLES30.glShaderSource(shader, text)
            GLES30.glCompileShader(shader)
            val done = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, done, 0)
            check(done[0] != 0) { GLES30.glGetShaderInfoLog(shader) }
            return shader
        }

        private fun uniform(name: String, color: Color) =
            GLES30.glUniform3f(GLES30.glGetUniformLocation(program, name), color.red, color.green, color.blue)

        private fun uniform(name: String, value: Float) = GLES30.glUniform1f(GLES30.glGetUniformLocation(program, name), value)

        override fun doFrame(nanos: Long) {
            if (!running) return
            Choreographer.getInstance().postFrameCallback(this)
            val now = phase
            // Half the frames are plenty while nothing happens.
            if (frame++ % 2 == 1L && motion.resting && (now == Phase.OFF || now == Phase.WAITING)) return
            val seconds = if (last == 0L) 0f else ((nanos - last) / 1e9f).coerceIn(0f, 0.1f)
            last = nanos
            motion.advance(seconds, now, loudness())

            GLES30.glViewport(0, 0, width, height)
            GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "uSize"), width.toFloat(), height.toFloat())
            uniform("uTime", motion.time)
            uniform("uSweep", motion.sweep)
            uniform("uLevel", motion.level)
            uniform("uEnergy", motion.energy)
            GLES30.glClearColor(0f, 0f, 0f, 0f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            if (!EGL14.eglSwapBuffers(display, window)) running = false // The view is going away.
        }
    }

    private companion object {
        const val MAX_PIXELS = 640f
        const val VERTEX = "#version 300 es\nlayout(location = 0) in vec2 at;\nvoid main() { gl_Position = vec4(at, 0.0, 1.0); }\n"
    }
}

/** Turns what the assistant is doing into smooth movement. With [calm], it drifts slowly and only the voice moves it. */
class OrbMotion(private val calm: Boolean = false) {
    var time = 0f
        private set
    var sweep = 0f
        private set
    var level = 0f
        private set
    var energy = REST
        private set

    val resting: Boolean get() = level < 0.02f

    fun advance(seconds: Float, phase: Phase, loudness: Float?) {
        val target = when (phase) {
            Phase.OFF, Phase.WAITING -> 0f
            Phase.LISTENING -> loudness ?: 0f
            Phase.THINKING -> 0.10f + 0.06f * sin(time * 2.4f)
            // Some speech engines don't share their sound. Then it moves in the rhythm of ordinary speech.
            Phase.SPEAKING -> loudness ?: (0.34f + 0.20f * sin(time * 7.3f) + 0.16f * sin(time * 11.9f + 1f))
        }
        // Quick to rise and slower to fall, the way a drop moves.
        level += (target.coerceIn(0f, 1f) - level) * follow(seconds, if (target > level) 0.045f else 0.16f)
        val awake = when (phase) {
            Phase.OFF -> 0.32f
            Phase.WAITING -> REST
            Phase.LISTENING, Phase.THINKING -> 0.85f
            Phase.SPEAKING -> 1f
        }
        energy += (awake - energy) * follow(seconds, 0.35f)
        val pace = if (calm) 0.2f else 1f
        time += seconds * pace * (0.55f + 0.7f * energy + 0.9f * level)
        sweep += seconds * pace * if (phase == Phase.THINKING) 2.6f else 0.45f
    }

    /** How much of the way to go in [seconds], so that it looks the same at every frame rate. */
    private fun follow(seconds: Float, slowness: Float) = 1f - exp(-seconds / slowness)

    private companion object {
        const val REST = 0.45f
    }
}
