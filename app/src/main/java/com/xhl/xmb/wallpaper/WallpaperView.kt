package com.xhl.xmb.wallpaper

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The second background: the wallpaper Android itself shows, instead of the wave.
 *
 * The wallpaper is not painted here — the window carries `FLAG_SHOW_WALLPAPER`,
 * so the system draws it below the launcher. That way a live wallpaper keeps
 * living, the parallax stays, and no permission is needed to see any of it.
 * This view only lays the two adjustments over it:
 *
 * * **dimming** — a black scrim, so the menu reads over a bright photo. Over
 *   the system's own wallpaper there is nothing to do: the dimming is asked of
 *   the window manager, which lays it behind the window rather than in it. Only
 *   the blurred copy below is dimmed here, because that copy hides it;
 * * **blur** — where the platform cannot blur behind the window itself
 *   (before Android 12, or when the device turned cross window blur off), a
 *   blurred snapshot of the wallpaper is drawn here instead. The activity says
 *   which of the two it is through [setBlur].
 *
 * With the wave over the wallpaper the blur will not do either — the wave's
 * surface lies between the wallpaper and this window, so anything laid over it
 * from up here takes the wave down with the wallpaper. The snapshot made here
 * is then handed to the wave through [snapshotListener] rather than drawn.
 */
class WallpaperView(context: Context) : View(context) {

    private val scrimPaint = Paint()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val destination = Rect()

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** Percentage of black laid over the wallpaper. */
    private var dim = 0

    /** Percentage of the strongest blur. */
    private var blur = 0

    /** True while the window blurs behind itself, so no snapshot is wanted. */
    private var windowBlur = false

    /** True while the snapshot is drawn here; false while the wave draws it. */
    private var drawsSnapshot = true

    /** Told of every snapshot, so the wave can draw one under its ribbons. */
    var snapshotListener: ((Bitmap?) -> Unit)? = null

    /**
     * Told whether a copy of the wallpaper could be made at all, each time one
     * was asked for. False where there is nothing to copy — a live wallpaper, or
     * a version of Android that keeps the picture to itself — which is what the
     * activity needs to know to blur some other way instead.
     */
    var snapshotAvailabilityListener: ((Boolean) -> Unit)? = null

    private var snapshot: Bitmap? = null

    /** Size and strength the [snapshot] was made for; null asks for a new one. */
    private var snapshotKey: String? = null
    private var pendingKey: String? = null

    private val reload = Runnable { requestSnapshot() }

    init {
        isFocusable = false
        isClickable = false
    }

    /** Black laid over the wallpaper, 0 to 100 percent. */
    fun setDim(percent: Int) {
        val value = percent.coerceIn(0, 100)
        if (value == dim) return
        dim = value
        invalidate()
    }

    /**
     * Blur strength, 0 to 100 percent. [byWindow] tells that the window itself
     * is already blurring everything behind it, which leaves nothing to do
     * here. [drawHere] is false while the wave lies over the wallpaper: the
     * snapshot is then still made, but handed to [snapshotListener] instead of
     * being painted over the wave.
     */
    fun setBlur(percent: Int, byWindow: Boolean, drawHere: Boolean = true) {
        val value = percent.coerceIn(0, 100)
        if (value == blur && byWindow == windowBlur && drawHere == drawsSnapshot) return
        blur = value
        windowBlur = byWindow
        drawsSnapshot = drawHere
        // What has already been made is either painted or handed on, depending
        // on which of the two this now is.
        publish(snapshot)
        invalidate()
        scheduleSnapshot()
    }

    /** Re-reads the wallpaper, which may have been changed while we were away. */
    fun refresh() {
        snapshotKey = null
        scheduleSnapshot()
    }

    fun release() {
        main.removeCallbacks(reload)
        io.shutdownNow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        scheduleSnapshot()
    }

    override fun onDraw(canvas: Canvas) {
        // Wiped down to nothing first, the way a SurfaceView clears the hole it
        // shows through. Where the wallpaper is the background the launcher
        // paints no background at all, and anything the frame is not painted
        // over with is whatever the buffer held when it came back around.
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        val bitmap = if (drawsSnapshot) snapshot else null
        if (bitmap == null || bitmap.isRecycled) return
        destination.set(0, 0, width, height)
        canvas.drawBitmap(bitmap, null, destination, bitmapPaint)
        // Only ever over the snapshot. The wallpaper the system draws is dimmed
        // behind the window by the window manager, and a scrim laid over it up
        // here would go down twice — and only as far as the window reaches.
        if (dim > 0) {
            scrimPaint.color = Color.argb((dim * 255 / 100).coerceIn(0, 255), 0, 0, 0)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
        }
    }

    // ------------------------------------------------------------- snapshot

    private fun needsSnapshot(): Boolean =
        blur > 0 && !windowBlur && width > 0 && height > 0

    /**
     * Snapshots are worth a little wait: dragging the blur slider walks through
     * every value on the way, and only the one it stops at has to be rendered.
     */
    private fun scheduleSnapshot() {
        main.removeCallbacks(reload)
        if (!needsSnapshot()) {
            snapshotKey = null
            if (snapshot != null) {
                snapshot = null
                publish(null)
                invalidate()
            }
            return
        }
        main.postDelayed(reload, 160L)
    }

