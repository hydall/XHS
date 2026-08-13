package com.xhl.xmb.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.util.LruCache
import androidx.core.content.res.ResourcesCompat
import kotlin.math.abs
import kotlin.math.min

/**
 * Rasterises [Glyphs] once per key and keeps the result around.
 *
 * A glyph is not painted as flat white: it is a piece of glass in the colour of
 * the wave behind it, cut by [Glass] out of the white silhouette [shapeOf]
 * draws. Keys that have an original PS3 icon (see [Glyphs.ORIGINAL]) are drawn
 * from the bundled vector drawables instead of the hand drawn geometry; the
 * glass is made out of them the same way.
 *
 * [tint] is the colour the wave is showing (see `XmbTheme.ribbonColor`), so the
 * cache belongs to a theme as much as to a size: both are what the bitmaps were
 * baked with, and a change in either means a new cache.
 */
class GlyphCache(
    private val context: Context,
    val renderSize: Int,
    val tint: Int = Color.WHITE
) {

    companion object {

        /**
         * The height every glyph is fitted to, as a fraction of the field.
         *
         * The icons of the sheet are drawn to their own proportions inside a
         * common square: the toolbox and the screen are flat and fill about
         * three fifths of it, the magnifier and the note fill nearly all of
         * it. Centred in equal boxes they line up on nothing the eye can see —
         * no two of them share a top or a foot — and the flat ones read as the
         * small ones of the set. Each is therefore fitted to one height here,
         * so the bar is a row of icons of one size.
         *
         * The height is the one the flat icons of the sheet came out at before
         * any of this: evening the set up is what was wanted, not a bigger set,
         * so the ones that were already right are what the rest are levelled to.
         */
        private const val FIT_HEIGHT = 0.78f

        /**
         * ...and the width it may not pass, for the same fraction of the field.
         * A flat wide icon would otherwise be stretched across the gap to its
         * neighbour to reach the height, so width is what stops it and it
         * simply comes out as tall as it can be at its own proportions.
         */
        private const val FIT_WIDTH = 0.9f

        /** Alpha from which a pixel counts as part of the glyph. */
        private const val SHAPE_ALPHA = 128

        /** Below this the fit would not be seen, so the first drawing stands. */
        private const val FIT_EPSILON = 0.01f
    }

    /** Extra room around the glyph so the halo is not clipped. */
    private val pad: Float = renderSize * Glass.PAD_FRACTION

    /** Side of the produced bitmap, in pixels. */
    val bitmapSize: Int = (renderSize + pad * 2f).toInt()

    /** Ratio between the bitmap and the nominal icon size. */
    val overscan: Float = bitmapSize / renderSize.toFloat()

    private val cache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun get(key: String): Bitmap {
        cache.get(key)?.let { return it }
        val bmp = render(key)
        cache.put(key, bmp)
        return bmp
    }

    fun clear() = cache.evictAll()

    private fun render(key: String): Bitmap {
        val shape = shapeOf(key)
        val out = Glass.render(shape, tint, renderSize, pad)
        shape.recycle()
        return out
    }

    /**
     * The glyph in flat white: the outline everything else is made out of,
     * fitted to the common field (see [FIT_HEIGHT]).
     *
     * The fit is measured off a first drawing and then applied to a second one
     * rather than to the pixels of the first: the glyphs are vectors either
     * way, so the one that is kept is drawn at the size it ends up at and stays
     * as sharp as an unfitted glyph was.
     */
    private fun shapeOf(key: String): Bitmap {
        val probe = paint(key, 1f, 0f, 0f)
        val box = alphaBounds(probe) ?: return probe

        val k = min(
            FIT_HEIGHT * renderSize / box.height(),
            FIT_WIDTH * renderSize / box.width()
        )
        val middle = bitmapSize / 2f
        val dx = middle - box.exactCenterX()
        val dy = middle - box.exactCenterY()
        if (abs(k - 1f) < FIT_EPSILON && abs(dx) < 0.5f && abs(dy) < 0.5f) return probe

        probe.recycle()
        return paint(key, k, dx, dy)
    }

    /**
     * Draws the glyph white, moved by [dx] / [dy] — what puts the middle of
     * what is drawn in the middle of the field — and then blown up by [k]
     * about that middle.
     */
    private fun paint(key: String, k: Float, dx: Float, dy: Float): Bitmap {
        val shape = Bitmap.createBitmap(bitmapSize, bitmapSize, Bitmap.Config.ARGB_8888)
        val sc = Canvas(shape)
        val middle = bitmapSize / 2f
        sc.scale(k, k, middle, middle)
        sc.translate(dx, dy)
        sc.translate(pad, pad)

        val res = Glyphs.originalRes(key)
        if (res != 0) {
            val d = try {
                ResourcesCompat.getDrawable(context.resources, res, null)
            } catch (t: Throwable) {
                null
            }
            if (d != null) {
                // No room is left around it here: what the icon is worth on the
                // bar is settled by the fit, off what it really draws, and not
                // by the box the sheet authored it in.
                d.setBounds(0, 0, renderSize, renderSize)
                d.mutate().setTint(Color.WHITE)
                d.draw(sc)
                d.clearColorFilter()
            }
        } else {
            Glyphs.render(sc, key, renderSize.toFloat(), Color.WHITE)
        }
        return shape
    }

    /** The smallest box holding everything of [bmp] solid enough to count. */
    private fun alphaBounds(bmp: Bitmap): Rect? {
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        var left = w
        var top = h
        var right = -1
        var bottom = -1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                if ((pixels[row + x] ushr 24) < SHAPE_ALPHA) continue
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        if (right < left || bottom < top) return null
        return Rect(left, top, right + 1, bottom + 1)
    }
}
