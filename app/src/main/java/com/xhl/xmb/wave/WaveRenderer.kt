package com.xhl.xmb.wave

import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import java.util.Random
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Draws the XMB background in the three passes the console uses: the gradient,
 * the wave, and the sparkles on top.
 *
 * The wave is a 100 x 100 grid rendered straight in clip space. Its height comes
 * from a small floating point texture that [SplinePipeline] refills every frame,
 * so the shape lives on the CPU and the shader only adds the deformation and the
 * fresnel shading. This follows linkev/PlayStation-3-XMB (MIT), which fitted the
 * whole thing against the console's own spline module.
 *
 * With [psp] set the handheld's background takes its place instead: no geometry
 * and no pipeline at all, one full screen pass for the gradient and the two
 * sheets together, see [PspShaders]. The sparkles are the same in both.
 */
class WaveRenderer : GLSurfaceView.Renderer {

    private companion object {
        const val TAG = "XmbWave"

        const val RES = SplineSettings.GRID_RESOLUTION
        const val TEX_W = SplineSettings.SPLINE_TEX_WIDTH
        const val TEX_H = SplineSettings.SPLINE_TEX_HEIGHT
    }

    // ------------------------------------------------------------- programs

    private var bgProgram = 0
    private var bgPos = 0
    private var bgColorStart = 0
    private var bgColorEnd = 0
    private var bgDir = 0
    private var bgTMin = 0
    private var bgTSpan = 0
    private var bgAlpha = 0

    private var texProgram = 0
    private var texPos = 0
    private var texDim = 0

    private var waveProgram = 0
    private var wavePos = 0
    private var waveTime = 0
    private var waveTint = 0
    private var waveOpacity = 0
    private var waveVerticalScale = 0
    private var waveVerticalOffset = 0

    private var pspProgram = 0
    private var pspPos = 0
    private var pspResolution = 0
    private var pspTime = 0
    private var pspIntensity = 0
    private var pspGradientNear = 0
    private var pspGradientFar = 0
    private var pspCornerFlip = 0
    private var pspSheet1 = 0
    private var pspSheet2 = 0
    private var pspOverWallpaper = 0

    private var dotProgram = 0
    private var dotSeed = 0
    private var dotTime = 0
    private var dotRatio = 0
    private var dotTint = 0
    private var dotOpacity = 0
    private var dotSizeScale = 0
    private var dotVerticalScale = 0
    private var dotVerticalOffset = 0

    private var blurProgram = 0
    private var blurPos = 0
    private var blurStep = 0

    private var bloomProgram = 0
    private var bloomPos = 0
    private var bloomStrength = 0

    private val buffers = IntArray(4)
    private val textures = IntArray(1)
    private val backdropTexture = IntArray(1)
    private var indexCount = 0

    /** The pair of buffers the glow is drawn into and blurred between. */
    private val bloomFrame = IntArray(2)
    private val bloomTexture = IntArray(2)
    private var bloomWidth = 0
    private var bloomHeight = 0
    private var bloomReady = false

    // ---------------------------------------------------------------- state

