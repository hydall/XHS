package com.xhl.xmb.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.text.format.DateFormat
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.xhl.xmb.model.XmbAction
import com.xhl.xmb.model.XmbCategory
import com.xhl.xmb.model.XmbItem
import java.util.Date
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The cross media bar itself.
 *
 * Horizontal bar of categories crossing a vertical bar of items. Everything is
 * driven by two continuous positions ([catPos] and the per column positions):
 * icons grow, labels brighten and columns fold in or out as a function of their
 * distance to the cross point, which is what gives the XMB its analogue feel.
 */
class XmbView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    View(context, attrs) {

    interface Callbacks {
        /** Fresh root menu, used after a setting was toggled. */
        fun onRequestCategories(): List<XmbCategory>?
        fun onLongPressItem(item: XmbItem, source: Rect)
        fun onSound(kind: Int)
    }

    companion object {
        const val SOUND_MOVE = 0
        const val SOUND_ENTER = 1
        const val SOUND_BACK = 2

        private const val AXIS_NONE = 0
        private const val AXIS_X = 1
        private const val AXIS_Y = 2
    }

    var callbacks: Callbacks? = null

    // ---------------------------------------------------------------- model

    private class SubLevel(val provider: () -> List<XmbItem>, var items: List<XmbItem>) {
        var index = 0
        var pos = 0f
    }

    /** Reused between frames, so scrolling never allocates. */
    private class Hit {
        val rect = RectF()
        val iconRect = Rect()
        var index = 0
    }

    private var categories: List<XmbCategory> = emptyList()
    private var catIndex = 0
    private var catPos = 0f
    private var catItemIndex = IntArray(0)
    private var catItemPos = FloatArray(0)

    private val levels = ArrayList<SubLevel>()
    private var targetDepth = 0
    private var depthPos = 0f

    private var initialised = false

    // --------------------------------------------------------------- layout

    private var scale = 1f
    private var crossX = 0f
    private var barY = 0f
    private var catSpacing = 0f
    private var catIconSel = 0f
    private var catIconUn = 0f
    private var itemSpacing = 0f
    private var itemIconSel = 0f
    private var itemIconUn = 0f
    private var selY = 0f
    private var sepGap = 0f
    private var textLeft = 0f
    private var insetTop = 0f
    private var insetRight = 0f

    private var glyphCache: GlyphCache? = null
    private var iconCache: IconCache? = null
    private var glowBitmap: Bitmap? = null

