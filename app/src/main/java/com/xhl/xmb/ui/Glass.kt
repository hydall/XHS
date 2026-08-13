package com.xhl.xmb.ui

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

/**
 * The XMB pane: a white silhouette turned into a piece of glass in the colour
 * of the wave behind it.
 *
 * The shape is filled with a vertical ramp of the tint that is see-through
 * enough for the background to carry on through it, lit along its top edge and
 * caught again along the bottom one, so what reads as the icon is the light in
 * the glass rather than a solid fill. Under all of it sits the soft XMB halo, a
 * blurred copy of the silhouette's own alpha drawn twice, which is what keeps
 * the shape legible over a busy wallpaper.
 *
 * Nothing here knows what the silhouette is of: the built in glyphs come out of
 * [Glyphs] and the themed application icons out of the monochrome layer Android
 * hands over, and both are the same white shape by the time they arrive. The
 * blur and the cut outs need a software canvas, which is what rendering into a
 * Bitmap gives us.
 */
object Glass {

    /** Room left around the shape, as a fraction of it, so the halo is not clipped. */
    const val PAD_FRACTION = 0.22f

    /** Opacity of the glass at its lit edge, in the middle, and at its foot. */
    private const val ALPHA_TOP = 204
    private const val ALPHA_MIDDLE = 166
    private const val ALPHA_BOTTOM = 134

    /**
     * How far each part of the glass is moved off the tint: towards white
     * where the light lands, towards black at the foot, and nearly all the
     * way to white along the lit edge.
     */
    private const val LIFT_TOP = 0.5f
    private const val LIFT_BOTTOM = -0.28f
    private const val LIFT_RIM = 0.78f

    /** The lit edge, and the dimmer one the light leaves on the way out. */
    private const val ALPHA_RIM_TOP = 200
    private const val ALPHA_RIM_BOTTOM = 84

    /**
     * The pane the silhouette makes.
     *
     * @param shape the white silhouette, already padded: it sits [pad] from the
     *   top left of its own bitmap and is [renderSize] across
     * @param tint the colour the wave is showing, see `XmbTheme.ribbonColor`
     * @param renderSize the nominal size of the shape inside that bitmap
     * @param pad how far into the bitmap the shape starts
     */
    fun render(shape: Bitmap, tint: Int, renderSize: Int, pad: Float): Bitmap {
        val out = Bitmap.createBitmap(shape.width, shape.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // Thickness of the lit edge; never thinner than a pixel. It has to stay
        // well under the stroke the thinnest glyphs are drawn with, or the edge
        // would be the whole of them and nothing would be left to see through.
        val rim = (renderSize * 0.03f).coerceAtLeast(1f)

        drawHalo(canvas, shape, tint, renderSize)
        drawGlass(canvas, shape, tint, renderSize, pad)
        drawRim(canvas, shape, tint, rim, ALPHA_RIM_TOP)
        drawRim(canvas, shape, tint, -rim, ALPHA_RIM_BOTTOM)
        return out
    }

    /**
     * The halo, in the colour of the wave: light that made it through the glass
     * and spread out around it. It is what the icon is read against, so it is
     * drawn first and left opaque enough to hold the shape over a wallpaper.
     */
    private fun drawHalo(canvas: Canvas, shape: Bitmap, tint: Int, renderSize: Int) {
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
     * shape's own alpha — antialiased edges and punched holes alike — that
     * decides where there is any glass at all.
     */
    private fun drawGlass(
        canvas: Canvas,
        shape: Bitmap,
        tint: Int,
        renderSize: Int,
        pad: Float
    ) {
        val body = Bitmap.createBitmap(shape.width, shape.height, Bitmap.Config.ARGB_8888)
        val bc = Canvas(body)
        bc.drawBitmap(shape, 0f, 0f, null)

        val fill = Paint(Paint.FILTER_BITMAP_FLAG)
        fill.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        fill.shader = LinearGradient(
            0f, pad, 0f, pad + renderSize,
            intArrayOf(
                shade(tint, LIFT_TOP, ALPHA_TOP),
                shade(tint, 0f, ALPHA_MIDDLE),
                shade(tint, LIFT_BOTTOM, ALPHA_BOTTOM)
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        bc.drawRect(0f, 0f, shape.width.toFloat(), shape.height.toFloat(), fill)

        canvas.drawBitmap(body, 0f, 0f, null)
        body.recycle()
    }

    /**
     * One edge of the pane, the thing that makes glass look like glass: the
     * shape with a copy of itself shifted by [dy] taken back out of it, which
     * leaves a sliver along whichever side the copy moved away from. A positive
     * [dy] lights the top edge, a negative one the bottom.
     */
    private fun drawRim(canvas: Canvas, shape: Bitmap, tint: Int, dy: Float, alpha: Int) {
        val edge = Bitmap.createBitmap(shape.width, shape.height, Bitmap.Config.ARGB_8888)
        val ec = Canvas(edge)
        ec.drawBitmap(shape, 0f, 0f, null)

        val cut = Paint(Paint.FILTER_BITMAP_FLAG)
        cut.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        ec.drawBitmap(shape, 0f, dy, cut)

        // The sliver comes out of a white shape, so its colour is put on with a
        // filter that keeps the alpha the cut left behind; a paint colour would
        // be ignored on an ARGB bitmap.
        val light = Paint(Paint.FILTER_BITMAP_FLAG)
        light.colorFilter =
            PorterDuffColorFilter(shade(tint, LIFT_RIM, alpha), PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(edge, 0f, 0f, light)
        edge.recycle()
    }

    /**
     * The tint at [alpha], moved [lift] of the way towards white when that is
     * positive and towards black when it is negative.
     */
    private fun shade(tint: Int, lift: Float, alpha: Int): Int = Color.argb(
        alpha,
        channel(Color.red(tint), lift),
        channel(Color.green(tint), lift),
        channel(Color.blue(tint), lift)
    )

    private fun channel(value: Int, lift: Float): Int =
        if (lift >= 0f) (value + (255f - value) * lift).toInt().coerceIn(0, 255)
        else (value * (1f + lift)).toInt().coerceIn(0, 255)
}