    private val pipeline = SplinePipeline()
    private val displacement = FloatArray(TEX_W * TEX_H)
    private val displacementBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(displacement.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    private var width = 1
    private var height = 1
    private var lastNanos = 0L
    private var phase = 0f

    @Volatile private var startColor = floatArrayOf(0f, 0f, 0.37f)
    @Volatile private var endColor = floatArrayOf(0.13f, 0.85f, 1f)
    @Volatile private var tint = floatArrayOf(1f, 1f, 1f)

    /**
     * What the ribbons are tinted with over the wallpaper, where the gradient
     * is not drawn: there the wave is the only thing carrying the theme, so it
     * keeps far more of the colour than the console's near white wave does.
     */
    @Volatile private var overTint = floatArrayOf(1f, 1f, 1f)
    @Volatile private var dirX = 0.4617f
    @Volatile private var dirY = 0.887f
    @Volatile private var tMin = 0f
    @Volatile private var tSpan = 1f

    /** Which corner of the screen the PSP gradient reaches [startColor] in. */
    @Volatile private var cornerFlip = floatArrayOf(1f, 1f)

    /** The two sheets of the PSP background, see [setPspSheets]. */
    @Volatile private var sheet1 = floatArrayOf(0f, 0.24f, 0.38f)
    @Volatile private var sheet2 = floatArrayOf(0f, 0.19f, 0.31f)

    @Volatile var speed: Float = 1f
    @Volatile var intensity: Float = 1f
    @Volatile var particles: Boolean = true

    /**
     * True while the handheld's background is drawn instead of the console's:
     * one full screen pass in place of the gradient and the wave, see
     * [PspShaders]. Over the wallpaper the gradient is skipped and the sheets
     * are drawn with alpha so the wallpaper shows through them.
     */
    @Volatile var psp: Boolean = false

    /**
     * True while the wave is drawn over the Android wallpaper. The gradient is
     * then not drawn at all and the frame is cleared to nothing, so what the
     * system draws below the launcher shows between the ribbons.
     */
    @Volatile var overWallpaper: Boolean = false

    /**
     * How far down the wallpaper is taken, 0 to 1 — but only the copy of it
     * drawn here. The wallpaper the system itself draws is dimmed behind the
     * window by the window manager; this is what is left to do where the blur
     * has replaced that wallpaper with a picture of our own.
     */
    @Volatile var wallpaperDim: Float = 0f

    /**
     * The blurred wallpaper to be drawn under the ribbons, or null while the
     * wallpaper is left as the system draws it. Only the GL thread may upload
     * it, so it is handed over here and taken by the next frame.
     */
    @Volatile private var pendingBackdrop: Bitmap? = null
    @Volatile private var backdropDirty = false

    /** GL thread only: whether the texture currently holds a wallpaper. */
    private var backdropReady = false

    /** What the frame was last cleared to, so the colour is only set on a change. */
    private var clearedToNothing = false

    /**
     * The wallpaper, blurred, to be drawn under the wave instead of letting the
     * system's own wallpaper show through it. Null puts the frame back to
     * see-through. Called from the main thread.
     */
    fun setBackdrop(bitmap: Bitmap?) {
        pendingBackdrop = bitmap
        backdropDirty = true
    }

    /**
     * [angleDeg] is stored the way the extracted `.dds` gradients store it, with
     * y pointing down, so the direction runs against a y down uv and the ramp is
     * normalised over the corners of the unit square.
     */
    /**
     * [ribbon] and [ribbonOverWallpaper] are the two colours the ribbons are
     * painted in, already lifted by [com.xhl.xmb.theme.XmbTheme.ribbonColor]:
     * over the gradient the wave keeps only a hint of the theme, over the
     * wallpaper it carries the colour itself.
     */
    fun setGradient(
        start: Int,
        end: Int,
        angleDeg: Float,
        ribbon: Int,
        ribbonOverWallpaper: Int
    ) {
        startColor = toVec(start)
        endColor = toVec(end)
        tint = toVec(ribbon)
        overTint = toVec(ribbonOverWallpaper)

        val radians = Math.toRadians(angleDeg.toDouble())
        val dx = cos(radians).toFloat()
        val dy = sin(radians).toFloat()
        dirX = dx
        dirY = dy

        val lo = min(min(0f, dx), min(dy, dx + dy))
        val hi = max(max(0f, dx), max(dy, dx + dy))
        tMin = lo
        tSpan = max(1e-6f, hi - lo)

        // The PSP gradient is not a ramp along the direction but a product of
        // the two axes, deepest in one corner. Which corner is taken from the
        // same angle: the one the linear ramp starts in, where the dot product
        // above is least, so both backgrounds put [startColor] in one place.
        cornerFlip = floatArrayOf(if (dx > 0f) 1f else 0f, if (dy > 0f) 1f else 0f)
    }

    /**
     * The two sheets of the PSP background, already mixed by
     * [com.xhl.xmb.theme.XmbTheme.pspSheetColor]: what is drawn is a seventh of
     * each colour plus a glow in the same hue, so it is the tone and the
     * distance between the two that carry, not their strength.
     */
    fun setPspSheets(first: Int, second: Int) {
        sheet1 = toVec(first)
        sheet2 = toVec(second)
    }

    // ------------------------------------------------------------- surface

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        bgProgram = buildProgram(WaveShaders.BG_VERTEX, WaveShaders.BG_FRAGMENT)
        if (bgProgram != 0) {
            bgPos = GLES30.glGetAttribLocation(bgProgram, "aPos")
            bgColorStart = GLES30.glGetUniformLocation(bgProgram, "uColorStart")
            bgColorEnd = GLES30.glGetUniformLocation(bgProgram, "uColorEnd")
            bgDir = GLES30.glGetUniformLocation(bgProgram, "uDir")
            bgTMin = GLES30.glGetUniformLocation(bgProgram, "uTMin")
            bgTSpan = GLES30.glGetUniformLocation(bgProgram, "uTSpan")
            bgAlpha = GLES30.glGetUniformLocation(bgProgram, "uAlpha")
        }

        texProgram = buildProgram(WaveShaders.BG_VERTEX, WaveShaders.BG_TEXTURE_FRAGMENT)
        if (texProgram != 0) {
            texPos = GLES30.glGetAttribLocation(texProgram, "aPos")
            texDim = GLES30.glGetUniformLocation(texProgram, "uDim")
            GLES30.glUseProgram(texProgram)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(texProgram, "uTex"), 1)
        }

