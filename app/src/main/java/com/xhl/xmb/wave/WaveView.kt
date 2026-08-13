package com.xhl.xmb.wave

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.opengl.GLSurfaceView
import android.util.Log
import com.xhl.xmb.theme.XmbTheme
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay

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
        // An alpha channel, no depth buffer the wave never reads, and as much
        // multisampling as the device will give. The config cannot be swapped
        // once the renderer is set, so it is asked for whichever background it
        // is: with the wave on its own the frame is cleared to opaque black and
        // the alpha comes to the same thing, and over the wallpaper the frame is
        // cleared to nothing and the surface, which sits between the wallpaper
        // and the window, lets it through.
        setEGLConfigChooser(MultisampleConfigChooser())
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
        waveRenderer.setPspSheets(
            theme.pspSheetColor(night, false),
            theme.pspSheetColor(night, true)
        )
    }

    /**
     * Draws the handheld's background — the gradient with the two sheets over
     * it — instead of the console's wave. Both are this one surface, so the
     * background is swapped by which pass runs and not by swapping the view.
     */
    fun setPspBackground(psp: Boolean) {
        waveRenderer.psp = psp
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
     * own gradient. [dim] is how far the wallpaper is taken down, 0 to 1, and
     * it is only ever used on the blurred copy drawn here: the wallpaper the
     * system draws is dimmed by the window manager, behind the window and so
     * below this surface too, but a copy drawn here covers that dimming and
     * has to carry it itself.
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

    /**
     * Picks the frame buffer the wave is drawn into, multisampled where the
     * device can do it.
     *
     * The ribbons are geometry, not a picture of geometry: the grid rows pile up
     * on top of each other until each row of cells is a sliver a pixel or two
     * high, and the edges of those slivers are what the eye reads as a ribbon.
     * Drawn one sample to a pixel those edges step, and no amount of shading
     * fixes an edge the rasteriser has already decided is either in or out — the
     * hardware has to take several samples of it and hand back the average.
     *
     * Four samples are asked for first, then two, then none at all: a config
     * that is not there is not worth failing over, and on a tiled GPU the
     * resolve happens in tile memory, so four costs far less than it sounds.
     */
    private class MultisampleConfigChooser : GLSurfaceView.EGLConfigChooser {

        override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
            for (samples in intArrayOf(4, 2, 0)) {
                val config = choose(egl, display, samples)
                if (config != null) {
                    if (samples > 0) Log.i(TAG, "wave: ${samples}x multisampling")
                    return config
                }
            }
            throw IllegalArgumentException("no RGBA8888 EGL config")
        }

        private fun choose(egl: EGL10, display: EGLDisplay, samples: Int): EGLConfig? {
            val spec = specification(samples)
            val count = IntArray(1)
            if (!egl.eglChooseConfig(display, spec, null, 0, count) || count[0] <= 0) return null
            val configs = arrayOfNulls<EGLConfig>(count[0])
            if (!egl.eglChooseConfig(display, spec, configs, count[0], count)) return null
            // eglChooseConfig answers with everything that is at least what was
            // asked for, best first. The colour has to be exactly eight bits a
            // channel — a ten bit config would not be the translucent surface
            // the window is composited with — and the samples at least as many
            // as this round is after, so a fallback is a real fallback.
            return configs.filterNotNull().firstOrNull { config ->
                attribute(egl, display, config, EGL10.EGL_RED_SIZE) == 8 &&
                    attribute(egl, display, config, EGL10.EGL_GREEN_SIZE) == 8 &&
                    attribute(egl, display, config, EGL10.EGL_BLUE_SIZE) == 8 &&
                    attribute(egl, display, config, EGL10.EGL_ALPHA_SIZE) == 8 &&
                    attribute(egl, display, config, EGL10.EGL_SAMPLES) >= samples
            }
        }

        private fun specification(samples: Int): IntArray {
            val base = intArrayOf(
                EGL10.EGL_RED_SIZE, 8,
                EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_ALPHA_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, 0,
                EGL10.EGL_STENCIL_SIZE, 0,
                // The context is ES 3.0, so the config has to be able to carry one.
                EGL10.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT
            )
            val tail = if (samples > 0) {
                intArrayOf(EGL10.EGL_SAMPLE_BUFFERS, 1, EGL10.EGL_SAMPLES, samples, EGL10.EGL_NONE)
            } else {
                intArrayOf(EGL10.EGL_NONE)
            }
            return base + tail
        }

        private fun attribute(
            egl: EGL10,
            display: EGLDisplay,
            config: EGLConfig,
            what: Int
        ): Int {
            val value = IntArray(1)
            return if (egl.eglGetConfigAttrib(display, config, what, value)) value[0] else 0
        }

        private companion object {
            const val TAG = "XmbWave"

            /** `EGL_OPENGL_ES3_BIT_KHR`, which [EGL10] is too old to name. */
            const val EGL_OPENGL_ES3_BIT = 0x0040
        }
    }
}
