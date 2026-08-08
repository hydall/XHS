package com.xhl.xmb.wave

import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class WaveRenderer : GLSurfaceView.Renderer {

    private var program = 0
    private var aPos = 0
    private var uRes = 0
    private var uTime = 0
    private var uTop = 0
    private var uBottom = 0
    private var uWave = 0
    private var uIntensity = 0
    private var uParticles = 0

    private val quad: FloatBuffer = ByteBuffer
        .allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            position(0)
        }

    private var width = 1
    private var height = 1

    private var lastNanos = 0L
    /** Accumulated wave phase; changing the speed never makes the wave jump. */
    private var phase = 0f

    @Volatile private var top = floatArrayOf(0.05f, 0.12f, 0.24f)
    @Volatile private var bottom = floatArrayOf(0.01f, 0.03f, 0.07f)
    @Volatile private var wave = floatArrayOf(0.45f, 0.70f, 1.00f)
    @Volatile var speed: Float = 1f
    @Volatile var intensity: Float = 1f
    @Volatile var particles: Boolean = true

    fun setColors(topColor: Int, bottomColor: Int, waveColor: Int) {
        top = toVec(topColor)
        bottom = toVec(bottomColor)
        wave = toVec(waveColor)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        program = buildProgram(WaveShaders.VERTEX, WaveShaders.FRAGMENT)
        if (program != 0) {
            aPos = GLES20.glGetAttribLocation(program, "aPos")
            uRes = GLES20.glGetUniformLocation(program, "uRes")
            uTime = GLES20.glGetUniformLocation(program, "uTime")
            uTop = GLES20.glGetUniformLocation(program, "uTop")
            uBottom = GLES20.glGetUniformLocation(program, "uBottom")
            uWave = GLES20.glGetUniformLocation(program, "uWave")
            uIntensity = GLES20.glGetUniformLocation(program, "uIntensity")
            uParticles = GLES20.glGetUniformLocation(program, "uParticles")
        }
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        lastNanos = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = if (w > 0) w else 1
        height = if (h > 0) h else 1
        GLES20.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = if (lastNanos == 0L) 0f else ((now - lastNanos) / 1_000_000_000.0).toFloat()
        lastNanos = now
        phase += dt.coerceIn(0f, 0.1f) * speed

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        if (program == 0) return

        GLES20.glUseProgram(program)
        GLES20.glUniform2f(uRes, width.toFloat(), height.toFloat())
        GLES20.glUniform1f(uTime, phase)
        val t = top
        val b = bottom
        val w = wave
        GLES20.glUniform3f(uTop, t[0], t[1], t[2])
        GLES20.glUniform3f(uBottom, b[0], b[1], b[2])
        GLES20.glUniform3f(uWave, w[0], w[1], w[2])
        GLES20.glUniform1f(uIntensity, intensity)
        GLES20.glUniform1f(uParticles, if (particles) 1f else 0f)

        GLES20.glEnableVertexAttribArray(aPos)
        quad.position(0)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos)
    }

    private fun toVec(color: Int): FloatArray = floatArrayOf(
        Color.red(color) / 255f,
        Color.green(color) / 255f,
        Color.blue(color) / 255f
    )

    private fun buildProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compile(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compile(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        if (vs == 0 || fs == 0) return 0
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, vs)
        GLES20.glAttachShader(p, fs)
        GLES20.glLinkProgram(p)
        val status = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "link failed: " + GLES20.glGetProgramInfoLog(p))
            GLES20.glDeleteProgram(p)
            return 0
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return p
    }

    private fun compile(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "compile failed: " + GLES20.glGetShaderInfoLog(shader))
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private companion object {
        const val TAG = "XmbWave"
    }
}