        waveProgram = buildProgram(WaveShaders.WAVE_VERTEX, WaveShaders.WAVE_FRAGMENT)
        if (waveProgram != 0) {
            wavePos = GLES30.glGetAttribLocation(waveProgram, "aPos")
            waveTime = GLES30.glGetUniformLocation(waveProgram, "uTime")
            waveTint = GLES30.glGetUniformLocation(waveProgram, "uTint")
            waveOpacity = GLES30.glGetUniformLocation(waveProgram, "uOpacity")
            waveVerticalScale = GLES30.glGetUniformLocation(waveProgram, "uVerticalScale")
            waveVerticalOffset = GLES30.glGetUniformLocation(waveProgram, "uVerticalOffset")
            setWaveConstants()
        }

        pspProgram = buildProgram(WaveShaders.BG_VERTEX, PspShaders.FRAGMENT)
        if (pspProgram != 0) {
            pspPos = GLES30.glGetAttribLocation(pspProgram, "aPos")
            pspResolution = GLES30.glGetUniformLocation(pspProgram, "uResolution")
            pspTime = GLES30.glGetUniformLocation(pspProgram, "uTime")
            pspIntensity = GLES30.glGetUniformLocation(pspProgram, "uIntensity")
            pspGradientNear = GLES30.glGetUniformLocation(pspProgram, "uGradientNear")
            pspGradientFar = GLES30.glGetUniformLocation(pspProgram, "uGradientFar")
            pspCornerFlip = GLES30.glGetUniformLocation(pspProgram, "uCornerFlip")
            pspSheet1 = GLES30.glGetUniformLocation(pspProgram, "uSheet1")
            pspSheet2 = GLES30.glGetUniformLocation(pspProgram, "uSheet2")
            pspOverWallpaper = GLES30.glGetUniformLocation(pspProgram, "uOverWallpaper")
            setPspConstants()
        }

        dotProgram = buildProgram(WaveShaders.DOT_VERTEX, WaveShaders.DOT_FRAGMENT)
        if (dotProgram != 0) {
            dotSeed = GLES30.glGetAttribLocation(dotProgram, "aSeed")
            dotTime = GLES30.glGetUniformLocation(dotProgram, "uTime")
            dotRatio = GLES30.glGetUniformLocation(dotProgram, "uRatio")
            dotTint = GLES30.glGetUniformLocation(dotProgram, "uTint")
            dotOpacity = GLES30.glGetUniformLocation(dotProgram, "uOpacity")
            dotSizeScale = GLES30.glGetUniformLocation(dotProgram, "uSizeScale")
            dotVerticalScale = GLES30.glGetUniformLocation(dotProgram, "uVerticalScale")
            dotVerticalOffset = GLES30.glGetUniformLocation(dotProgram, "uVerticalOffset")
            setDotConstants()
        }

