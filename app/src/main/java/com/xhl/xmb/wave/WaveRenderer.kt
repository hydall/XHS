package com.xhl.xmb.wave

import android.graphics.Color
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Random
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.sin

class WaveRenderer : GLSurfaceView.Renderer {

    private companion object {
        const val TAG = "XmbWave"

        /** Strands in the bundle. */
        const val STRANDS = 18

        /** Segments along one strand; more means a smoother S curve. */
        const val SEGMENTS = 168

        const val DOTS = 320

        val VERTS_PER_STRAND = (SEGMENTS + 1) * 2
    }

    // ------------------------------------------------------------- programs

    private var bgProgram = 0
    private var bgPos = 0
    private var bgRes = 0
    private var bgStart = 0
    private var bgEnd = 0
    private var bgDir = 0

    private var waveProgram = 0
    private var waveU = 0
    private var waveSide = 0
    private var waveStrand = 0
    private var waveTime = 0
    private var waveCount = 0
    private var waveAspect = 0
    private var waveHalfWidth = 0
    private var waveAmp = 0
    private var waveTint = 0
    private var waveOpacity = 0

    private var dotProgram = 0
    private var dotSeed = 0
    private var dotTime = 0
    private var dotSize = 0
    private var dotTint = 0
    private var dotOpacity = 0

    private val buffers = IntArray(3)

    // ---------------------------------------------------------------- state

    private var width = 1
    private var height = 1
    private var lastNanos = 0L
    private var phase = 0f

    @Volatile private var startColor = floatArrayOf(0f, 0f, 0.37f)
    @Volatile private var endColor = floatArrayOf(0.13f, 0.85f, 1f)
    @Volatile private var tint = floatArrayOf(0.85f, 0.95f, 1f)
    @Volatile private var dirX = 0.4617f
    @Volatile private var dirY = 0.887f

    @Volatile var speed: Float = 1f
    @Volatile var intensity: Float = 1f
    @Volatile var particles: Boolean = true

    fun setGradient(start: Int, end: Int, angleDeg: Float, accent: Int) {
        startColor = toVec(start)
        endColor = toVec(end)
        tint = toVec(accent).also {
            // strands are close to white with only a hint of the theme colour
            it[0] = 0.75f + 0.25f * it[0]
            it[1] = 0.75f + 0.25f * it[1]
            it[2] = 0.75f + 0.25f * it[2]
        }
        val radians = Math.toRadians(angleDeg.toDouble())
        dirX = cos(radians).toFloat()
        dirY = sin(radians).toFloat()
    }

    // -------------------------------------------------------------- surface

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        bgProgram = buildProgram(WaveShaders.BG_VERTEX, WaveShaders.BG_FRAGMENT)
        if (bgProgram != 0) {
            bgPos = GLES20.glGetAttribLocation(bgProgram, "aPos")
            bgRes = GLES20.glGetUniformLocation(bgProgram, "uRes")
            bgStart = GLES20.glGetUniformLocation(bgProgram, "uStart")
            bgEnd = GLES20.glGetUniformLocation(bgProgram, "uEnd")
            bgDir = GLES20.glGetUniformLocation(bgProgram, "uDir")
        }

        waveProgram = buildProgram(WaveShaders.WAVE_VERTEX, WaveShaders.WAVE_FRAGMENT)
        if (waveProgram != 0) {
            waveU = GLES20.glGetAttribLocation(waveProgram, "aU")
            waveSide = GLES20.glGetAttribLocation(waveProgram, "aSide")
            waveStrand = GLES20.glGetAttribLocation(waveProgram, "aStrand")
            waveTime = GLES20.glGetUniformLocation(waveProgram, "uTime")
            waveCount = GLES20.glGetUniformLocation(waveProgram, "uCount")
            waveAspect = GLES20.glGetUniformLocation(waveProgram, "uAspect")
            waveHalfWidth = GLES20.glGetUniformLocation(waveProgram, "uHalfWidth")
            waveAmp = GLES20.glGetUniformLocation(waveProgram, "uAmp")
            waveTint = GLES20.glGetUniformLocation(waveProgram, "uTint")
            waveOpacity = GLES20.glGetUniformLocation(waveProgram, "uOpacity")
        }

        dotProgram = buildProgram(WaveShaders.DOT_VERTEX, WaveShaders.DOT_FRAGMENT)
        if (dotProgram != 0) {
            dotSeed = GLES20.glGetAttribLocation(dotProgram, "aSeed")
            dotTime = GLES20.glGetUniformLocation(dotProgram, "uTime")
            dotSize = GLES20.glGetUniformLocation(dotProgram, "uPointSize")
            dotTint = GLES20.glGetUniformLocation(dotProgram, "uTint")
            dotOpacity = GLES20.glGetUniformLocation(dotProgram, "uOpacity")
        }

        GLES20.glGenBuffers(3, buffers, 0)
        upload(buffers[0], quadData())
        upload(buffers[1], strandData())
        upload(buffers[2], dotData())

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