    // --------------------------------------------------------------- paints

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val swatchPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        alpha = 90
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
    }
    private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
        textAlign = Paint.Align.RIGHT
    }

    private val dst = RectF()
    private val hits = ArrayList<Hit>(24)
    private val catHits = ArrayList<Hit>(12)
    private var hitCount = 0
    private var catHitCount = 0

    private fun nextHit(pool: ArrayList<Hit>, used: Int): Hit {
        if (used < pool.size) return pool[used]
        val hit = Hit()
        pool.add(hit)
        return hit
    }

    // ------------------------------------------------------------ animation

    private var lastFrame = 0L
    private var marqueeStart = 0L
    private var marqueeRunning = false

    var showClock: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    private var clockTime = ""
    private var clockDate = ""
    private var clockStamp = 0L

    // ---------------------------------------------------------------- input

    private var axis = AXIS_NONE
    private var accX = 0f
    private var accY = 0f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val gesture = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {

        override fun onDown(e: MotionEvent): Boolean {
            axis = AXIS_NONE
            accX = 0f
            accY = 0f
            return true
        }

        override fun onScroll(
            e1: MotionEvent?,
            e2: MotionEvent,
            distanceX: Float,
            distanceY: Float
        ): Boolean {
            if (axis == AXIS_NONE) {
                val start = e1 ?: return true
                val dx = abs(e2.x - start.x)
                val dy = abs(e2.y - start.y)
                if (max(dx, dy) < touchSlop) return true
                axis = if (dx > dy) AXIS_X else AXIS_Y
            }
            if (axis == AXIS_X) {
                accX += distanceX
                val step = catSpacing * 0.42f
                if (step > 0f) {
                    while (accX >= step) {
                        accX -= step
                        moveHorizontal(1)
                    }
                    while (accX <= -step) {
                        accX += step
                        moveHorizontal(-1)
                    }
                }
            } else {
                accY += distanceY
                val step = itemSpacing * 0.55f
                if (step > 0f) {
                    while (accY >= step) {
                        accY -= step
                        moveVertical(1)
                    }
                    while (accY <= -step) {
                        accY += step
                        moveVertical(-1)
                    }
                }
            }
            return true
        }

        override fun onFling(
            e1: MotionEvent?,
            e2: MotionEvent,
            velocityX: Float,
            velocityY: Float
        ): Boolean {
            if (axis == AXIS_Y) {
                val extra = ((abs(velocityY) - 1400f) / 1500f).toInt().coerceIn(0, 6)
                if (extra > 0) moveVertical(if (velocityY < 0) extra else -extra)
                return true
            }
            return false
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            handleTap(e.x, e.y)
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            handleLongPress(e.x, e.y)
        }
    })

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setWillNotDraw(false)
    }

    // ----------------------------------------------------------- public API

    fun setCategories(cats: List<XmbCategory>) {
        val remembered = HashMap<String, String>()
        for ((i, c) in categories.withIndex()) {
            val idx = catItemIndex.getOrNull(i) ?: 0
            c.items.getOrNull(idx)?.let { remembered[c.id] = it.id }
        }
        val previousId = categories.getOrNull(catIndex)?.id

        categories = cats
        catItemIndex = IntArray(cats.size)
        catItemPos = FloatArray(cats.size)
        for ((i, c) in cats.withIndex()) {
            val wanted = remembered[c.id]
            val idx = if (wanted != null) max(0, c.items.indexOfFirst { it.id == wanted }) else 0
            catItemIndex[i] = idx.coerceIn(0, max(0, c.items.size - 1))
            catItemPos[i] = catItemIndex[i].toFloat()
        }

        if (previousId != null) {
            val found = cats.indexOfFirst { it.id == previousId }
            if (found >= 0) catIndex = found
        }
        catIndex = catIndex.coerceIn(0, max(0, cats.size - 1))
        if (!initialised) {
            catPos = catIndex.toFloat()
            initialised = cats.isNotEmpty()
        }
        invalidate()
    }

    /** Jumps straight to a column, used once when the launcher starts. */
    fun selectCategoryById(id: String) {
        val index = categories.indexOfFirst { it.id == id }
        if (index < 0) return
        catIndex = index
        catPos = index.toFloat()
        invalidate()
    }

    /** Re-reads the whole menu tree, keeping the open columns in place. */
    fun rebuild() {
        callbacks?.onRequestCategories()?.let { setCategories(it) }
        for (level in levels) {
            level.items = level.provider()
            level.index = level.index.coerceIn(0, max(0, level.items.size - 1))
            level.pos = min(level.pos, max(0f, level.items.size - 1f))
        }
        invalidate()
    }

    /** Tints the selection halo with the current theme colour. */
    fun setAccent(color: Int) {
        glowPaint.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        invalidate()
    }

    fun setInsets(top: Float, right: Float) {
        insetTop = top
        insetRight = right
        invalidate()
    }

    /** Collapses every open sub column, used when Home is pressed again. */
    fun resetToRoot() {
        if (targetDepth != 0) {
            targetDepth = 0
            resetMarquee()
            invalidate()
        }
    }

    fun goBack(): Boolean {
        if (targetDepth <= 0) return false
        targetDepth--
        callbacks?.onSound(SOUND_BACK)
        resetMarquee()
        invalidate()
        return true
    }

    fun handleKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> { moveVertical(-1); true }
        KeyEvent.KEYCODE_DPAD_DOWN -> { moveVertical(1); true }
        KeyEvent.KEYCODE_DPAD_LEFT -> { moveHorizontal(-1); true }
        KeyEvent.KEYCODE_DPAD_RIGHT -> { moveHorizontal(1); true }
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_BUTTON_A -> { activateSelected(); true }
        KeyEvent.KEYCODE_BACK,
        KeyEvent.KEYCODE_BUTTON_B -> goBack()
        else -> false
    }

    // ---------------------------------------------------------------- sizes

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        scale = min(w, h) / 720f
        crossX = w * 0.235f
        barY = h * 0.34f
        catSpacing = 150f * scale
        catIconSel = 86f * scale
        catIconUn = 62f * scale
        itemSpacing = 80f * scale
        itemIconSel = 58f * scale
        itemIconUn = 44f * scale
        selY = barY + 118f * scale
        sepGap = 12f * scale
        textLeft = itemIconSel * 0.5f + 18f * scale

        ringPaint.strokeWidth = 2.5f * scale
        placeholderPaint.strokeWidth = 2f * scale

        val shadow = 0x99000000.toInt()
        labelPaint.setShadowLayer(5f * scale, 0f, 2f * scale, shadow)
        subPaint.setShadowLayer(4f * scale, 0f, 1.5f * scale, shadow)
        clockPaint.setShadowLayer(5f * scale, 0f, 2f * scale, shadow)

        glyphCache?.clear()
        glyphCache = GlyphCache((catIconSel * 1.1f).toInt().coerceAtLeast(24))
        iconCache?.shutdown()
        iconCache = IconCache((itemIconSel * 1.35f).toInt().coerceAtLeast(24)) { invalidate() }

        glowBitmap = buildGlow((itemIconSel * 2.8f).toInt().coerceAtLeast(16))
    }

    private fun buildGlow(size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = size / 2f
        paint.shader = RadialGradient(
            r, r, r,
            intArrayOf(0x80FFFFFF.toInt(), 0x30FFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(r, r, r, paint)
        return bmp
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        iconCache?.shutdown()
    }

    // -------------------------------------------------------------- drawing

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastFrame == 0L) 0f else ((now - lastFrame) / 1_000_000_000.0).toFloat()
        lastFrame = now
        val step = dt.coerceIn(0f, 0.05f)
        var animating = false

        val nextCatPos = approach(catPos, catIndex.toFloat(), step, 13f)
        if (nextCatPos != catPos) animating = true
        catPos = nextCatPos

        for (i in catItemPos.indices) {
            val next = approach(catItemPos[i], catItemIndex[i].toFloat(), step, 16f)
            if (next != catItemPos[i]) {
                catItemPos[i] = next
                animating = true
            }
        }
        for (level in levels) {
            val next = approach(level.pos, level.index.toFloat(), step, 16f)
            if (next != level.pos) {
                level.pos = next
                animating = true
            }
        }
        val nextDepth = approach(depthPos, targetDepth.toFloat(), step, 14f)
        if (nextDepth != depthPos) animating = true
        depthPos = nextDepth
        while (levels.size > targetDepth && depthPos <= targetDepth + 0.02f) {
            levels.removeAt(levels.size - 1)
        }

        hitCount = 0
        catHitCount = 0
        marqueeRunning = false

        if (categories.isNotEmpty()) {
            val rootShift = -depthPos * catSpacing
            val rootAlpha = 1f - 0.5f * min(1f, depthPos)

            val first = max(0, floor(catPos).toInt() - 1)
            val last = min(categories.size - 1, ceil(catPos).toInt() + 1)
            for (c in first..last) {
                val prox = max(0f, 1f - abs(c - catPos))
                if (prox <= 0.002f) continue
                drawColumn(
                    canvas,
                    categories[c].items,
                    catItemPos[c],
                    crossX + (c - catPos) * catSpacing + rootShift,
                    prox * rootAlpha,
                    prox,
                    targetDepth == 0 && c == catIndex
                )
            }

            drawCategoryIcons(canvas, rootShift)

            for (li in levels.indices) {
                val level = li + 1
                val d = depthPos - level
                val alpha = if (d >= 0f) 1f - 0.5f * min(1f, d) else max(0f, 1f + d)
                if (alpha <= 0.004f) continue
                val expand = if (d >= 0f) 1f else max(0f, 1f + d)
                drawColumn(
                    canvas,
                    levels[li].items,
                    levels[li].pos,
                    crossX + (level - depthPos) * catSpacing,
                    alpha,
                    expand,
                    level == targetDepth
                )
            }
        }

        if (showClock) drawClock(canvas)

        if (animating || marqueeRunning) postInvalidateOnAnimation()
    }

    private fun drawCategoryIcons(canvas: Canvas, shift: Float) {
        val cache = glyphCache ?: return
        val dim = 1f - 0.45f * min(1f, depthPos)
        val first = max(0, floor(catPos).toInt() - 4)
        val last = min(categories.size - 1, ceil(catPos).toInt() + 5)
        for (c in first..last) {
            val x = crossX + (c - catPos) * catSpacing + shift
            if (x < -catSpacing || x > width + catSpacing) continue
            val prox = max(0f, 1f - abs(c - catPos))
            val size = catIconUn + (catIconSel - catIconUn) * prox
            val alpha = (0.5f + 0.5f * prox) * dim

            if (prox > 0.01f) {
                drawGlow(canvas, x, barY, catIconSel * 2.4f, alpha * prox * 0.55f)
            }
            val bmp = cache.get(categories[c].glyph)
            val side = size * cache.overscan
            dst.set(x - side / 2f, barY - side / 2f, x + side / 2f, barY + side / 2f)
            bitmapPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
            canvas.drawBitmap(bmp, null, dst, bitmapPaint)

            val hit = nextHit(catHits, catHitCount++)
            hit.rect.set(
                x - catSpacing / 2f,
                barY - catIconSel * 0.75f,
                x + catSpacing / 2f,
                barY + catIconSel * 0.75f
            )
            hit.iconRect.set(
                (x - size / 2f).toInt(),
                (barY - size / 2f).toInt(),
                (x + size / 2f).toInt(),
                (barY + size / 2f).toInt()
            )
            hit.index = c
        }
    }

    private fun drawColumn(
        canvas: Canvas,
        items: List<XmbItem>,
        pos: Float,
        x: Float,
        alpha: Float,
        expand: Float,
        active: Boolean
    ) {
        if (items.isEmpty()) return
        val spacing = itemSpacing * max(0.02f, expand)
        // The window is measured on the unfolded column: while a column folds
        // away its rows pile up on the cross point, they never become more.
        val above = ceil((selY + itemSpacing) / itemSpacing).toInt() + 1
        val below = ceil((height - selY + itemSpacing) / itemSpacing).toInt() + 1
        val minI = max(0, floor(pos).toInt() - above)
        val maxI = min(items.size - 1, ceil(pos).toInt() + below)
        val clipRight = if (active) width - 24f * scale else x + catSpacing - 14f * scale

        for (i in minI..maxI) {
            val d = i - pos
            val y = selY + d * spacing + sepGap * d.coerceIn(-1f, 1f) * expand
            val sel = max(0f, 1f - abs(d))
            val a = alpha * fadeTop(y) * fadeBottom(y)
            if (a <= 0.004f) continue

            val item = items[i]
            val iconSize = itemIconUn + (itemIconSel - itemIconUn) * sel

            if (sel > 0.02f) {
                drawGlow(canvas, x, y, itemIconSel * 2.6f, a * sel * 0.5f)
            }
            drawItemIcon(canvas, item, x, y, iconSize, a * (0.75f + 0.25f * sel))

            val labelX = x + textLeft
            if (labelX < clipRight) {
                drawItemText(canvas, item, labelX, y, clipRight, sel, a, active)
            }

            if (active) {
                val hit = nextHit(hits, hitCount++)
                hit.rect.set(
                    x - itemIconSel * 0.9f,
                    y - spacing / 2f,
                    width.toFloat(),
                    y + spacing / 2f
                )
                hit.iconRect.set(
                    (x - iconSize / 2f).toInt(),
                    (y - iconSize / 2f).toInt(),
                    (x + iconSize / 2f).toInt(),
                    (y + iconSize / 2f).toInt()
                )
                hit.index = i
            }
        }
    }

    private fun drawItemText(
        canvas: Canvas,
        item: XmbItem,
        labelX: Float,
        centerY: Float,
        clipRight: Float,
        sel: Float,
        alpha: Float,
        active: Boolean
    ) {
        val hasSub = item.sub != null && sel > 0.4f
        labelPaint.textSize = (20f + 6f * sel) * scale
        labelPaint.alpha = (alpha * (0.55f + 0.45f * sel) * 255f).toInt().coerceIn(0, 255)

        val baseline = if (hasSub) centerY - 3f * scale else centerY + labelPaint.textSize * 0.36f
        val available = clipRight - labelX
        val textWidth = labelPaint.measureText(item.label)

        val saved = canvas.save()
        canvas.clipRect(labelX, centerY - itemSpacing, clipRight, centerY + itemSpacing)

        if (active && sel > 0.97f && textWidth > available) {
            // the selected label scrolls, exactly like a long game title on the bar
            marqueeRunning = true
            val elapsed = SystemClock.uptimeMillis() - marqueeStart
            val gap = 70f * scale
            val cycle = textWidth + gap
            val shift = if (elapsed < 1300L) 0f
            else ((elapsed - 1300L) / 1000f * 55f * scale) % cycle
            canvas.drawText(item.label, labelX - shift, baseline, labelPaint)
            if (shift > 0f) {
                canvas.drawText(item.label, labelX - shift + cycle, baseline, labelPaint)
            }
        } else {
            canvas.drawText(item.label, labelX, baseline, labelPaint)
        }

        if (hasSub) {
            subPaint.textSize = 15f * scale
            subPaint.alpha = (alpha * sel * 0.72f * 255f).toInt().coerceIn(0, 255)
            canvas.drawText(
                item.sub ?: "",
                labelX,
                centerY + subPaint.textSize + 6f * scale,
                subPaint
            )
        }
        canvas.restoreToCount(saved)
    }

    private fun drawItemIcon(
        canvas: Canvas,
        item: XmbItem,
        cx: Float,
        cy: Float,
        size: Float,
        alpha: Float
    ) {
        val a = (alpha * 255f).toInt().coerceIn(0, 255)
        val swatch = item.swatch
        if (swatch != null) {
            swatchPaint.color = swatch
            swatchPaint.alpha = a
            canvas.drawCircle(cx, cy, size * 0.36f, swatchPaint)
            ringPaint.alpha = (a * 0.75f).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, size * 0.36f, ringPaint)
            return
        }

        val key = item.iconKey
        val loader = item.iconLoader
        if (key != null && loader != null) {
            val bmp = iconCache?.get(key, loader)
            if (bmp != null) {
                dst.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
                bitmapPaint.alpha = a
                canvas.drawBitmap(bmp, null, dst, bitmapPaint)
            } else {
                placeholderPaint.alpha = (a * 0.4f).toInt().coerceIn(0, 255)
                dst.set(cx - size / 2.6f, cy - size / 2.6f, cx + size / 2.6f, cy + size / 2.6f)
                canvas.drawRoundRect(dst, size * 0.18f, size * 0.18f, placeholderPaint)
            }
            return
        }

        val cache = glyphCache ?: return
        val bmp = cache.get(item.glyph ?: "default")
        val side = size * cache.overscan
        dst.set(cx - side / 2f, cy - side / 2f, cx + side / 2f, cy + side / 2f)
        bitmapPaint.alpha = a
        canvas.drawBitmap(bmp, null, dst, bitmapPaint)
    }

    private fun drawGlow(canvas: Canvas, cx: Float, cy: Float, size: Float, alpha: Float) {
        val bmp = glowBitmap ?: return
        if (alpha <= 0.004f) return
        glowPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        dst.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
        canvas.drawBitmap(bmp, null, dst, glowPaint)
    }

    private fun drawClock(canvas: Canvas) {
        val now = SystemClock.elapsedRealtime()
        if (clockStamp == 0L || now - clockStamp > 10_000L) {
            val date = Date()
            clockTime = DateFormat.getTimeFormat(context).format(date)
            clockDate = DateFormat.getMediumDateFormat(context).format(date)
            clockStamp = now
        }
        val right = width - 32f * scale - insetRight
        val top = 26f * scale + insetTop

        clockPaint.textSize = 34f * scale
        clockPaint.alpha = 235
        canvas.drawText(clockTime, right, top + clockPaint.textSize, clockPaint)

        val timeBottom = top + clockPaint.textSize
        clockPaint.textSize = 16f * scale
        clockPaint.alpha = 165
        canvas.drawText(clockDate, right, timeBottom + 22f * scale, clockPaint)
    }

    private fun fadeTop(y: Float): Float {
        val start = barY - 70f * scale
        val end = barY + 26f * scale
        return ((y - start) / (end - start)).coerceIn(0f, 1f)
    }

    private fun fadeBottom(y: Float): Float {
        val edge = height - 46f * scale
        if (y <= edge) return 1f
        return (1f - (y - edge) / (70f * scale)).coerceIn(0f, 1f)
    }

    private fun approach(current: Float, target: Float, dt: Float, rate: Float): Float {
        if (current == target || dt <= 0f) return current
        val next = current + (target - current) * (1f - exp(-rate * dt))
        return if (abs(target - next) < 0.0008f) target else next
    }

    // ---------------------------------------------------------------- input

    override fun onTouchEvent(event: MotionEvent): Boolean {
        gesture.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        ) {
            axis = AXIS_NONE
            accX = 0f
            accY = 0f
        }
        return true
    }

    private fun activeItems(): List<XmbItem> =
        if (targetDepth == 0) categories.getOrNull(catIndex)?.items ?: emptyList()
        else levels.getOrNull(targetDepth - 1)?.items ?: emptyList()

    private fun activeIndex(): Int =
        if (targetDepth == 0) catItemIndex.getOrNull(catIndex) ?: 0
        else levels.getOrNull(targetDepth - 1)?.index ?: 0

    private fun setActiveIndex(index: Int) {
        if (targetDepth == 0) {
            if (catIndex in catItemIndex.indices) catItemIndex[catIndex] = index
        } else {
            levels.getOrNull(targetDepth - 1)?.index = index
        }
    }

    private fun moveVertical(delta: Int) {
        val items = activeItems()
        if (items.isEmpty()) return
        val current = activeIndex()
        val next = (current + delta).coerceIn(0, items.size - 1)
        if (next == current) return
        setActiveIndex(next)
        callbacks?.onSound(SOUND_MOVE)
        resetMarquee()
        invalidate()
    }

    private fun moveHorizontal(delta: Int) {
        if (targetDepth > 0) {
            if (delta < 0) {
                goBack()
            } else {
                val item = activeItems().getOrNull(activeIndex()) ?: return
                if (item.action is XmbAction.Submenu) activate(item, selectedIconRect())
            }
            return
        }
        if (categories.isEmpty()) return
        val next = (catIndex + delta).coerceIn(0, categories.size - 1)
        if (next == catIndex) return
        catIndex = next
        callbacks?.onSound(SOUND_MOVE)
        resetMarquee()
        invalidate()
    }

    private fun handleTap(x: Float, y: Float) {
        for (h in 0 until hitCount) {
            val hit = hits[h]
            if (!hit.rect.contains(x, y)) continue
            if (hit.index == activeIndex()) {
                val item = activeItems().getOrNull(hit.index) ?: return
                activate(item, Rect(hit.iconRect))
            } else {
                setActiveIndex(hit.index)
                callbacks?.onSound(SOUND_MOVE)
                resetMarquee()
                invalidate()
            }
            return
        }
        for (h in 0 until catHitCount) {
            val hit = catHits[h]
            if (!hit.rect.contains(x, y)) continue
            if (targetDepth > 0) {
                targetDepth = 0
                callbacks?.onSound(SOUND_BACK)
            } else if (hit.index != catIndex) {
                catIndex = hit.index
                callbacks?.onSound(SOUND_MOVE)
            }
            resetMarquee()
            invalidate()
            return
        }
    }

    private fun handleLongPress(x: Float, y: Float) {
        for (h in 0 until hitCount) {
            val hit = hits[h]
            if (!hit.rect.contains(x, y)) continue
            val item = activeItems().getOrNull(hit.index) ?: return
            if (hit.index != activeIndex()) {
                setActiveIndex(hit.index)
                resetMarquee()
                invalidate()
            }
            callbacks?.onLongPressItem(item, Rect(hit.iconRect))
            return
        }
    }

    private fun activateSelected() {
        val item = activeItems().getOrNull(activeIndex()) ?: return
        activate(item, selectedIconRect())
    }

    /** The active column always settles on the cross point. */
    private fun selectedIconRect(): Rect {
        val half = itemIconSel / 2f
        return Rect(
            (crossX - half).toInt(),
            (selY - half).toInt(),
            (crossX + half).toInt(),
            (selY + half).toInt()
        )
    }

    private fun activate(item: XmbItem, source: Rect) {
        when (val action = item.action) {
            is XmbAction.Submenu -> {
                val children = action.provider()
                if (children.isEmpty()) return
                while (levels.size > targetDepth) levels.removeAt(levels.size - 1)
                levels.add(SubLevel(action.provider, children))
                targetDepth = levels.size
                callbacks?.onSound(SOUND_ENTER)
            }

            is XmbAction.Launch -> {
                callbacks?.onSound(SOUND_ENTER)
                action.start(source)
            }

            is XmbAction.Command -> {
                callbacks?.onSound(SOUND_ENTER)
                action.perform()
                rebuild()
            }

            XmbAction.Back -> goBack()
            XmbAction.None -> Unit
        }
        resetMarquee()
        invalidate()
    }

    private fun resetMarquee() {
        marqueeStart = SystemClock.uptimeMillis()
    }
}
