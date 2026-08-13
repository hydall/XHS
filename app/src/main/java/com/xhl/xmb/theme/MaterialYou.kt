package com.xhl.xmb.theme

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Color
import android.os.Build

/**
 * The colour Android itself took from the wallpaper — the one Material You
 * paints the system with.
 *
 * Android 12 and up keep that palette in the platform's own resources, so it is
 * read from there and is always the one the rest of the phone is using. Between
 * 8.1 and 11 there is no palette, but there is the colour the wallpaper reports
 * about itself, which is what the palette is derived from anyway; older than
 * that the system has nothing to give and the setting is not offered at all.
 */
object MaterialYou {

    /**
     * The colour the wallpaper is asked for below Android 12, remembered.
     * Answering costs a round trip to the wallpaper service, and the swatch of
     * the row is repainted every frame, so it is asked once and re-asked when
     * the wallpaper says it has changed — see [invalidate].
     */
    @Volatile
    private var wallpaperColor: Int? = null

    @Volatile
    private var wallpaperColorKnown = false

    /** The wallpaper colour, or null on a system that has none to give. */
    fun color(context: Context): Int? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) systemAccent(context)
        else wallpaperPrimary(context)

    /** The wallpaper has changed: whatever was remembered of it is no longer it. */
    fun invalidate() {
        wallpaperColorKnown = false
        wallpaperColor = null
    }

    /**
     * Tone 500 of the first accent, which is the wallpaper's own colour before
     * the palette lightens or darkens it for the surfaces it paints — the hue
     * and the saturation are the ones we want, the lightness is not.
     */
    private fun systemAccent(context: Context): Int? = try {
        vivid(context.getColor(android.R.color.system_accent1_500))
    } catch (t: Throwable) {
        null
    }

    private fun wallpaperPrimary(context: Context): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return null
        if (wallpaperColorKnown) return wallpaperColor
        val color = try {
            WallpaperManager.getInstance(context)
                .getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                ?.primaryColor
                ?.toArgb()
                ?.let { vivid(it) }
        } catch (t: Throwable) {
            null
        }
        wallpaperColor = color
        wallpaperColorKnown = true
        return color
    }

    /**
     * The colour as the wave wants it. An XMB gradient is mixed out of a colour
     * at its brightest — the picker starts on one — and takes itself down from
     * there; a tone meant to be painted onto a surface starts halfway down
     * already, and the wave built out of it would come out muddy. Only the
     * lightness is lifted: a wallpaper with no colour in it stays colourless,
     * which is what Material You does with one too.
     */
    private fun vivid(color: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[2] = hsv[2].coerceAtLeast(0.9f)
        return Color.HSVToColor(hsv)
    }
}