        drawBackground()

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)
        drawWave()
        if (particles) drawDots()
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawBackground() {
        if (bgProgram == 0) return
        GLES20.glUseProgram(bgProgram)
        GLES20.glUniform2f(bgRes, width.toFloat(), height.toFloat())
        val s = startColor
        val e = endColor
        GLES20.glUniform3f(bgStart, s[0], s[1], s[2])
        GLES20.glUniform3f(bgEnd, e[0], e[1], e[2])
        GLES20.glUniform2f(bgDir, dirX, dirY)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[0])
        GLES20.glEnableVertexAttribArray(bgPos)
        GLES20.glVertexAttribPointer(bgPos, 2, GLES20.GL_FLOAT, false, 8, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(bgPos)
    }

    private fun drawWave() {
        if (waveProgram == 0) return
        GLES20.glUseProgram(waveProgram)
        GLES20.glUniform1f(waveTime, phase)
        GLES20.glUniform1f(waveCount, STRANDS.toFloat())
        GLES20.glUniform1f(waveAspect, width.toFloat() / height.toFloat())
        // half width of a strand, in normalised device units: one pixel is 2/h
        GLES20.glUniform1f(waveHalfWidth, 2.2f * 2f / height.toFloat())
        GLES20.glUniform1f(waveAmp, 1f)
        val t = tint
        GLES20.glUniform3f(waveTint, t[0], t[1], t[2])
        GLES20.glUniform1f(waveOpacity, 0.42f * intensity)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[1])
        GLES20.glEnableVertexAttribArray(waveU)
        GLES20.glEnableVertexAttribArray(waveSide)
        GLES20.glEnableVertexAttribArray(waveStrand)
        GLES20.glVertexAttribPointer(waveU, 1, GLES20.GL_FLOAT, false, 12, 0)
        GLES20.glVertexAttribPointer(waveSide, 1, GLES20.GL_FLOAT, false, 12, 4)
        GLES20.glVertexAttribPointer(waveStrand, 1, GLES20.GL_FLOAT, false, 12, 8)

        for (strand in 0 until STRANDS) {
            GLES20.glDrawArrays(
                GLES20.GL_TRIANGLE_STRIP,
                strand * VERTS_PER_STRAND,
                VERTS_PER_STRAND
            )
        }

        GLES20.glDisableVertexAttribArray(waveU)
        GLES20.glDisableVertexAttribArray(waveSide)
        GLES20.glDisableVertexAttribArray(waveStrand)
    }

    private fun drawDots() {
        if (dotProgram == 0) return
        GLES20.glUseProgram(dotProgram)
        GLES20.glUniform1f(dotTime, phase)
        GLES20.glUniform1f(dotSize, (height * 0.0018f + 1.2f))
        val t = tint
        GLES20.glUniform3f(dotTint, t[0], t[1], t[2])
        GLES20.glUniform1f(dotOpacity, 0.85f * intensity)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[2])
        GLES20.glEnableVertexAttribArray(dotSeed)
        GLES20.glVertexAttribPointer(dotSeed, 3, GLES20.GL_FLOAT, false, 12, 0)
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, DOTS)
        GLES20.glDisableVertexAttribArray(dotSeed)
    }

    // ----------------------------------------------------------- geometry

    private fun quadData(): FloatArray =
        floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)

    /**
     * One triangle strip per strand. The spine is evaluated in the vertex
     * shader, so all the CPU stores is where along the strand each vertex sits
     * and which side of the ribbon it belongs to.
     */
    private fun strandData(): FloatArray {
        val data = FloatArray(STRANDS * VERTS_PER_STRAND * 3)
        var i = 0
        for (strand in 0 until STRANDS) {
            for (segment in 0..SEGMENTS) {
                // overshoot both edges so the strands run off screen
                val u = -0.04f + segment / SEGMENTS.toFloat() * 1.08f
                data[i++] = u
                data[i++] = -1f
                data[i++] = strand.toFloat()
                data[i++] = u
                data[i++] = 1f
                data[i++] = strand.toFloat()
            }
        }
        return data
    }

    private fun dotData(): FloatArray {
        val random = Random(20061111L)
        val data = FloatArray(DOTS * 3)
        for (i in 0 until DOTS) {
            data[i * 3] = random.nextFloat()
            data[i * 3 + 1] = random.nextFloat()
            data[i * 3 + 2] = random.nextFloat()
        }
        return data
    }

    private fun upload(buffer: Int, data: FloatArray) {
        val fb: FloatBuffer = ByteBuffer
            .allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        fb.put(data)
        fb.position(0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffer)
        GLES20.glBufferData(
            GLES20.GL_ARRAY_BUFFER, data.size * 4, fb, GLES20.GL_STATIC_DRAW
        )
    }

    // -------------------------------------------------------------- helpers

    private fun toVec(color: Int): FloatArray = floatArrayOf(
        Color.red(color) / 255f,
        Color.green(color) / 255f,
        Color.blue(color) / 255f
    )

    private fun buildProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compile(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compile(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        if (vs == 0 || fs == 0) return 0
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "link failed: " + GLES20.glGetProgramInfoLog(program))
            GLES20.glDeleteProgram(program)
            return 0
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return program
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
}
