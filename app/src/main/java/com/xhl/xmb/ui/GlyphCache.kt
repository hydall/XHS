package com.xhl.xmb.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.util.LruCache
import androidx.core.content.res.ResourcesCompat
import kotlin.math.max

/**
 * Rasterises [Glyphs] once per key and keeps the result around.
 *
 * A glyph is not painted as flat white: it is a piece of glass in the colour of
 * the wave behind it. The shape is filled with a vertical ramp of [tint] that
 * is see-through enough for the background to carry on through the icon, lit
 * along its top edge and caught again along the bottom one, so what reads as
 * the icon is the light in the glass rather than a solid fill. Under all of it
 * sits the soft XMB halo, a blurred copy of the glyph's own alpha channel drawn
 * twice, which is what keeps the shape legible over a busy wallpaper.
 *
 * The blur and the cut outs both need a software canvas, which is exactly what
 * rendering into a Bitmap gives us.
 *
 * Keys that have an original PS3 icon (see [Glyphs.ORIGINAL]) are drawn from the
 * bundled vector drawables instead of the hand drawn geometry; the glass is made
 * out of them the same way.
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

    private companion object {
        /** Opacity of the glass at its lit edge, in the middle, and at its foot. */
        const val ALPHA_TOP = 204
        const val ALPHA_MIDDLE = 166
        const val ALPHA_BOTTOM = 134

        /**
         * How far each part of the glass is moved off the tint: towards white
         * where the light lands, towards black at the foot, and nearly all the
         * way to white along the lit edge.
         */
        const val LIFT_TOP = 0.5f
        const val LIFT_BOTTOM = -0.28f
        const val LIFT_RIM = 0.78f

        /** The lit edge, and the dimmer one the light leaves on the way out. */
        const val ALPHA_RIM_TOP = 200
        const val ALPHA_RIM_BOTTOM = 84
    }

    /** Extra room around the glyph so the halo is not clipped. */
    private val pad: Float = renderSize * 0.22f

    /** Side of the produced bitmap, in pixels. */
    val bitmapSize: Int = (renderSize + pad * 2f).toInt()

    /** Ratio between the bitmap and the nominal icon size. */
    val overscan: Float = bitmapSize / renderSize.toFloat()

    /**
     * Thickness of the lit edge; never thinner than a pixel. It has to stay
     * well under the stroke the thinnest glyphs are drawn with, or the edge
     * would be the whole of them and nothing would be left to see through.
     */
    private val rim: Float = max(1f, renderSize * 0.03f)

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

        val out = Bitmap.createBitmap(bitmapSize, bitmapSize, Bitmap.Config.ARGB_8888)
        val oc = Canvas(out)

        drawHalo(oc, shape)
        drawGlass(oc, shape)
        drawRim(oc, shape, rim, ALPHA_RIM_TOP)
        drawRim(oc, shape, -rim, ALPHA_RIM_BOTTOM)

        shape.recycle()
        return out
    }

    /** The glyph in flat white: the outline everything else is made out of. */
    private fun shapeOf(key: String): Bitmap {
        val shape = Bitmap.createBitmap(bitmapSize, bitmapSize, Bitmap.Config.ARGB_8888)
        val sc = Canvas(shape)
        sc.translate(pad, pad)

        val res = Glyphs.originalRes(key)
        if (res != 0) {
            val d = try {
                ResourcesCompat.getDrawable(context.resources, res, null)
            } catch (t: Throwable) {
                null
            }
            if (d != null) {
                val inset = renderSize * 0.06f
                d.setBounds(0, 0, renderSize, renderSize)
                d.mutate().setTint(Color.WHITE)
                sc.save()
                sc.translate(inset, inset)
                sc.scale(
                    (renderSize - inset * 2f) / renderSize,
                    (renderSize - inset * 2f) / renderSize
                )
                d.draw(sc)
                sc.restore()
                d.clearColorFilter()
            }
        } else {
            Glyphs.render(sc, key, renderSize.toFloat(), Color.WHITE)
        }
        return shape
    }

    /**
     * The halo, in the colour of the wave: light that made it through the glass
     * and spread out around it. It is what the icon is read against, so it is
     * drawn first and left opaque enough to hold the shape over a wallpaper.
     */
    private fun drawHalo(canvas: Canvas, shape: Bitmap) {
        val blur = Paint()
        blur.maskFilter = BlurMaskFilter(renderSize * 0.10f, BlurMaskFilter.Blur.NORMAL)
        val offset = IntArray(2)
        val halo = shape.extractAlpha(blur, offset)

        val haloPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        haloPaint.color = tint
        haloPaint.alpha = 70
        canvas.drawBitmap(halo, offset[0].toFloat(), offset[1].toFloat(), haloPaint)
        canvas.drawBitmap(halo, offset[0].toFloat(), offset[1].toFloat(), haloPaint)
        halo.recycle()
    }

    /**
     * The body of the glass: the shape filled with a see-through ramp of the
     * wave's colour, brightest where the light comes in at the top and thinnest
     * at the foot. The ramp is laid over the shape with SRC_IN, so it is the
     * glyph's own alpha — antialiased edges and punched holes alike — that
     * decides where there is any glass at all.
     */
    private fun drawGlass(canvas: Canvas, shape: Bitmap) {
        val body = Bitmap.createBitmap(bitmapSize, bitmapSize, Bitmap.Config.ARGB_8888)
        val bc = Canvas(body)
        bc.drawBitmap(shape, 0f, 0f, null)

        val fill = Paint(Paint.FILTER_BITMAP_FLAG)
        fill.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        fill.shader = LinearGradient(
            0f, pad, 0f, pad + renderSize,
            intArrayOf(
                shade(LIFT_TOP, ALPHA_TOP),
                shade(0f, ALPHA_MIDDLE),
                shade(LIFT_BOTTOM, ALPHA_BOTTOM)
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        bc.drawRect(0f, 0f, bitmapSize.toFloat(), bitmapSize.toFloat(), fill)

        canvas.drawBitmap(body, 0f, 0f, null)
        body.recycle()
    }

    /**
     * One edge of the pane, the thing that makes glass look like glass: the
     * shape with a copy of itself shifted by [dy] taken back out of it, which
     * leaves a sliver along whichever side the copy moved away from. A positive
     * [dy] lights the top edge, a negative one the bottom.
     */
    private fun drawRim(canvas: Canvas, shape: Bitmap, dy: Float, alpha: Int) {
        val edge = Bitmap.createBitmap(bitmapSize, bitmapSize, Bitmap.Config.ARGB_8888)
        val ec = Canvas(edge)
        ec.drawBitmap(shape, 0f, 0f, null)

        val cut = Paint(Paint.FILTER_BITMAP_FLAG)
        cut.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        ec.drawBitmap(shape, 0f, dy, cut)

        // The sliver comes out of a white shape, so its colour is put on with a
        // filter that keeps the alpha the cut left behind; a paint colour would
        // be ignored on an ARGB bitmap.
        val light = Paint(Paint.FILTER_BITMAP_FLAG)
        light.colorFilter = PorterDuffColorFilter(shade(LIFT_RIM, alpha), PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(edge, 0f, 0f, light)
        edge.recycle()
    }

    /**
     * The tint at [alpha], moved [lift] of the way towards white when that is
     * positive and towards black when it is negative.
     */
    private fun shade(lift: Float, alpha: Int): Int = Color.argb(
        alpha,
        channel(Color.red(tint), lift),
        channel(Color.green(tint), lift),
        channel(Color.blue(tint), lift)
    )

    private fun channel(value: Int, lift: Float): Int =
        if (lift >= 0f) (value + (255f - value) * lift).toInt().coerceIn(0, 255)
        else (value * (1f + lift)).toInt().coerceIn(0, 255)
}
