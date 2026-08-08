package com.xhl.xmb.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.LruCache
import androidx.core.content.res.ResourcesCompat

/**
 * Rasterises [Glyphs] once per key and keeps the result around.
 *
 * Each glyph is baked together with the soft XMB halo: a blurred copy of its own
 * alpha channel, drawn twice underneath the crisp shape. The blur needs a
 * software canvas, which is exactly what rendering into a Bitmap gives us.
 *
 * Keys that have an original PS3 icon (see [Glyphs.ORIGINAL]) are drawn from the
 * bundled vector drawables instead of the hand drawn geometry; the halo is
 * applied to them the same way.
 */
class GlyphCache(private val context: Context, private val renderSize: Int) {

    /** Extra room around the glyph so the halo is not clipped. */
    private val pad: Float = renderSize * 0.22f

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

        val out = Bitmap.createBitmap(bitmapSize, bitmapSize, Bitmap.Config.ARGB_8888)
        val oc = Canvas(out)

        val blur = Paint()
        blur.maskFilter = BlurMaskFilter(renderSize * 0.10f, BlurMaskFilter.Blur.NORMAL)
        val offset = IntArray(2)
        val halo = shape.extractAlpha(blur, offset)

        val haloPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        haloPaint.color = Color.WHITE
        haloPaint.alpha = 70
        oc.drawBitmap(halo, offset[0].toFloat(), offset[1].toFloat(), haloPaint)
        oc.drawBitmap(halo, offset[0].toFloat(), offset[1].toFloat(), haloPaint)
        halo.recycle()

        oc.drawBitmap(shape, 0f, 0f, null)
        shape.recycle()
        return out
    }
}
