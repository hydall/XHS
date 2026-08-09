package com.xhl.xmb.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.annotation.RequiresApi
import java.util.Collections
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Rasterises application icons off the main thread, in the presentation that
 * was picked in Settings > Application Icon Style.
 *
 * The chosen shape is baked into the bitmap instead of being clipped out of a
 * square while drawing: the wide style really paints the Android TV banner of
 * the application, and the round / rounded styles cut the adaptive icon layers
 * themselves rather than re-masking whatever outline the system already
 * applied. Nothing is ever squeezed into a different aspect ratio.
 *
 * [get] never blocks: the first call schedules the load and returns null, the
 * view paints a placeholder and is invalidated once the bitmap is ready.
 */
class IconCache(
    private val sizePx: Int,
    private val mode: Int,
    private val onLoaded: () -> Unit
) {

    companion object {
        const val MODE_WIDE = 0
        const val MODE_ROUND = 1
        const val MODE_SQUARE = 2
        const val MODE_ROUNDED = 3

        /** Android TV banners are authored at 320x180. */
        private const val WIDE_ASPECT = 16f / 9f

        /** Width of an icon of the given style, relative to its height. */
        fun aspect(mode: Int): Float = if (mode == MODE_WIDE) WIDE_ASPECT else 1f
    }

    /** Nominal height of a rasterised icon; the width follows the style. */
    private val targetHeight = max(1, sizePx)
    private val targetWidth = max(1, (sizePx * aspect(mode)).roundToInt())

    private val main = Handler(Looper.getMainLooper())
    private val exec: ExecutorService = Executors.newFixedThreadPool(2)
    private val pending = Collections.synchronizedSet(HashSet<String>())

    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /**
     * @param icon the launcher icon of the application
     * @param banner its `android:banner`, only consulted by the wide style
     */
    fun get(key: String, icon: () -> Drawable?, banner: (() -> Drawable?)? = null): Bitmap? {
        cache.get(key)?.let { return it }
        if (!pending.add(key)) return null
        try {
            exec.execute {
                val bmp = try {
                    // A banner replaces the icon outright, so it is asked for first.
                    val art = if (mode == MODE_WIDE) loadOrNull(banner) else null
                    rasterise(if (art == null) loadOrNull(icon) else null, art)
                } catch (t: Throwable) {
                    null
                }
                main.post {
                    pending.remove(key)
                    if (bmp != null) {
                        cache.put(key, bmp)
                        onLoaded()
                    }
                }
            }
        } catch (t: Throwable) {
            pending.remove(key)
        }
        return null
    }

    fun clear() {
        cache.evictAll()
        pending.clear()
    }

    fun shutdown() {
        exec.shutdownNow()
    }

    private fun loadOrNull(loader: (() -> Drawable?)?): Drawable? = try {
        loader?.invoke()
    } catch (t: Throwable) {
        null
    }

    // ----------------------------------------------------------- rasterising

    private fun rasterise(icon: Drawable?, banner: Drawable?): Bitmap? {
        if (mode == MODE_WIDE) return rasteriseWide(icon, banner)
        val drawable = icon ?: return null
        val bmp = Bitmap.createBitmap(targetHeight, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawIcon(canvas, drawable, targetHeight)
        maskPath(targetHeight)?.let { applyMask(canvas, it, targetHeight, targetHeight) }
        return bmp
    }

    /**
     * The wide style is a 16:9 field. A banner fills it at its own proportions;
     * an application without one keeps its square icon, centred, rather than
     * being stretched across the field.
     */
    private fun rasteriseWide(icon: Drawable?, banner: Drawable?): Bitmap? {
        val art = banner ?: icon ?: return null
        val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        if (banner != null) {
            drawContained(canvas, art, targetWidth, targetHeight)
        } else {
            val left = (targetWidth - targetHeight) / 2f
            canvas.save()
            canvas.translate(left, 0f)
            drawIcon(canvas, art, targetHeight)
            canvas.restore()
        }
        return bmp
    }

    /** Draws [drawable] into a square of [side] pixels at the canvas origin. */
    private fun drawIcon(canvas: Canvas, drawable: Drawable, side: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && drawable is AdaptiveIconDrawable) {
            drawAdaptiveLayers(canvas, drawable, side)
            return
        }
        // A legacy icon carries its own outline, so it is only ever fitted.
        drawContained(canvas, drawable, side, side)
    }

    /**
     * Paints the two layers of an adaptive icon without the platform mask, so
     * that the style chosen here is the only outline the icon gets.
     *
     * The layers are authored 1.5x larger than the viewport they are seen
     * through: the outer quarter on every edge is the bleed a launcher mask is
     * free to crop away.
     */
    @RequiresApi(Build.VERSION_CODES.O)
    private fun drawAdaptiveLayers(canvas: Canvas, drawable: AdaptiveIconDrawable, side: Int) {
        val bleed = (side * AdaptiveIconDrawable.getExtraInsetFraction()).roundToInt()
        val bounds = Rect(-bleed, -bleed, side + bleed, side + bleed)
        val background = drawable.background
        val foreground = drawable.foreground
        if (background == null && foreground == null) {
            drawable.setBounds(0, 0, side, side)
            drawable.draw(canvas)
            return
        }
        background?.let {
            it.bounds = bounds
            it.draw(canvas)
        }
        foreground?.let {
            it.bounds = bounds
            it.draw(canvas)
        }
    }

    /** Fits [drawable] inside the box at its own proportions, centred. */
    private fun drawContained(canvas: Canvas, drawable: Drawable, boxW: Int, boxH: Int) {
        val iw = drawable.intrinsicWidth
        val ih = drawable.intrinsicHeight
        var w = boxW
        var h = boxH
        if (iw > 0 && ih > 0) {
            val k = min(boxW / iw.toFloat(), boxH / ih.toFloat())
            w = max(1, (iw * k).roundToInt())
            h = max(1, (ih * k).roundToInt())
        }
        val left = (boxW - w) / 2
        val top = (boxH - h) / 2
        drawable.setBounds(left, top, left + w, top + h)
        drawable.draw(canvas)
    }

    /** Outline of the chosen style, or null when the icon is left untouched. */
    private fun maskPath(side: Int): Path? {
        val rect = RectF(0f, 0f, side.toFloat(), side.toFloat())
        val path = Path()
        when (mode) {
            MODE_ROUND -> path.addOval(rect, Path.Direction.CW)
            MODE_ROUNDED -> path.addRoundRect(rect, side * 0.22f, side * 0.22f, Path.Direction.CW)
            else -> return null
        }
        return path
    }

    /**
     * Keeps only what falls inside [path]. Drawn through a separate mask bitmap
     * because a software canvas clips along whole pixels, which would leave the
     * outline visibly stepped.
     */
    private fun applyMask(canvas: Canvas, path: Path, w: Int, h: Int) {
        val mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val shape = Paint(Paint.ANTI_ALIAS_FLAG)
        shape.color = Color.BLACK
        Canvas(mask).drawPath(path, shape)
        val cut = Paint(Paint.FILTER_BITMAP_FLAG)
        cut.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        canvas.drawBitmap(mask, 0f, 0f, cut)
        mask.recycle()
    }
}