    private fun requestSnapshot() {
        if (!needsSnapshot()) return
        val w = width
        val h = height
        val strength = blur
        val key = w.toString() + "x" + h + "@" + strength
        if (key == snapshotKey || key == pendingKey) return
        pendingKey = key
        io.execute {
            val bitmap = try {
                render(w, h, strength)
            } catch (t: Throwable) {
                // A wallpaper that cannot be read leaves the system one showing
                // through untouched: dimming still works, blurring quietly does not.
                null
            }
            main.post {
                pendingKey = null
                snapshotKey = if (bitmap != null) key else null
                snapshot = bitmap
                publish(bitmap)
                invalidate()
                snapshotAvailabilityListener?.invoke(bitmap != null)
            }
        }
    }

    /** Hands the snapshot to the wave, or takes back the one it was given. */
    private fun publish(bitmap: Bitmap?) {
        snapshotListener?.invoke(if (drawsSnapshot) null else bitmap)
    }

    private fun render(viewWidth: Int, viewHeight: Int, percent: Int): Bitmap? {
        val wallpaper = wallpaperDrawable() ?: return null
        val fraction = (percent / 100f).coerceIn(0f, 1f)

        // The stronger the blur, the coarser the buffer it is worked out on:
        // stretching a small buffer back over the screen is half of the blur
        // already, and it keeps the cost of the passes below flat.
        val longest = (BUFFER_PIXELS * (1f - 0.72f * fraction)).roundToInt().coerceAtLeast(180)
        val scale = min(1f, longest / max(viewWidth, viewHeight).toFloat())
        val w = max(1, (viewWidth * scale).roundToInt())
        val h = max(1, (viewHeight * scale).roundToInt())

        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        drawCentreCropped(canvas, wallpaper, w, h)
        boxBlur(bitmap, (1f + 11f * fraction).toInt())
        return bitmap
    }

    /**
     * The wallpaper as a still image, or null when there is none to be had: a
     * live wallpaper has no bitmap, and from Android 11 on reading the user's
     * own wallpaper asks for a media permission a launcher has no business
     * holding.
     */
    // Lint asks for the wallpaper-reading permission to be held, and that is the
    // one a launcher does not ask for — see the note above. The refusal arrives
    // as a SecurityException and lands in the catch already here, along with
    // every other refusal: there is simply no wallpaper image.
    @SuppressLint("MissingPermission")
    private fun wallpaperDrawable(): Drawable? {
        val manager = try {
            WallpaperManager.getInstance(context)
        } catch (t: Throwable) {
            return null
        }
        if (manager.wallpaperInfo != null) return null
        return try {
            manager.peekDrawable() ?: manager.drawable
        } catch (t: Throwable) {
            null
        }
    }

    /** The wallpaper is wider than the screen, so its middle is what is kept. */
    private fun drawCentreCropped(canvas: Canvas, drawable: Drawable, w: Int, h: Int) {
        val intrinsicWidth = drawable.intrinsicWidth
        val intrinsicHeight = drawable.intrinsicHeight
        if (intrinsicWidth <= 0 || intrinsicHeight <= 0) {
            drawable.setBounds(0, 0, w, h)
            drawable.draw(canvas)
            return
        }
        val scale = max(w / intrinsicWidth.toFloat(), h / intrinsicHeight.toFloat())
        val width = (intrinsicWidth * scale).roundToInt()
        val height = (intrinsicHeight * scale).roundToInt()
        val left = (w - width) / 2
        val top = (h - height) / 2
        drawable.setBounds(left, top, left + width, top + height)
        drawable.draw(canvas)
    }

    // ----------------------------------------------------------------- blur

    /**
     * Three box passes make a close enough gaussian, and each pass writes its
     * result transposed, so the one routine below blurs both axes in turn.
     */
    private fun boxBlur(bitmap: Bitmap, radius: Int) {
        if (radius < 1) return
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        val transposed = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        repeat(3) {
            blurRows(pixels, transposed, w, h, radius)
            blurRows(transposed, pixels, h, w, radius)
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    /**
     * Blurs every row of [src] with a running sum and writes the result into
     * [dst] turned on its side. The wallpaper is opaque, so only the three
     * colour channels are carried.
     */
    private fun blurRows(src: IntArray, dst: IntArray, width: Int, height: Int, radius: Int) {
        val window = radius * 2 + 1
        val last = width - 1
        for (y in 0 until height) {
            val row = y * width
            var red = 0
            var green = 0
            var blue = 0
            for (i in -radius..radius) {
                val c = src[row + i.coerceIn(0, last)]
                red += (c shr 16) and 0xff
                green += (c shr 8) and 0xff
                blue += c and 0xff
            }
            for (x in 0 until width) {
                dst[x * height + y] = (0xff shl 24) or
                    ((red / window) shl 16) or
                    ((green / window) shl 8) or
                    (blue / window)
                val leaving = src[row + (x - radius).coerceIn(0, last)]
                val entering = src[row + (x + radius + 1).coerceIn(0, last)]
                red += ((entering shr 16) and 0xff) - ((leaving shr 16) and 0xff)
                green += ((entering shr 8) and 0xff) - ((leaving shr 8) and 0xff)
                blue += (entering and 0xff) - (leaving and 0xff)
            }
        }
    }

    private companion object {
        /** Longest side of the buffer a snapshot is rendered into, unblurred. */
        const val BUFFER_PIXELS = 720f
    }
}
