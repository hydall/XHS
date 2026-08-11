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
import android.os.SystemClock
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
 * view paints a placeholder and is invalidated once the bitmap is ready. An
 * icon that is only being loaded again — the application behind it was updated
 * — keeps the picture it was last drawn with until the new one is there, so an
 * update is a swap and never a blink back to the placeholder.
 */
class IconCache(
    val sizePx: Int,
    val mode: Int,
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

        /**
         * The key one icon is cached under: what the icon belongs to, and which
         * version of it this is.
         *
         * The two are kept apart, and the version is what moves: an application
         * that was updated asks for a key nothing was ever cached under, so its
         * artwork is read again rather than served from what the previous
         * version looked like — while the picture that version was drawn with
         * is still found under the same identity, and shown until the new one
         * has been rasterised.
         */
        fun key(identity: String, version: Int): String = identity + VERSION + version

        private const val VERSION = '#'

        private fun identityOf(key: String): String = key.substringBeforeLast(VERSION)

        private fun versionOf(key: String): Int =
            key.substringAfterLast(VERSION, "").toIntOrNull() ?: 0

        /** Left before an icon that would not load is asked for again. */
        private const val RETRY_MS = 500L

        /** The longest that wait grows to, however often the icon has failed. */
        private const val RETRY_MAX_MS = 30_000L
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
     * The newest key an icon was rasterised under, by identity. What an
     * application looked like before it was updated is found through this, and
     * drawn while the version it looks like now is being read.
     *
     * Only touched on the main thread: it is read while drawing and written
     * where a finished bitmap arrives.
     */
    private val newest = HashMap<String, String>()

    /** What is known about the icons that would not load, by key. */
    private val failures = HashMap<String, Failed>()

    /**
     * An icon that came back empty. It is tried again — a package being
     * replaced is unreadable for as long as that takes, and the icon of the
     * version that lands is what should be there afterwards — but with a wait
     * that grows every time, so an icon that will never load is not asked for
     * on every frame for the rest of the session.
     */
    private class Failed {
        var count = 0
        var retryAt = 0L
    }

    /**
     * @param key what to cache the icon under, see [IconCache.key]
     * @param icon the launcher icon of the application
     * @param banner its `android:banner`, only consulted by the wide style
     */
    fun get(key: String, icon: () -> Drawable?, banner: (() -> Drawable?)? = null): Bitmap? {
        cache.get(key)?.let { return it }
        schedule(key, icon, banner)
        // Nothing under this key yet. An application that was updated has one
        // under its previous version, and that is what it goes on being drawn
        // with until the new artwork is ready — a placeholder here would be a
        // blink on an icon the user is already looking at.
        val previous = newest[identityOf(key)] ?: return null
        if (previous == key) return null
        return cache.get(previous)
    }

    private fun schedule(key: String, icon: () -> Drawable?, banner: (() -> Drawable?)?) {
        val failed = failures[key]
        if (failed != null && SystemClock.uptimeMillis() < failed.retryAt) return
        if (!pending.add(key)) return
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
                        failures.remove(key)
                        remember(key)
                        onLoaded()
                    } else {
                        postpone(key)
                    }
                }
            }
        } catch (t: Throwable) {
            pending.remove(key)
        }
    }

    /**
     * Puts off the next attempt at an icon that came back empty, twice as long
     * every time. A package that changes in the meantime is asked for under a
     * new key, which carries none of this and is tried at once.
     */
    private fun postpone(key: String) {
        val failed = failures.getOrPut(key) { Failed() }
        val wait = RETRY_MS shl failed.count.coerceAtMost(6)
        failed.count++
        failed.retryAt = SystemClock.uptimeMillis() + wait.coerceAtMost(RETRY_MAX_MS)
    }

    /**
     * Notes [key] as what its icon is drawn from now. Two versions of the same
     * icon can be rasterised at once and finish in either order, so an older
     * one arriving late is not allowed to take the place of a newer one.
     */
    private fun remember(key: String) {
        val identity = identityOf(key)
        val known = newest[identity]
        if (known == null || versionOf(known) <= versionOf(key)) newest[identity] = key
    }

    fun clear() {
        cache.evictAll()
        pending.clear()
        newest.clear()
        failures.clear()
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