        blurProgram = buildProgram(WaveShaders.BG_VERTEX, WaveShaders.BLUR_FRAGMENT)
        if (blurProgram != 0) {
            blurPos = GLES30.glGetAttribLocation(blurProgram, "aPos")
            blurStep = GLES30.glGetUniformLocation(blurProgram, "uStep")
            GLES30.glUseProgram(blurProgram)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(blurProgram, "uTex"), 0)
        }

        bloomProgram = buildProgram(WaveShaders.BG_VERTEX, WaveShaders.BLOOM_FRAGMENT)
        if (bloomProgram != 0) {
            bloomPos = GLES30.glGetAttribLocation(bloomProgram, "aPos")
            bloomStrength = GLES30.glGetUniformLocation(bloomProgram, "uStrength")
            GLES30.glUseProgram(bloomProgram)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(bloomProgram, "uTex"), 0)
        }

        // Nothing survived the context, so the old names are not deleted but
        // dropped: another object may already be holding them.
        bloomReady = false
        bloomFrame[0] = 0
        bloomFrame[1] = 0
        bloomTexture[0] = 0
        bloomTexture[1] = 0

        GLES30.glGenBuffers(4, buffers, 0)
        uploadFloats(buffers[0], floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
        uploadFloats(buffers[1], gridVertices())
        val indices = gridIndices()
        indexCount = indices.size
        uploadIndices(buffers[2], indices)
        uploadFloats(buffers[3], particleSeeds())

        createSplineTexture()
        createBackdropTexture()

        GLES30.glClearColor(0f, 0f, 0f, 1f)
        clearedToNothing = false
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        lastNanos = 0L
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = if (w > 0) w else 1
        height = if (h > 0) h else 1
        GLES30.glViewport(0, 0, width, height)
        if (waveProgram != 0) {
            GLES30.glUseProgram(waveProgram)
            setWaveLayout()
        }
        if (dotProgram != 0) {
            GLES30.glUseProgram(dotProgram)
            setDotLayout()
        }
        createBloomTargets()
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = if (lastNanos == 0L) 0f else ((now - lastNanos) / 1_000_000_000.0).toFloat()
        lastNanos = now
        phase += dt.coerceIn(0f, 0.1f) * speed

        uploadBackdropIfNeeded()

        if (psp) {
            drawPspFrame()
            return
        }

        updateSplineTexture()
        // Before the frame itself, not after it: everything drawn off screen is
        // done with in one go, and the frame is then one pass from clear to
        // swap, which is what a tiled GPU wants.
        val bloomed = renderBloom(wave = true)

        val toNothing = overWallpaper
        // A blurred wallpaper of our own covers the frame again: it is drawn
        // here, under the ribbons, precisely because nothing above the wave's
        // surface could blur the wallpaper without blurring the wave with it.
        val drawsWallpaper = toNothing && backdropReady
        val clearToNothing = toNothing && !drawsWallpaper
        if (clearToNothing != clearedToNothing) {
            clearedToNothing = clearToNothing
            GLES30.glClearColor(0f, 0f, 0f, if (clearToNothing) 0f else 1f)
        }
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        // Over the wallpaper the backdrop is only the dimming, and it is drawn
        // over nothing rather than over the gradient, so it needs blending.
        if (clearToNothing) {
            GLES30.glEnable(GLES30.GL_BLEND)
            blendOver()
        } else {
            GLES30.glDisable(GLES30.GL_BLEND)
        }
        if (drawsWallpaper) drawWallpaperBackdrop() else if (!toNothing) drawBackdrop()

        GLES30.glEnable(GLES30.GL_BLEND)
        blendOver()
        setWaveViewport(width, height)
        drawWave()

        if (particles) {
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
            drawParticles(1f)
        }
        GLES30.glViewport(0, 0, width, height)

        if (bloomed) drawBloom()

        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /**
     * Laying one thing over another, where the colour drawn does not carry its
     * own alpha. The alpha channel is added instead of taking the source alpha
     * as its factor as well, which would square it: the frame would be left
     * more see-through than what was drawn into it, and the wave would show the
     * black behind the launcher through its own ribbons.
     */
    private fun blendOver() {
        GLES30.glBlendFuncSeparate(
            GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA,
            GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA
        )
    }

    /**
     * The handheld's background: one full screen pass draws the gradient and
     * both sheets together, and the sparkles go over it. Nothing of the
     * console's wave is computed — the displacement texture is not even
     * refilled — and nothing shows through, so the frame is cleared opaque.
     */
    private fun drawPspFrame() {
        val bloomed = renderBloom(wave = false)

        val toNothing = overWallpaper
        val drawsWallpaper = toNothing && backdropReady
        val clearToNothing = toNothing && !drawsWallpaper
        if (clearToNothing != clearedToNothing) {
            clearedToNothing = clearToNothing
            GLES30.glClearColor(0f, 0f, 0f, if (clearToNothing) 0f else 1f)
        }
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        if (drawsWallpaper) {
            GLES30.glDisable(GLES30.GL_BLEND)
            drawWallpaperBackdrop()
        }

        GLES30.glEnable(GLES30.GL_BLEND)
        blendOver()
        if (pspProgram != 0) {
            GLES30.glUseProgram(pspProgram)
            GLES30.glUniform1f(pspOverWallpaper, if (toNothing) 1f else 0f)
        }
        drawPsp()

        if (particles || bloomed) {
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
            if (particles) drawParticles(1f)
            if (bloomed) drawBloom()
            GLES30.glDisable(GLES30.GL_BLEND)
        } else {
            GLES30.glDisable(GLES30.GL_BLEND)
        }
    }

    private fun drawPsp() {
        if (pspProgram == 0) return
        GLES30.glUseProgram(pspProgram)
        GLES30.glUniform2f(pspResolution, width.toFloat(), height.toFloat())
        GLES30.glUniform1f(pspTime, phase)
        GLES30.glUniform1f(pspIntensity, intensity)
        GLES30.glUniform3f(
            pspGradientNear, startColor[0], startColor[1], startColor[2]
        )
        GLES30.glUniform3f(pspGradientFar, endColor[0], endColor[1], endColor[2])
        GLES30.glUniform2f(pspCornerFlip, cornerFlip[0], cornerFlip[1])
        GLES30.glUniform3f(pspSheet1, sheet1[0], sheet1[1], sheet1[2])
        GLES30.glUniform3f(pspSheet2, sheet2[0], sheet2[1], sheet2[2])
        drawQuad(pspPos)
    }

    /**
     * What lies under the wave when the wave is the whole background: the theme
     * gradient. Over the wallpaper nothing is drawn here at all — the dimming
     * that used to go in this place is now laid behind the whole window by the
     * window manager, which is the one place it can be laid that is not part of
     * the window and so cannot be carried off by the Home animation.
     */
    private fun drawBackdrop() {
        if (bgProgram == 0) return
        GLES30.glUseProgram(bgProgram)
        GLES30.glUniform3f(bgColorStart, startColor[0], startColor[1], startColor[2])
        GLES30.glUniform3f(bgColorEnd, endColor[0], endColor[1], endColor[2])
        GLES30.glUniform1f(bgAlpha, 1f)
        GLES30.glUniform2f(bgDir, dirX, dirY)
        GLES30.glUniform1f(bgTMin, tMin)
        GLES30.glUniform1f(bgTSpan, tSpan)
        drawQuad(bgPos)
    }

    /** The screen filling quad every full frame pass is drawn over. */
    private fun drawQuad(position: Int) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[0])
        GLES30.glEnableVertexAttribArray(position)
        GLES30.glVertexAttribPointer(position, 2, GLES30.GL_FLOAT, false, 8, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(position)
    }

    /**
     * The blurred wallpaper, over the whole frame and opaque, with the dimming
     * multiplied into it: what the wave then draws lies on top of both.
     */
    private fun drawWallpaperBackdrop() {
        if (texProgram == 0) return
        GLES30.glUseProgram(texProgram)
        GLES30.glUniform1f(texDim, wallpaperDim.coerceIn(0f, 1f))
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, backdropTexture[0])
        drawQuad(texPos)
        // The wave reads its displacement from unit zero, and leaves it bound.
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    /**
     * Takes whatever the main thread last handed over. A wallpaper that could
     * not be snapshotted arrives as null, and then the frame goes back to being
     * see-through and the system's own wallpaper shows through it unblurred.
     */
    private fun uploadBackdropIfNeeded() {
        if (!backdropDirty) return
        backdropDirty = false
        val bitmap = pendingBackdrop
        if (bitmap == null || bitmap.isRecycled || backdropTexture[0] == 0) {
            backdropReady = false
            return
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, backdropTexture[0])
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        backdropReady = true
    }

    private fun updateSplineTexture() {
        pipeline.writeDisplacement(phase, displacement)
        displacementBuffer.position(0)
        displacementBuffer.put(displacement)
        displacementBuffer.position(0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[0])
        GLES30.glTexSubImage2D(
            GLES30.GL_TEXTURE_2D, 0, 0, 0, TEX_W, TEX_H,
            GLES30.GL_RED, GLES30.GL_FLOAT, displacementBuffer
        )
    }

    private fun drawWave() {
        if (waveProgram == 0) return
        GLES30.glUseProgram(waveProgram)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[0])

        GLES30.glUniform1f(waveTime, phase)
        val t = ribbonTint()
        GLES30.glUniform3f(waveTint, t[0], t[1], t[2])
        GLES30.glUniform1f(waveOpacity, (SplineSettings.OPACITY * intensity).coerceIn(0f, 1f))

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[1])
        GLES30.glEnableVertexAttribArray(wavePos)
        GLES30.glVertexAttribPointer(wavePos, 2, GLES30.GL_FLOAT, false, 8, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, buffers[2])
        GLES30.glDrawElements(GLES30.GL_TRIANGLE_STRIP, indexCount, GLES30.GL_UNSIGNED_SHORT, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        GLES30.glDisableVertexAttribArray(wavePos)
    }

    /**
     * [sizeScale] is what the sparkles are sized by: one in the frame, and the
     * downscale of the glow buffer when they are drawn into that instead.
     */
    private fun drawParticles(sizeScale: Float) {
        if (dotProgram == 0) return
        GLES30.glUseProgram(dotProgram)

        GLES30.glUniform1f(dotSizeScale, sizeScale)
        GLES30.glUniform1f(dotTime, phase)
        GLES30.glUniform1f(
            dotRatio, (width.toFloat() / height.toFloat()).coerceIn(1f, 2f) * 0.375f
        )
        val t = ribbonTint()
        GLES30.glUniform3f(dotTint, t[0], t[1], t[2])
        GLES30.glUniform1f(dotOpacity, SplineSettings.PARTICLE_OPACITY * intensity)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffers[3])
        GLES30.glEnableVertexAttribArray(dotSeed)
        GLES30.glVertexAttribPointer(dotSeed, 3, GLES30.GL_FLOAT, false, 12, 0)
        GLES30.glDrawArrays(GLES30.GL_POINTS, 0, SplineSettings.PARTICLE_COUNT)
        GLES30.glDisableVertexAttribArray(dotSeed)
    }

    /** The colour the wave and its sparkles are drawn in, in this background. */
    private fun ribbonTint(): FloatArray = if (overWallpaper) overTint else tint

    // ----------------------------------------------------------------- bloom

    /**
     * Draws what glows — the ribbons if [wave], the sparkles either way — into
     * the half sized buffer on its own, and blurs it there twice. Nothing of the
     * background goes in: the light is collected apart from what it falls on,
     * and [drawBloom] adds it back once the frame underneath is finished.
     *
     * Returns whether there is anything to add back.
     */
    private fun renderBloom(wave: Boolean): Boolean {
        if (!bloomReady || (!wave && !particles)) return false

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bloomFrame[0])
        GLES30.glViewport(0, 0, bloomWidth, bloomHeight)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        clearedToNothing = true
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        GLES30.glEnable(GLES30.GL_BLEND)
        if (wave) {
            // The ribbons carry their brightness in their alpha and overlap each
            // other, so what is collected is every one of them weighed by it.
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)
            setWaveViewport(bloomWidth, bloomHeight)
            drawWave()
        }
        if (particles) {
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
            drawParticles(1f / SplineSettings.BLOOM_DOWNSCALE)
        }
        GLES30.glDisable(GLES30.GL_BLEND)

        GLES30.glViewport(0, 0, bloomWidth, bloomHeight)
        blurBloom(SplineSettings.BLOOM_RADIUS_NEAR)
        blurBloom(SplineSettings.BLOOM_RADIUS_FAR)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, width, height)
        return true
    }

    /**
     * One gaussian of width [radius], across and then down, so the pair leaves
     * the result back in the buffer it started in.
     */
    private fun blurBloom(radius: Float) {
        GLES30.glUseProgram(blurProgram)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bloomFrame[1])
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bloomTexture[0])
        GLES30.glUniform2f(blurStep, radius / bloomWidth, 0f)
        drawQuad(blurPos)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bloomFrame[0])
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bloomTexture[1])
        GLES30.glUniform2f(blurStep, 0f, radius / bloomHeight)
        drawQuad(blurPos)
    }

    /**
     * The blurred light back over the finished frame, added. Blending is left to
     * the caller to enable; the function picks the equation it needs.
     */
    private fun drawBloom() {
        GLES30.glUseProgram(bloomProgram)
        GLES30.glUniform1f(bloomStrength, SplineSettings.BLOOM_STRENGTH)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bloomTexture[0])
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)
        drawQuad(bloomPos)
    }

    // ------------------------------------------------------------- uniforms

    /** Everything on the wave program that never moves, set once at link time. */
    private fun setWaveConstants() {
        GLES30.glUseProgram(waveProgram)
        uniform1f(waveProgram, "uFlowSpeed", SplineSettings.FLOW_SPEED)
        uniform1f(waveProgram, "uTension", SplineSettings.TENSION)
        uniform1f(waveProgram, "uDamping", SplineSettings.DAMPING)
        uniform1f(waveProgram, "uLength", SplineSettings.LENGTH)
        uniform1f(waveProgram, "uSpacing", SplineSettings.SPACING)
        uniform1f(waveProgram, "uPerturbation", SplineSettings.PERTURBATION)
        uniform1f(waveProgram, "uPerturbationScale", SplineSettings.PERTURBATION_SCALE)
        uniform1f(waveProgram, "uTimeStep", SplineSettings.TIME_STEP)
        uniform1f(waveProgram, "uWaveCosAmp", SplineSettings.WAVE_COS_AMP)
        uniform1f(waveProgram, "uWaveBias", SplineSettings.WAVE_BIAS)
        uniform1f(waveProgram, "uWaveHeightScale", waveHeightScale())
        setWaveLayout()
        uniform1f(waveProgram, "uWaveSoftClip", SplineSettings.WAVE_SOFT_CLIP)
        uniform1f(waveProgram, "uFfdYAmp", SplineSettings.FFD_Y_AMP)
        uniform1f(waveProgram, "uFfdZAmp", SplineSettings.FFD_Z_AMP)
        uniform1f(waveProgram, "uZDetailScale", SplineSettings.Z_DETAIL_SCALE)
        uniform1f(waveProgram, "uBrightness", SplineSettings.BRIGHTNESS)
        uniform1f(waveProgram, "uFresnelPower", SplineSettings.FRESNEL_POWER)
        uniform1f(waveProgram, "uFresnelScale", SplineSettings.FRESNEL_SCALE)
        uniform3f(
            waveProgram, "uFfdScale1",
            SplineSettings.FFD_SCALE_1_X, SplineSettings.FFD_SCALE_1_Y, SplineSettings.FFD_SCALE_1_Z
        )
        uniform3f(
            waveProgram, "uFfdScale2",
            SplineSettings.FFD_SCALE_2_X, SplineSettings.FFD_SCALE_2_Y, SplineSettings.FFD_SCALE_2_Z
        )
        uniform3f(
            waveProgram, "uFfdOffset",
            SplineSettings.FFD_OFFSET_X, SplineSettings.FFD_OFFSET_Y, SplineSettings.FFD_OFFSET_Z
        )
        GLES30.glUniform1i(GLES30.glGetUniformLocation(waveProgram, "uSplineTex"), 0)
    }

    private fun waveHeightScale(): Float = SplineSettings.WAVE_HEIGHT_SCALE

    private fun setWaveLayout() {
        GLES30.glUniform1f(waveVerticalScale, verticalScale())
        GLES30.glUniform1f(waveVerticalOffset, 0f)
    }

    /** Everything the handheld's pass keeps still, set once at link time. */
    private fun setPspConstants() {
        GLES30.glUseProgram(pspProgram)
        uniform1f(pspProgram, "uTimeScale", PspSettings.TIME_SCALE)
        uniform1f(pspProgram, "uBreathePeriod1", PspSettings.BREATHE_PERIOD_1)
        uniform1f(pspProgram, "uBreathePeriod2", PspSettings.BREATHE_PERIOD_2)
        uniform1f(pspProgram, "uBreatheAmount", PspSettings.BREATHE_AMOUNT)
        uniform1f(pspProgram, "uWaveLength", PspSettings.WAVE_LENGTH)
        uniform1f(pspProgram, "uWavePeriod", PspSettings.WAVE_PERIOD)
        uniform1f(pspProgram, "uWaveAmplitude", PspSettings.WAVE_AMPLITUDE)
        uniform1f(pspProgram, "uWaveWobble", PspSettings.WAVE_WOBBLE)
        uniform1f(pspProgram, "uRipplePeriod", PspSettings.RIPPLE_PERIOD)
        uniform1f(pspProgram, "uRippleAmp1", PspSettings.RIPPLE_AMP_1)
        uniform1f(pspProgram, "uRippleAmp2", PspSettings.RIPPLE_AMP_2)
        uniform1f(pspProgram, "uBaseline", PspSettings.BASELINE)
        uniform1f(pspProgram, "uUnitsAcross", PspSettings.UNITS_ACROSS)
        uniform1f(pspProgram, "uUnitHeight", PspSettings.UNIT_HEIGHT)
        uniform1f(pspProgram, "uWideAspect", PspSettings.WIDE_ASPECT)
        uniform1f(pspProgram, "uWideUnitsPerAspect", PspSettings.WIDE_UNITS_PER_ASPECT)
        uniform1f(pspProgram, "uWideUnitHeight", PspSettings.WIDE_UNIT_HEIGHT)
        uniform1f(pspProgram, "uReferenceAspect", PspSettings.REFERENCE_ASPECT)
        uniform1f(pspProgram, "uSheetDivisor", PspSettings.SHEET_DIVISOR)
        uniform1f(pspProgram, "uEdgeGlow", PspSettings.EDGE_GLOW)
        uniform1f(pspProgram, "uEdgeDepth", PspSettings.EDGE_DEPTH)
        uniform1f(pspProgram, "uDepthGlow", PspSettings.DEPTH_GLOW)
        uniform1f(pspProgram, "uDepthDepth", PspSettings.DEPTH_DEPTH)
        uniform1f(pspProgram, "uReferenceHeight", PspSettings.REFERENCE_HEIGHT)
        uniform1f(pspProgram, "uDither", PspSettings.DITHER)
        GLES30.glUniform1f(pspOverWallpaper, 0f)
    }

    private fun setDotConstants() {
        GLES30.glUseProgram(dotProgram)
        uniform1f(dotProgram, "uFlowSpeed", SplineSettings.PARTICLE_FLOW_SPEED)
        uniform1f(dotProgram, "uSizeBase", SplineSettings.PARTICLE_SIZE_BASE * 4.5f)
        uniform1f(dotProgram, "uSizeVar", SplineSettings.PARTICLE_SIZE_VAR * 4.5f)
        setDotLayout()
    }

    private fun setDotLayout() {
        GLES30.glUniform1f(dotVerticalScale, verticalScale())
        GLES30.glUniform1f(dotVerticalOffset, 0f)
    }

    private fun verticalScale(): Float = 1f

    /**
     * Where the wave sits in a buffer [w] by [h] — the frame itself, or the
     * smaller one the glow is collected in, which is the same picture and so
     * takes the same placement scaled down with it.
     */
    private fun setWaveViewport(w: Int, h: Int) {
        val zoom = if (height > width) 1.5f else 1f
        val viewportWidth = (w * zoom).toInt()
        val viewportHeight = (h * zoom).toInt()
        val x = (w - viewportWidth) / 2
        val y = (h * 0.3f - viewportHeight / 2f).toInt()
        GLES30.glViewport(x, y, viewportWidth, viewportHeight)
    }

    private fun uniform1f(program: Int, name: String, value: Float) {
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, name), value)
    }

    private fun uniform3f(program: Int, name: String, x: Float, y: Float, z: Float) {
        GLES30.glUniform3f(GLES30.glGetUniformLocation(program, name), x, y, z)
    }

    // ------------------------------------------------------------- geometry

    /** One vertex per grid corner, in clip space. */
    private fun gridVertices(): FloatArray {
        val data = FloatArray(RES * RES * 2)
        var i = 0
        for (y in 0 until RES) {
            val fy = y.toFloat() / (RES - 1) * 2f - 1f
            for (x in 0 until RES) {
                data[i++] = x.toFloat() / (RES - 1) * 2f - 1f
                data[i++] = fy
            }
        }
        return data
    }

    /**
     * One triangle strip per row of cells, stitched into a single strip with a
     * pair of degenerate triangles between rows.
     */
    private fun gridIndices(): ShortArray {
        val strips = RES - 1
        val data = ShortArray(strips * (RES * 2 + 2) - 2)
        var i = 0
        for (s in 0 until strips) {
            if (s > 0) {
                data[i] = data[i - 1]
                data[i + 1] = ((s + 1) * RES).toShort()
                i += 2
            }
            for (x in 0 until RES) {
                data[i++] = ((s + 1) * RES + x).toShort()
                data[i++] = (s * RES + x).toShort()
            }
        }
        return data
    }

    private fun particleSeeds(): FloatArray {
        val random = Random(20061111L)
        val data = FloatArray(SplineSettings.PARTICLE_COUNT * 3)
        for (i in 0 until SplineSettings.PARTICLE_COUNT) {
            data[i * 3] = random.nextFloat()
            data[i * 3 + 1] = random.nextFloat()
            // heavily biased towards small, so only a few sparkles come out large
            data[i * 3 + 2] = Math.pow(random.nextDouble(), 8.0).toFloat() + 0.1f
        }
        return data
    }

    /**
     * R16F rather than R32F: half floats are the widest format ES 3.0 promises to
     * filter, and the heights are small enough that the precision never shows.
     */
    private fun createSplineTexture() {
        GLES30.glGenTextures(1, textures, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[0])
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR
        )
        displacementBuffer.position(0)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R16F, TEX_W, TEX_H, 0,
            GLES30.GL_RED, GLES30.GL_FLOAT, displacementBuffer
        )
    }

    /**
     * Empty to begin with: the blurred wallpaper is uploaded into it whenever
     * one arrives, and after a lost context the one last handed over is asked
     * for again.
     */
    private fun createBackdropTexture() {
        GLES30.glGenTextures(1, backdropTexture, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, backdropTexture[0])
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR
        )
        GLES30.glTexParameteri(
            GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR
        )
        backdropReady = false
        backdropDirty = true
    }

    /**
     * The pair of half sized buffers the glow is drawn into and blurred between.
     * Eight bits a channel is enough: what goes in is light already faded to
     * almost nothing, and only a third of it comes back out.
     *
     * Called again on every resize, and the old pair goes with the old size.
     */
    private fun createBloomTargets() {
        releaseBloomTargets()
        if (blurProgram == 0 || bloomProgram == 0) return

        bloomWidth = max(1, width / SplineSettings.BLOOM_DOWNSCALE)
        bloomHeight = max(1, height / SplineSettings.BLOOM_DOWNSCALE)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glGenTextures(2, bloomTexture, 0)
        GLES30.glGenFramebuffers(2, bloomFrame, 0)

        for (i in 0 until 2) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bloomTexture[i])
            GLES30.glTexParameteri(
                GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE
            )
            GLES30.glTexParameteri(
                GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE
            )
            GLES30.glTexParameteri(
                GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR
            )
            GLES30.glTexParameteri(
                GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR
            )
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, bloomWidth, bloomHeight, 0,
                GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
            )
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bloomFrame[i])
            GLES30.glFramebufferTexture2D(
                GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
                GLES30.GL_TEXTURE_2D, bloomTexture[i], 0
            )
            val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
            if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
                Log.e(TAG, "bloom target incomplete: $status")
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
                releaseBloomTargets()
                return
            }
        }

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        bloomReady = true
    }

    private fun releaseBloomTargets() {
        if (bloomFrame[0] != 0 || bloomFrame[1] != 0) {
            GLES30.glDeleteFramebuffers(2, bloomFrame, 0)
            bloomFrame[0] = 0
            bloomFrame[1] = 0
        }
        if (bloomTexture[0] != 0 || bloomTexture[1] != 0) {
            GLES30.glDeleteTextures(2, bloomTexture, 0)
            bloomTexture[0] = 0
            bloomTexture[1] = 0
        }
        bloomReady = false
    }

    private fun uploadFloats(buffer: Int, data: FloatArray) {
        val fb: FloatBuffer = ByteBuffer
            .allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        fb.put(data)
        fb.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, buffer)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, fb, GLES30.GL_STATIC_DRAW)
    }

    private fun uploadIndices(buffer: Int, data: ShortArray) {
        val sb: ShortBuffer = ByteBuffer
            .allocateDirect(data.size * 2)
            .order(ByteOrder.nativeOrder())
            .asShortBuffer()
        sb.put(data)
        sb.position(0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, buffer)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, data.size * 2, sb, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    // -------------------------------------------------------------- helpers

    private fun toVec(color: Int): FloatArray = floatArrayOf(
        Color.red(color) / 255f,
        Color.green(color) / 255f,
        Color.blue(color) / 255f
    )

    private fun buildProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compile(GLES30.GL_VERTEX_SHADER, vertexSrc)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, fragmentSrc)
        if (vs == 0 || fs == 0) return 0
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vs)
        GLES30.glAttachShader(program, fs)
        GLES30.glLinkProgram(program)
        val status = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "link failed: " + GLES30.glGetProgramInfoLog(program))
            GLES30.glDeleteProgram(program)
            return 0
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        return program
    }

    private fun compile(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "compile failed: " + GLES30.glGetShaderInfoLog(shader))
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }
}
