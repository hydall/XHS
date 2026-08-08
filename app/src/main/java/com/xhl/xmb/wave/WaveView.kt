package com.xhl.xmb.wave

import android.content.Context
import android.opengl.GLSurfaceView
import com.xhl.xmb.theme.XmbTheme

/**
 * The animated background. Sits below the menu inside the same window, so the
 * XMB itself is drawn by an ordinary View on top of it.
 */
class WaveView(context: Context) : GLSurfaceView(context) {

    private val waveRenderer = WaveRenderer()

    init {
        // ES 3.0: the wave needs vertex texture fetch, filterable float textures
        // and screen space derivatives, none of which ES 2.0 guarantees
        setEGLContextClientVersion(3)
        setRenderer(waveRenderer)
        renderMode = RENDERMODE_CONTINUOUSLY
        preserveEGLContextOnPause = true
        isFocusable = false
        isClickable = false
    }

    fun applyTheme(theme: XmbTheme, night: Boolean) {
        waveRenderer.setGradient(
            theme.start(night),
            theme.end(night),
            theme.angle(night),
            theme.accent(night)
        )
    }

    fun setWaveSpeed(factor: Float) {
        waveRenderer.speed = factor
    }

    fun setWaveIntensity(factor: Float) {
        waveRenderer.intensity = factor
    }

    fun setParticlesEnabled(enabled: Boolean) {
        waveRenderer.particles = enabled
    }
}
