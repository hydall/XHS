package com.xhl.xmb.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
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
 * applied. Nothing is ever squeezed into a different aspect ratio. The glass
 * style goes further and keeps no artwork at all: it takes the shape of the
 * icon — the monochrome layer Material You themes with, where the application
 * ships one — and cuts it out of the wave the way a glyph is cut, see
 * [rasteriseGlass].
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
    tint: Int = Color.WHITE,
    private val onLoaded: () -> Unit
) {

    companion object {
        const val MODE_WIDE = 0
        const val MODE_ROUND = 1
        const val MODE_SQUARE = 2
        const val MODE_ROUNDED = 3

        /**
         * The themed icon, cut out of the wave the way the built in glyphs are:
         * no plate behind it, only the shape the application draws itself with.
         */
        const val MODE_GLASS = 4

        /** Android TV banners are authored at 320x180. */
        private const val WIDE_ASPECT = 16f / 9f

        /** Width of an icon of the given style, relative to its height. */
        fun aspect(mode: Int): Float = if (mode == MODE_WIDE) WIDE_ASPECT else 1f

        /**
         * How much of its own bounding box a silhouette may fill before it is
         * taken for a plate rather than a shape. A disc fills 79% of its box
         * and a rounded square nearly all of it, while an application's own
         * outline — a letter, a bird, a play button — stays well below.
         */
        private const val SOLID_COVERAGE = 0.72f

        /** Alpha from which a pixel counts as part of the shape. */
        private const val SHAPE_ALPHA = 128

        /** The most points the coverage is measured over, per axis. */
        private const val SAMPLE_STEPS = 64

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

        /** What the colour of the glass is appended with, see [renderKey]. */
        private const val TINT = '@'

        private fun identityOf(key: String): String = key.substringBeforeLast(VERSION)

        private fun versionOf(key: String): Int =
            key.substringAfterLast(VERSION, "").substringBefore(TINT).toIntOrNull() ?: 0

        /** Left before an icon that would not load is asked for again. */
        private const val RETRY_MS = 500L

        /** The longest that wait grows to, however often the icon has failed. */
        private const val RETRY_MAX_MS = 30_000L
    }

    /** Nominal height of a rasterised icon; the width follows the style. */
    private val targetHeight = max(1, sizePx)
    private val targetWidth = max(1, (sizePx * aspect(mode)).roundToInt())

    /** Room around a glass icon for its halo; no other style has one. */
    private val pad: Float = if (mode == MODE_GLASS) targetHeight * Glass.PAD_FRACTION else 0f

    /** Side of a glass bitmap: the icon with the room for its halo around it. */
    private val bitmapSide: Int = (targetHeight + pad * 2f).toInt()

    /**
     * Ratio between the bitmap and the nominal icon size, so that the halo is
     * drawn outside the icon instead of the icon being shrunk to make room for
     * it — the same overscan the glyphs are drawn with.
     */
    val overscan: Float = bitmapSide / targetHeight.toFloat()

    /**
     * The colour the glass is made of, see `XmbTheme.ribbonColor`, and nothing
     * at all to the other styles: they draw the application's own artwork.
     *
     * It is baked into the bitmaps, so it is part of what they are cached under
     * (see [renderKey]) rather than something the cache is thrown away over: an
     * icon whose colour has changed goes on being drawn in the old one until
     * the new one has been rasterised, exactly as an icon whose application was
     * updated does.
     */
    @Volatile
    var tint: Int = tint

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
        val rendered = renderKey(key)
        cache.get(rendered)?.let { return it }
        schedule(rendered, icon, banner)
        // Nothing under this key yet. An application that was updated — or one
        // whose glass has been given a new colour — has one under what it was
        // before, and that is what it goes on being drawn with until the new
        // bitmap is ready: a placeholder here would be a blink on an icon the
        // user is already looking at.
        val previous = newest[identityOf(rendered)] ?: return null
        if (previous == rendered) return null
        return cache.get(previous)
    }

    /**
     * What a finished bitmap is cached under. Every style but the glass one
     * draws the application's own artwork, which the theme has no say in; the
     * glass is cut out of the wave, so the colour of the wave belongs in the key.
     */
    private fun renderKey(key: String): String =
        if (mode == MODE_GLASS) key + TINT + tint else key

    private fun schedule(key: String, icon: () -> Drawable?, banner: (() -> Drawable?)?) {
        val failed = failures[key]
        if (failed != null && SystemClock.uptimeMillis() < failed.retryAt) return
        if (!pending.add(key)) return
        // The colour as it is now, so that what comes back is what the key it
        // is cached under says it is, even if the wave changes colour while the
        // icon is being read.
        val colour = tint
        try {
            exec.execute {
                val bmp = try {
                    // A banner replaces the icon outright, so it is asked for first.
                    val art = if (mode == MODE_WIDE) loadOrNull(banner) else null
                    rasterise(if (art == null) loadOrNull(icon) else null, art, colour)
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

    private fun rasterise(icon: Drawable?, banner: Drawable?, colour: Int): Bitmap? {
        if (mode == MODE_WIDE) return rasteriseWide(icon, banner)
        val drawable = icon ?: return null
        if (mode == MODE_GLASS) return rasteriseGlass(drawable, colour)
        val bmp = Bitmap.createBitmap(targetHeight, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawIcon(canvas, drawable, targetHeight)
        maskPath(targetHeight)?.let { applyMask(canvas, it, targetHeight, targetHeight) }
        return bmp
    }

    /**
     * The glass style: the shape of the icon, without the plate it is usually
     * served on, cut out of the wave the way a glyph is (see [Glass]).
     *
     * Where the application ships a monochrome layer — the one Material You
     * paints its themed icons with — that layer is the shape, which is what it
     * was drawn for. Where it does not, the foreground of the adaptive icon is
     * only used as a shape if it really is one: a foreground that fills its own
     * outline solidly is a plate in disguise, and glass cut from it would come
     * out as a plain disc with nothing of the application left in it. Those
     * fall back to the rounded style, in their own colours, so a row is at
     * worst inconsistent and never unrecognisable.
     */
    private fun rasteriseGlass(drawable: Drawable, colour: Int): Bitmap? {
        val shape = silhouetteOf(drawable)
        if (shape == null) {
            // The rounded icon, drawn inside the same padded field so that it
            // takes up as much room on screen as the glass icons beside it.
            val bmp = Bitmap.createBitmap(bitmapSide, bitmapSide, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.save()
            canvas.translate(pad, pad)
            drawIcon(canvas, drawable, targetHeight)
            canvas.restore()
            applyMask(canvas, roundedPath(targetHeight, pad), bitmapSide, bitmapSide)
            return bmp
        }
        val out = Glass.render(shape, colour, targetHeight, pad)
        shape.recycle()
        return out
    }

    /**
     * The icon as a white shape, padded and scaled to fill the field, or null
     * when there is no shape in it worth cutting glass from.
     */
    private fun silhouetteOf(drawable: Drawable): Bitmap? {
        val monochrome = monochromeOf(drawable)
        val source = monochrome ?: foregroundOf(drawable) ?: drawable

        val drawn = Bitmap.createBitmap(targetHeight, targetHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(drawn)
        if (source !== drawable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            drawLayer(canvas, source, targetHeight)
        } else {
            // A legacy icon carries its own outline; all there is to go on is
            // whatever of it is transparent.
            drawContained(canvas, source, targetHeight, targetHeight)
        }

        val pixels = IntArray(targetHeight * targetHeight)
        drawn.getPixels(pixels, 0, targetHeight, 0, 0, targetHeight, targetHeight)
        val box = alphaBounds(pixels, targetHeight, targetHeight)
        // Nothing was drawn, or what was drawn is a plate rather than a shape.
        if (box == null ||
            (monochrome == null && coverage(pixels, targetHeight, box) > SOLID_COVERAGE)
        ) {
            drawn.recycle()
            return null
        }

        val shape = Bitmap.createBitmap(bitmapSide, bitmapSide, Bitmap.Config.ARGB_8888)
        // The shape is blown up to the size of the field by its own bounding
        // box: a monochrome layer is authored inside the safe zone of an
        // adaptive icon and would otherwise sit small in the middle of it,
        // smaller than the glyphs it stands next to on the same column.
        val k = min(targetHeight / box.width().toFloat(), targetHeight / box.height().toFloat())
        val w = box.width() * k
        val h = box.height() * k
        val dst = RectF(
            pad + (targetHeight - w) / 2f,
            pad + (targetHeight - h) / 2f,
            pad + (targetHeight + w) / 2f,
            pad + (targetHeight + h) / 2f
        )
        // Whatever colour it was drawn in is thrown away here: the glass is cut
        // from the alpha, and the shape it is cut from has to be white.
        val white = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        white.colorFilter = PorterDuffColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
        Canvas(shape).drawBitmap(drawn, box, dst, white)
        drawn.recycle()
        return shape
    }

    /** The layer Material You paints its themed icons with, where there is one. */
    private fun monochromeOf(drawable: Drawable): Drawable? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        if (drawable !is AdaptiveIconDrawable) return null
        return try {
            drawable.monochrome
        } catch (t: Throwable) {
            null
        }
    }

    /** The upper layer of an adaptive icon: the icon without its plate. */
    private fun foregroundOf(drawable: Drawable): Drawable? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        if (drawable !is AdaptiveIconDrawable) return null
        return drawable.foreground
    }

    /** Draws one layer of an adaptive icon, bleed and all, into a square of [side]. */
    @RequiresApi(Build.VERSION_CODES.O)
    private fun drawLayer(canvas: Canvas, layer: Drawable, side: Int) {
        val bleed = (side * AdaptiveIconDrawable.getExtraInsetFraction()).roundToInt()
        layer.bounds = Rect(-bleed, -bleed, side + bleed, side + bleed)
        layer.draw(canvas)
    }

    /** The smallest box holding everything solid enough to count, or null if nothing is. */
    private fun alphaBounds(pixels: IntArray, w: Int, h: Int): Rect? {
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

    /** How much of [box] the shape actually fills, from 0 to 1. */
    private fun coverage(pixels: IntArray, w: Int, box: Rect): Float {
        val stepX = max(1, box.width() / SAMPLE_STEPS)
        val stepY = max(1, box.height() / SAMPLE_STEPS)
        var seen = 0
        var solid = 0
        var y = box.top
        while (y < box.bottom) {
            val row = y * w
            var x = box.left
            while (x < box.right) {
                seen++
                if ((pixels[row + x] ushr 24) >= SHAPE_ALPHA) solid++
                x += stepX
            }
            y += stepY
        }
        return if (seen == 0) 0f else solid / seen.toFloat()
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
            MODE_ROUNDED -> return roundedPath(side, 0f)
            else -> return null
        }
        return path
    }

    /** The rounded square, [offset] from the corner of the bitmap it is cut in. */
    private fun roundedPath(side: Int, offset: Float): Path {
        val rect = RectF(offset, offset, offset + side, offset + side)
        val path = Path()
        path.addRoundRect(rect, side * 0.22f, side * 0.22f, Path.Direction.CW)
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
