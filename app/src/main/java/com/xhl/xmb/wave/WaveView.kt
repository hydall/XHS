package com.xhl.xmb.wave

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.opengl.GLSurfaceView
import com.xhl.xmb.theme.XmbTheme

/**
 * The animated background. Sits below the menu inside the same window, so the
 * XMB itself is drawn by an ordinary View on top of it, and above the Android
 * wallpaper, which the system draws below the window: with [setOverWallpaper]
 * the wave keeps its ribbons and gives up its gradient, and the wallpaper is
 * what shows between them.
 */
class WaveView(context: Context) : GLSurfaceView(context) {

    private val waveRenderer = WaveRenderer()

    init {
        // ES 3.0: the wave needs vertex texture fetch, filterable float textures
        // and screen space derivatives, none of which ES 2.0 guarantees
        setEGLContextClientVersion(3)
        // An alpha channel, and no depth buffer the wave never reads. The
        // config cannot be swapped once the renderer is set, so it is asked for
        // whichever background it is: with the wave on its own the frame is
        // cleared to opaque black and this comes to the same thing, and over
        // the wallpaper the frame is cleared to nothing and the surface, which
        // sits between the wallpaper and the window, lets it through.
        setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        holder.setFormat(PixelFormat.TRANSLUCENT)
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
            theme.ribbonColor(night, false),
            theme.ribbonColor(night, true)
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

    /**
     * Whether the wave is drawn over the Android wallpaper rather than over its
     * own gradient. [dim] is the black laid under it, 0 to 1, which over the
     * wallpaper is drawn here rather than by the window: the window is above
     * this surface, and a scrim drawn up there would dim the wave along with
     * the wallpaper.
     */
    fun setOverWallpaper(over: Boolean, dim: Float) {
        waveRenderer.wallpaperDim = dim
        waveRenderer.overWallpaper = over
    }

    /**
     * The wallpaper, blurred, to be drawn under the ribbons instead of the one
     * the system draws below the window; null leaves the system's own showing
     * through. Blurring belongs down here for the same reason the dimming does:
     * the window lies above this surface, and blurring up there would blur the
     * wave along with the wallpaper it lies on.
     */
    fun setWallpaperBackdrop(bitmap: Bitmap?) {
        waveRenderer.setBackdrop(bitmap)
    }
}
