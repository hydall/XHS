package com.xhl.xmb.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewConfiguration
import com.xhl.xmb.model.XmbItem
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The panel: the short list of things that can be done to whatever is on the
 * cross point, or of the values one setting can be set to.
 *
 * It is the console's option menu. On a wide screen it comes in from the right
 * edge and stands there as a column of its own; on a tall one it comes up from
 * the bottom, the way a sheet does, because a strip down the side of a phone is
 * nobody's idea of a menu. Either way it is the same panel: a pane of smoked
 * glass over a dimmed cross, lit along the edge it came in from.
 *
 * It is worked exactly like the bar behind it — the cursor is dragged from row
 * to row and a tap opens what it points at, or, with tap control, a row is
 * simply touched — so nothing new has to be learned to use it.
 */
class XmbPanel(
    private val context: Context,
    typeface: Typeface?,
    private val host: Host
) {

    interface Host {
        fun onPanelSound(kind: Int)
        fun onPanelHaptic()
        fun onPanelInvalidate()
        /** A row was chosen; [source] is where it stood, for the zoom out of a launch. */
        fun onPanelPick(item: XmbItem, source: Rect)
    }

    private companion object {
        const val AXIS_NONE = 0
        const val AXIS_X = 1
        const val AXIS_Y = 2

        const val ELLIPSIS = "…"

        /**
         * How much of the panel a push has to cover before the panel is let go
         * of. Pushing it back out the edge it came in from is what closes it,
         * the same way a sub column is left by swiping back towards its parent.
         */
        const val DISMISS_FRACTION = 0.22f
    }

    // ---------------------------------------------------------------- state

    /** True from the moment the panel is asked for until it is dismissed. */
    var isOpen: Boolean = false
        private set

    /** How far in the panel is: 0 gone, 1 all the way. */
    private var openPos = 0f

    /**
     * Whether the panel owns the touches. It keeps them for the length of its
     * way out too: a tap that dismissed the panel must not go on to open
     * whatever it happened to land on behind it.
     */
    val blocksInput: Boolean
        get() = isOpen || openPos > 0.2f

    private var title = ""
    private var items: List<XmbItem> = emptyList()
    private var index = 0
    /** Where the cursor stands between two rows while it is being dragged. */
    private var cursorPos = 0f
    private var scroll = 0f

    var tapMode: Boolean = false

    // --------------------------------------------------------------- layout

    private var viewWidth = 0
    private var viewHeight = 0
    private var scale = 1f
    private var textScale = 1f
    private var insetTop = 0f
    private var insetRight = 0f
    private var insetBottom = 0f

    private var landscape = true
    private var padding = 0f
    private var rowHeight = 0f
    private var headerHeight = 0f

    /** Where the panel stands when it is all the way in. */
    private val rest = RectF()
    /** How far the panel still is from [rest], along the edge it came in from. */
    private var slideX = 0f
    private var slideY = 0f

    private var listTop = 0f
    private var listBottom = 0f
    private var contentLeft = 0f
    private var contentRight = 0f
    private var iconSize = 0f
    private var textLeft = 0f

    private var glyphCache: GlyphCache? = null
    private var accent = Color.WHITE

    // --------------------------------------------------------------- paints

    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.typeface = typeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.typeface = typeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.typeface = typeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
    }

    private val body = Path()
    private val corners = FloatArray(8)
    private val dst = RectF()
    private val row = RectF()

    /** The shape the path and the gradient were last built for. */
    private val built = RectF()
    private var builtAccent = 0

    /** Set while a row is drawn under a pulsing glow, so the frame is repeated. */
    private var glowRunning = false

    // ---------------------------------------------------------------- input

    private var axis = AXIS_NONE
    private var accX = 0f
    private var accY = 0f
    private var dragging = false
    private var dragAnchor = 0f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val gesture = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {

        override fun onDown(e: MotionEvent): Boolean {
            axis = AXIS_NONE
            accX = 0f
            accY = 0f
            dragging = false
            return true
        }

        override fun onScroll(
            e1: MotionEvent?,
            e2: MotionEvent,
            distanceX: Float,
            distanceY: Float
        ): Boolean {
            if (!isOpen) return true
            var travelX = distanceX
            var travelY = distanceY
            if (axis == AXIS_NONE) {
                val start = e1 ?: return true
                val dx = abs(e2.x - start.x)
                val dy = abs(e2.y - start.y)
                if (max(dx, dy) < touchSlop) return true
                axis = if (dx > dy) AXIS_X else AXIS_Y
                dragging = items.size > 1
                dragAnchor = cursorPos
                travelX = pastSlop(travelX)
                travelY = pastSlop(travelY)
            }
            if (axis == AXIS_X) {
                accX += travelX
                // Pushing the panel back out the edge it came in from lets go
                // of it. There is nothing sideways in a tall panel: it came up
                // from the bottom, so it is pushed back down instead.
                if (landscape && -accX > rest.width() * DISMISS_FRACTION) close()
            } else {
                accY += travelY
                if (dragging) dragCursor()
                // A tall panel is a sheet, and a sheet is pushed away downwards.
                // Only when the cursor was on the first row to begin with, so
                // that pulling the cursor back up the list never dismisses it.
                if (!landscape && dragAnchor <= 0f && cursorPos <= 0f && -accY > rowHeight) {
                    close()
                }
            }
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            // A panel already on its way out is not a panel to pick from: the
            // touches it still takes are only there to be swallowed.
            if (!isOpen) return true
            // Everything outside the panel is the way out of it.
            if (!contains(e.x, e.y)) {
                close()
                return true
            }
            if (tapMode) {
                val at = rowAt(e.y)
                if (at >= 0) pick(at)
            } else {
                pick(index)
            }
            return true
        }
    })

    // ------------------------------------------------------------ public API

    /**
     * Puts the panel on screen over [title] with [entries] to choose from. The
     * cursor starts on the value in use, so a setting opens on what it is set
     * to rather than on its first row.
     */
    fun open(title: String, entries: List<XmbItem>) {
        if (entries.isEmpty()) return
        this.title = title
        items = entries
        index = max(0, entries.indexOfFirst { it.current })
        cursorPos = index.toFloat()
        scroll = 0f
        axis = AXIS_NONE
        dragging = false
        isOpen = true
        host.onPanelSound(XmbView.SOUND_NOTICE)
        host.onPanelInvalidate()
    }

    /** Folds the panel away. Returns true when there was one to fold. */
    fun close(playSound: Boolean = true): Boolean {
        if (!isOpen) return false
        isOpen = false
        dragging = false
        axis = AXIS_NONE
        if (playSound) host.onPanelSound(XmbView.SOUND_NOTICE_BACK)
        host.onPanelInvalidate()
        return true
    }

    fun setMetrics(
        width: Int,
        height: Int,
        scale: Float,
        textScale: Float,
        insetTop: Float,
        insetRight: Float,
        insetBottom: Float
    ) {
        viewWidth = width
        viewHeight = height
        this.scale = scale
        this.textScale = textScale
        this.insetTop = insetTop
        this.insetRight = insetRight
        this.insetBottom = insetBottom
    }

    fun setGlyphCache(cache: GlyphCache?) {
        glyphCache = cache
    }

    fun setAccent(color: Int) {
        accent = color
    }

    /**
     * The panel has the navigation keys while it is up, so nothing behind it
     * moves under a key meant for it. Everything else — the volume rocker
     * above all — is left to the system, exactly as it is left by the bar.
     */
    fun handleKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> { move(-1); true }
        KeyEvent.KEYCODE_DPAD_DOWN -> { move(1); true }
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_BACK,
        KeyEvent.KEYCODE_BUTTON_B -> close()
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_BUTTON_A -> { pick(index); true }
        // Not ours, and not the bar's either while the panel is up.
        else -> false
    }

    fun handleTouch(event: MotionEvent) {
        gesture.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        ) {
            axis = AXIS_NONE
            accX = 0f
            accY = 0f
            dragging = false
            host.onPanelInvalidate()
        }
    }

    // ------------------------------------------------------------ animation

    /** Carries the fold, the cursor and the scroll one frame on. */
    fun animate(step: Float): Boolean {
        var animating = false
        val next = approach(openPos, if (isOpen) 1f else 0f, step, 15f)
        if (next != openPos) {
            openPos = next
            animating = true
        }
        if (openPos <= 0.004f && !isOpen) {
            // Nothing is left on screen: the rows go with it, so a panel opened
            // again never flashes what the last one held.
            if (items.isNotEmpty()) items = emptyList()
            return animating
        }
        if (!dragging) {
            val settled = approach(cursorPos, index.toFloat(), step, 16f)
            if (settled != cursorPos) {
                cursorPos = settled
                animating = true
            }
        }
        val wanted = scrollTarget()
        val nextScroll = approach(scroll, wanted, step, 16f)
        if (nextScroll != scroll) {
            scroll = nextScroll
            animating = true
        }
        return animating
    }

    // -------------------------------------------------------------- drawing

    /** Draws the dimmed screen and the panel over it. Returns true while it moves. */
    fun draw(canvas: Canvas): Boolean {
        if (openPos <= 0.004f || items.isEmpty() || viewWidth <= 0 || viewHeight <= 0) {
            return false
        }
        glowRunning = false
        measure()

        // The cross behind is only context now, so it is taken down a stop.
        canvas.drawColor(Color.argb((openPos * 150f).toInt().coerceIn(0, 255), 0, 0, 0))

        val saved = canvas.save()
        canvas.translate(slideX, slideY)

        canvas.drawPath(body, panelPaint)
        drawEdge(canvas)
        drawHeader(canvas)

        val clip = canvas.save()
        canvas.clipRect(rest.left, listTop, rest.right, listBottom)
        for (i in items.indices) {
            drawRow(canvas, i)
        }
        canvas.restoreToCount(clip)

        canvas.restoreToCount(saved)
        return glowRunning
    }

    private fun measure() {
        val w = viewWidth.toFloat()
        val h = viewHeight.toFloat()
        landscape = viewWidth >= viewHeight
        padding = 22f * scale
        val hasSub = items.any { it.sub != null }
        rowHeight = (if (hasSub) 68f else 54f) * scale
        titlePaint.textSize = 19f * scale * textScale
        labelPaint.textSize = 22f * scale * textScale
        subPaint.textSize = 14f * scale * textScale
        headerHeight = titlePaint.textSize + padding * 1.6f

        if (landscape) {
            val panelWidth =
                (w * 0.34f).coerceIn(280f * scale, 460f * scale) + insetRight
            rest.set(w - panelWidth, 0f, w, h)
            slideX = panelWidth * (1f - openPos)
            slideY = 0f
        } else {
            val wanted = headerHeight + items.size * rowHeight + padding * 2.4f + insetBottom
            val panelHeight = min(wanted, h * 0.7f)
            rest.set(0f, h - panelHeight, w, h)
            slideX = 0f
            slideY = panelHeight * (1f - openPos)
        }

        contentLeft = rest.left + padding
        contentRight = rest.right - padding - insetRight
        val top = rest.top + padding + (if (landscape) insetTop else padding * 0.4f)
        listTop = top + headerHeight
        listBottom = rest.bottom - padding * 0.6f - insetBottom

        iconSize = min(rowHeight * 0.62f, 34f * scale)
        val anyIcon = items.any { it.glyph != null || it.swatch != null || it.swatchOf != null }
        textLeft = if (anyIcon) contentLeft + iconSize + 14f * scale else contentLeft

        buildBody()
    }

    /**
     * The pane itself: square against the edge of the screen it came in from,
     * rounded on the side that faces the cross, and filled with a gradient that
     * carries a little of the current theme colour so it belongs to the wave
     * behind it rather than sitting on top of it.
     */
    private fun buildBody() {
        // Measured every frame, poured once: the panel travels by moving the
        // canvas under it, so neither the path nor the gradient changes while
        // it comes in.
        if (built.width() == rest.width() && built.height() == rest.height() &&
            built.left == rest.left && built.top == rest.top && builtAccent == accent
        ) {
            return
        }
        built.set(rest)
        builtAccent = accent

        val radius = 6f * scale
        body.reset()
        if (landscape) {
            corners[0] = radius; corners[1] = radius   // top left
            corners[2] = 0f; corners[3] = 0f           // top right
            corners[4] = 0f; corners[5] = 0f           // bottom right
            corners[6] = radius; corners[7] = radius   // bottom left
        } else {
            corners[0] = radius; corners[1] = radius
            corners[2] = radius; corners[3] = radius
            corners[4] = 0f; corners[5] = 0f
            corners[6] = 0f; corners[7] = 0f
        }
        body.addRoundRect(rest, corners, Path.Direction.CW)

        val near = Color.argb(232, 12, 15, 20)
        val middle = blend(Color.argb(214, 26, 32, 40), accent, 0.22f)
        val far = blend(Color.argb(244, 5, 7, 10), accent, 0.06f)
        panelPaint.shader = if (landscape) {
            LinearGradient(
                rest.left, 0f, rest.right, 0f,
                intArrayOf(near, middle, far),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            LinearGradient(
                0f, rest.top, 0f, rest.bottom,
                intArrayOf(near, middle, far),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    /** The lit edge, the same inset glow the original clock panel is drawn with. */
    private fun drawEdge(canvas: Canvas) {
        val alpha = (openPos * 255f).toInt().coerceIn(0, 255)
        edgePaint.strokeWidth = max(1f, scale)
        edgePaint.color = Color.argb((alpha * 0.4f).toInt(), 255, 255, 255)
        edgePaint.clearShadowLayer()
        if (landscape) {
            canvas.drawLine(rest.left, rest.top, rest.left, rest.bottom, edgePaint)
        } else {
            canvas.drawLine(rest.left, rest.top, rest.right, rest.top, edgePaint)
        }

        val saved = canvas.save()
        canvas.clipPath(body)
        edgePaint.color = Color.argb((alpha * 0.7f).toInt(), 255, 255, 255)
        edgePaint.setShadowLayer(5f * scale, 0f, 0f, Color.argb(alpha, 255, 255, 255))
        if (landscape) {
            canvas.drawLine(rest.left, rest.top, rest.left, rest.bottom, edgePaint)
        } else {
            canvas.drawLine(rest.left, rest.top, rest.right, rest.top, edgePaint)
        }
        edgePaint.clearShadowLayer()
        canvas.restoreToCount(saved)
    }

    private fun drawHeader(canvas: Canvas) {
        val alpha = openPos
        // A sheet says which way it goes: the little bar is what it is pulled by.
        if (!landscape) {
            fillPaint.shader = null
            fillPaint.color = Color.WHITE
            fillPaint.alpha = (alpha * 70f).toInt().coerceIn(0, 255)
            val half = 22f * scale
            val cx = (rest.left + rest.right) / 2f
            val y = rest.top + padding * 0.5f
            dst.set(cx - half, y - 2f * scale, cx + half, y + 2f * scale)
            canvas.drawRoundRect(dst, 2f * scale, 2f * scale, fillPaint)
        }

        val baseline = listTop - padding * 0.9f
        titlePaint.alpha = (alpha * 235f).toInt().coerceIn(0, 255)
        titlePaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())
        canvas.drawText(
            ellipsise(titlePaint, title, contentRight - contentLeft),
            contentLeft,
            baseline,
            titlePaint
        )

        fillPaint.shader = null
        fillPaint.color = Color.WHITE
        fillPaint.alpha = (alpha * 46f).toInt().coerceIn(0, 255)
        canvas.drawRect(
            contentLeft,
            listTop - padding * 0.45f,
            contentRight,
            listTop - padding * 0.45f + max(1f, scale),
            fillPaint
        )
    }

    private fun drawRow(canvas: Canvas, i: Int) {
        val item = items[i]
        val centerY = listTop - scroll + rowHeight * (i + 0.5f)
        if (centerY < listTop - rowHeight || centerY > listBottom + rowHeight) return
        // With tap control every row is a target of its own, so none of them is
        // singled out; with swipe control the cursor is the whole point.
        val sel = if (tapMode) 0f else max(0f, 1f - abs(i - cursorPos))
        val alpha = openPos

        if (sel > 0.01f) {
            row.set(
                contentLeft - padding * 0.5f,
                centerY - rowHeight / 2f + 2f * scale,
                contentRight + padding * 0.5f,
                centerY + rowHeight / 2f - 2f * scale
            )
            fillPaint.shader = null
            fillPaint.color = Color.WHITE
            fillPaint.alpha = (alpha * sel * 34f).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(row, 5f * scale, 5f * scale, fillPaint)
            fillPaint.color = accent
            fillPaint.alpha = (alpha * sel * 210f).toInt().coerceIn(0, 255)
            dst.set(row.left, row.top, row.left + 3f * scale, row.bottom)
            canvas.drawRect(dst, fillPaint)
        }

        val bright = if (tapMode) 1f else 0.55f + 0.45f * sel

        // A disc that is read again every frame is read again here too, so a
        // colour being dragged about looks the same in the panel as in a column.
        val swatch = item.swatchOf?.invoke() ?: item.swatch
        val glyph = item.glyph
        if (swatch != null) {
            fillPaint.shader = null
            fillPaint.color = swatch
            fillPaint.alpha = (alpha * bright * 255f).toInt().coerceIn(0, 255)
            canvas.drawCircle(contentLeft + iconSize / 2f, centerY, iconSize * 0.36f, fillPaint)
        } else if (glyph != null) {
            val cache = glyphCache
            if (cache != null) {
                val side = iconSize * cache.overscan
                val cx = contentLeft + iconSize / 2f
                dst.set(cx - side / 2f, centerY - side / 2f, cx + side / 2f, centerY + side / 2f)
                bitmapPaint.alpha = (alpha * bright * 255f).toInt().coerceIn(0, 255)
                canvas.drawBitmap(cache.get(glyph), null, dst, bitmapPaint)
            }
        }

        // The row in use is ticked off, so the panel says where the setting
        // stands even while the cursor is somewhere else entirely.
        var right = contentRight
        if (item.current) {
            val r = 4.5f * scale
            fillPaint.shader = null
            fillPaint.color = accent
            fillPaint.alpha = (alpha * 235f).toInt().coerceIn(0, 255)
            canvas.drawCircle(right - r, centerY, r, fillPaint)
            right -= r * 2f + 10f * scale
        }

        val available = right - textLeft
        if (available <= 0f) return

        val sub = item.sub
        labelPaint.alpha = (alpha * bright * 255f).toInt().coerceIn(0, 255)
        labelPaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())
        if (sel > 0.97f) {
            // The same slow pulse the cross point itself is drawn with.
            val phase = (SystemClock.uptimeMillis() % 1_333L) / 1_333f
            val glow = 0.5f + 0.3f * cos(phase * (Math.PI * 2.0).toFloat())
            labelPaint.setShadowLayer(
                8f * scale, 0f, 0f,
                Color.argb((glow * labelPaint.alpha).toInt().coerceIn(0, 255), 255, 255, 255)
            )
            glowRunning = true
        }
        val labelBaseline =
            if (sub != null) centerY - 2f * scale else centerY + labelPaint.textSize * 0.36f
        canvas.drawText(
            ellipsise(labelPaint, item.label, available),
            textLeft,
            labelBaseline,
            labelPaint
        )

        if (sub != null) {
            subPaint.alpha = (alpha * bright * 0.72f * 255f).toInt().coerceIn(0, 255)
            subPaint.setShadowLayer(4f * scale, 0f, 2f * scale, 0x99000000.toInt())
            canvas.drawText(
                ellipsise(subPaint, sub, available),
                textLeft,
                centerY + subPaint.textSize + 5f * scale,
                subPaint
            )
        }
    }

    private fun ellipsise(paint: Paint, text: String, available: Float): String {
        if (available <= 0f || paint.measureText(text) <= available) return text
        val room = available - paint.measureText(ELLIPSIS)
        if (room <= 0f) return ELLIPSIS
        val fits = paint.breakText(text, 0, text.length, true, room, null)
        return text.substring(0, fits).trimEnd() + ELLIPSIS
    }

    // ---------------------------------------------------------------- rows

    /** Keeps the cursor in the middle of what is on screen, ends apart. */
    private fun scrollTarget(): Float {
        val room = listBottom - listTop
        if (room <= 0f || rowHeight <= 0f) return 0f
        val maximum = max(0f, items.size * rowHeight - room)
        if (maximum <= 0f) return 0f
        return (cursorPos * rowHeight + rowHeight / 2f - room / 2f).coerceIn(0f, maximum)
    }

    private fun contains(x: Float, y: Float): Boolean =
        x >= rest.left + slideX && x <= rest.right + slideX &&
            y >= rest.top + slideY && y <= rest.bottom + slideY

    /** The row under a finger, or -1 where there is none. */
    private fun rowAt(y: Float): Int {
        if (rowHeight <= 0f) return -1
        val local = y - slideY
        if (local < listTop || local > listBottom) return -1
        val at = ((local - listTop + scroll) / rowHeight).toInt()
        return if (at in items.indices) at else -1
    }

    private fun dragCursor() {
        if (rowHeight <= 0f || items.size < 2) return
        val pos = (dragAnchor + accY / rowHeight).coerceIn(0f, items.size - 1f)
        cursorPos = pos
        val next = pos.roundToInt().coerceIn(0, items.size - 1)
        if (next != index) {
            val down = next > index
            index = next
            host.onPanelSound(if (down) XmbView.SOUND_MOVE_DOWN else XmbView.SOUND_MOVE)
            host.onPanelHaptic()
        }
        host.onPanelInvalidate()
    }

    private fun move(delta: Int) {
        if (items.isEmpty()) return
        val next = (index + delta).coerceIn(0, items.size - 1)
        if (next == index) return
        index = next
        host.onPanelSound(if (delta > 0) XmbView.SOUND_MOVE_DOWN else XmbView.SOUND_MOVE)
        host.onPanelHaptic()
        host.onPanelInvalidate()
    }

    private fun pick(at: Int) {
        val item = items.getOrNull(at) ?: return
        index = at
        host.onPanelPick(item, rowBounds(at))
    }

    /** Where a row was painted, so a launch can grow out of the row that was hit. */
    private fun rowBounds(at: Int): Rect {
        val centerY = listTop - scroll + rowHeight * (at + 0.5f) + slideY
        return Rect(
            (contentLeft + slideX).toInt(),
            (centerY - rowHeight / 2f).toInt(),
            (contentRight + slideX).toInt(),
            (centerY + rowHeight / 2f).toInt()
        )
    }

    private fun pastSlop(distance: Float): Float {
        val slop = touchSlop.toFloat()
        return when {
            distance > slop -> distance - slop
            distance < -slop -> distance + slop
            else -> 0f
        }
    }

    private fun approach(current: Float, target: Float, dt: Float, rate: Float): Float {
        if (current == target || dt <= 0f) return current
        val next = current + (target - current) * (1f - exp(-rate * dt))
        return if (abs(target - next) < 0.0008f) target else next
    }

    /** [amount] of [tint] mixed into [base], the alpha of [base] kept. */
    private fun blend(base: Int, tint: Int, amount: Float): Int = Color.argb(
        Color.alpha(base),
        (Color.red(base) + (Color.red(tint) - Color.red(base)) * amount).toInt().coerceIn(0, 255),
        (Color.green(base) + (Color.green(tint) - Color.green(base)) * amount).toInt()
            .coerceIn(0, 255),
        (Color.blue(base) + (Color.blue(tint) - Color.blue(base)) * amount).toInt().coerceIn(0, 255)
    )
}
