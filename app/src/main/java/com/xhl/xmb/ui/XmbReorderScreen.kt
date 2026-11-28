package com.xhl.xmb.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import com.xhl.xmb.R
import com.xhl.xmb.model.XmbItem
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A list put in order by hand: the whole screen given over to its rows, each
 * of which is picked up and dropped where it belongs.
 *
 * It wears the frame of the information page — the two rules, the title above
 * them, the way out below — so it reads as a page of the same launcher rather
 * than as a dialog of some other app. A row is picked up by holding it, or at
 * once by its grip on the right; while it is held it follows the finger and the
 * rest of the list moves out of its way, and the list scrolls by itself when
 * the row is carried to either end of the frame. Every drop that changed the
 * order is handed to the host straight away, so there is nothing to save and
 * nothing to lose by leaving.
 *
 * It can also pick what is in the list, the way Niagara Launcher edits a
 * category: every application is listed, the ones in the category first and
 * in their order, the rest after them faded. Touching a row takes it in or out.
 * Only the rows that are in can be carried.
 *
 * The list scrolls like any other list on the phone: it follows the finger and
 * keeps going when it is thrown.
 *
 * With keys the cursor walks the rows; the confirm key picks the row up (or,
 * on a page that picks, takes it in or out, and right picks it up) and up and
 * down carry it, and the confirm key again puts it down.
 */
class XmbReorderScreen(
    private val context: Context,
    typeface: Typeface?,
    private val host: Host
) {

    interface Host {
        fun onReorderSound(kind: Int)
        fun onReorderHaptic()
        fun onReorderInvalidate()

        /** Same as [XmbInfoScreen.Host.onInfoBlur]. */
        fun onReorderBlur(amount: Float): Boolean

        /** Paints the icon of a row the way the cross paints it. */
        fun onReorderDrawIcon(canvas: Canvas, item: XmbItem, cx: Float, cy: Float, size: Float, alpha: Float)
    }

    private companion object {
        const val AXIS_NONE = 0
        const val AXIS_X = 1
        const val AXIS_Y = 2
        const val BLUR_STRENGTH = 0.85f
        const val BLUR_STEPS = 8f
        const val DISMISS_FRACTION = 0.18f
        const val ELLIPSIS = "…"

        /** How much of a row that is left out of the list is still drawn. */
        const val DIMMED_ALPHA = 0.35f

        /** How fast a thrown list loses its speed, per second. */
        const val FLING_DECAY = 3.2f
    }

    // ---------------------------------------------------------------- state

    var isOpen: Boolean = false
        private set

    private var openPos = 0f

    val blocksInput: Boolean
        get() = isOpen || openPos > 0.2f

    /** How much of the screen the page has taken over, eased; see [XmbInfoScreen.coverage]. */
    val coverage: Float
        get() = openPos * openPos * (3f - 2f * openPos)

    private var title = ""
    private var glyph: String? = null
    private val rows = ArrayList<XmbItem>()

    /** Where each row is drawn, in slots; animated towards its index. */
    private var slots = FloatArray(0)
    private var commit: ((List<String>) -> Unit)? = null
    private var provider: (() -> List<XmbItem>)? = null
    private var toggle: ((String) -> Unit)? = null

    /** The coast of a thrown list, in pixels a second. */
    private var flingVelocity = 0f
    private var velocity: VelocityTracker? = null
    private val minFling = ViewConfiguration.get(context).scaledMinimumFlingVelocity.toFloat()
    private val maxFling = ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat()

    /** The row the keys are on. */
    private var cursor = 0

    /** The row being carried, or -1. */
    private var held = -1

    /** The order the list had when the row was picked up. */
    private var heldFrom: List<String> = emptyList()

    /** Where the finger holds the carried row, from the row's centre. */
    private var grabOffset = 0f

    /** Where the finger is while it carries a row. */
    private var fingerY = 0f

    /** The row is carried by the keys rather than by a finger. */
    private var heldByKeys = false

    private var scroll = 0f
    private var scrollMax = 0f

    private var blurStep = -1
    private var blurTaken = false

    // --------------------------------------------------------------- layout

    private var viewWidth = 0
    private var viewHeight = 0
    private var scale = 1f
    private var textScale = 1f
    private var insetTop = 0f
    private var insetRight = 0f
    private var insetBottom = 0f

    private var glyphCache: GlyphCache? = null
    private var accent = Color.WHITE

    private var padding = 0f
    private var rowHeight = 0f
    private var iconSize = 0f
    private var topLineY = 0f
    private var bottomLineY = 0f
    private var listTop = 0f
    private var contentLeft = 0f
    private var contentRight = 0f
    private var gripWidth = 0f

    // --------------------------------------------------------------- paints

    private val scrimPaint = Paint()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titlePaint = textPaint(typeface)
    private val labelPaint = textPaint(typeface)
    private val subPaint = textPaint(typeface)
    private val hintPaint = textPaint(typeface)
    private val hintEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }

    private fun textPaint(typeface: Typeface?) =
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.typeface = typeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
            color = Color.WHITE
        }

    private val dst = RectF()
    private val band = RectF()
    private val hintArrow = Path()
    private val hintBounds = RectF()

    // ---------------------------------------------------------------- input

    private var axis = AXIS_NONE
    private var downX = 0f
    private var downY = 0f
    private var scrollAnchor = 0f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val gesture = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onLongPress(e: MotionEvent) {
            if (!isOpen || held >= 0 || axis != AXIS_NONE) return
            val index = rowAt(e.y)
            if (movable(index)) pickUp(index, e.y, byKeys = false)
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (!isOpen || held >= 0) return true
            if (hintBounds.contains(e.x, e.y)) {
                close()
                return true
            }
            val index = rowAt(e.y)
            if (index < 0) return true
            if (toggle != null) {
                toggleRow(index)
            } else if (index != cursor) {
                cursor = index
                host.onReorderSound(XmbView.SOUND_MOVE)
                host.onReorderInvalidate()
            }
            return true
        }
    })

    // ------------------------------------------------------------ public API

    /**
     * Puts [items] on screen under [title], in the order they are in now.
     * [commit] is handed the ids of the rows every time a drop changes their
     * order. A list of less than two rows has no order to set and is not opened.
     */
    fun open(
        title: String,
        glyph: String?,
        provider: () -> List<XmbItem>,
        commit: (List<String>) -> Unit,
        toggle: ((String) -> Unit)? = null
    ) {
        val items = provider()
        if (items.isEmpty() || (toggle == null && items.size < 2)) return
        this.title = title
        this.glyph = glyph
        this.commit = commit
        this.provider = provider
        this.toggle = toggle
        flingVelocity = 0f
        rows.clear()
        rows.addAll(items)
        slots = FloatArray(items.size) { it.toFloat() }
        cursor = 0
        held = -1
        heldByKeys = false
        scroll = 0f
        axis = AXIS_NONE
        isOpen = true
        host.onReorderSound(XmbView.SOUND_ENTER)
        host.onReorderInvalidate()
    }

    /** Leaves the page; a row still held is put down where it is first. */
    fun close(playSound: Boolean = true, immediate: Boolean = false): Boolean {
        if (!isOpen && (!immediate || openPos <= 0f)) return false
        val was = isOpen
        if (held >= 0) drop()
        isOpen = false
        flingVelocity = 0f
        axis = AXIS_NONE
        if (immediate) {
            openPos = 0f
            rows.clear()
            requestBlur()
        }
        if (was && playSound) host.onReorderSound(XmbView.SOUND_BACK)
        host.onReorderInvalidate()
        return was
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

    fun handleKey(keyCode: Int): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (held >= 0) drop() else close()
            }

            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_BUTTON_A -> {
                when {
                    held >= 0 -> drop()
                    toggle != null -> toggleRow(cursor)
                    movable(cursor) -> pickUp(cursor, 0f, byKeys = true)
                }
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (held >= 0) drop() else if (movable(cursor)) pickUp(cursor, 0f, byKeys = true)
            }

            KeyEvent.KEYCODE_DPAD_UP -> step(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> step(1)
            else -> return false
        }
        return true
    }

    fun handleTouch(event: MotionEvent) {
        if (!isOpen) {
            gesture.onTouchEvent(event)
            return
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                axis = AXIS_NONE
                // A finger on a coasting list catches it where it is.
                flingVelocity = 0f
                scrollAnchor = scroll
                velocity?.recycle()
                velocity = VelocityTracker.obtain()
                // The grip is there to be dragged: it picks the row up at once,
                // without the wait a hold on the rest of the row needs.
                val index = rowAt(event.y)
                if (movable(index) && held < 0 && event.x > contentRight - gripWidth * 1.6f) {
                    pickUp(index, event.y, byKeys = false)
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (held >= 0 && !heldByKeys) {
                    fingerY = event.y
                    follow()
                } else if (held < 0) {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (axis == AXIS_NONE && max(abs(dx), abs(dy)) > touchSlop) {
                        axis = if (abs(dx) > abs(dy)) AXIS_X else AXIS_Y
                    }
                    if (axis == AXIS_Y && scrollMax > 0f) {
                        scroll = (scrollAnchor - dy).coerceIn(0f, scrollMax)
                        host.onReorderInvalidate()
                    } else if (axis == AXIS_X && dx > viewWidth * DISMISS_FRACTION) {
                        // Back the way the page came in, as everywhere else.
                        close()
                    }
                }
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                if (held >= 0 && !heldByKeys) {
                    drop()
                } else if (axis == AXIS_Y && event.actionMasked == MotionEvent.ACTION_UP) {
                    // Thrown: the list carries on at the speed the finger had.
                    velocity?.let {
                        it.addMovement(event)
                        it.computeCurrentVelocity(1000, maxFling)
                        val v = -it.yVelocity
                        if (abs(v) > minFling && scrollMax > 0f) flingVelocity = v
                    }
                }
                velocity?.recycle()
                velocity = null
                axis = AXIS_NONE
            }
        }
        if (event.actionMasked != MotionEvent.ACTION_UP) velocity?.addMovement(event)
        // Once a row is picked up the gesture is a carry and nothing else: the
        // detector is not shown the rest of it, so the drop is not also a tap.
        if (held < 0 || event.actionMasked == MotionEvent.ACTION_DOWN) {
            gesture.onTouchEvent(event)
        } else {
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            gesture.onTouchEvent(cancel)
            cancel.recycle()
        }
        host.onReorderInvalidate()
    }

    // --------------------------------------------------------------- moving

    private fun pickUp(index: Int, y: Float, byKeys: Boolean) {
        if (index !in rows.indices) return
        held = index
        cursor = index
        heldByKeys = byKeys
        heldFrom = rows.filter { !it.dimmed }.map { it.id }
        grabOffset = y - rowCenter(slots[index])
        fingerY = y
        host.onReorderSound(XmbView.SOUND_ENTER)
        host.onReorderHaptic()
        host.onReorderInvalidate()
    }

    /** The carried row follows the finger, and takes the slot it is over. */
    private fun follow() {
        if (held < 0 || rowHeight <= 0f) return
        val centre = fingerY - grabOffset
        val wanted = ((centre - listTop + scroll) / rowHeight - 0.5f)
        val last = lastMovable()
        slots[held] = wanted.coerceIn(-0.5f, last + 0.5f)
        val target = floor(wanted + 0.5f).toInt().coerceIn(0, last)
        if (target != held) moveHeld(target)
    }

    /** Carries the held row to [target], the others closing up behind it. */
    private fun moveHeld(target: Int) {
        val from = held
        val item = rows.removeAt(from)
        rows.add(target, item)
        val heldSlot = slots[from]
        val list = slots.toMutableList()
        list.removeAt(from)
        list.add(target, heldSlot)
        slots = list.toFloatArray()
        held = target
        cursor = target
        host.onReorderSound(if (target > from) XmbView.SOUND_MOVE_DOWN else XmbView.SOUND_MOVE)
        host.onReorderHaptic()
    }

    /** The keys: one row along, carrying the held row with it if there is one. */
    private fun step(delta: Int) {
        if (rows.isEmpty()) return
        val next = (cursor + delta).coerceIn(0, if (held >= 0) lastMovable() else rows.size - 1)
        if (next == cursor) return
        if (held >= 0) moveHeld(next) else {
            cursor = next
            host.onReorderSound(if (delta > 0) XmbView.SOUND_MOVE_DOWN else XmbView.SOUND_MOVE)
        }
        keepInView(cursor)
        host.onReorderInvalidate()
    }

    private fun keepInView(index: Int) {
        if (scrollMax <= 0f) return
        val top = index * rowHeight
        val room = bottomLineY - listTop
        if (top < scroll) scroll = top
        if (top + rowHeight > scroll + room) scroll = top + rowHeight - room
        scroll = scroll.coerceIn(0f, scrollMax)
    }

    /** Puts the held row down; a changed order is handed to the host. */
    private fun drop() {
        if (held < 0) return
        held = -1
        heldByKeys = false
        val order = rows.filter { !it.dimmed }.map { it.id }
        host.onReorderSound(XmbView.SOUND_BACK)
        host.onReorderHaptic()
        if (order != heldFrom) commit?.invoke(order)
        host.onReorderInvalidate()
    }

    /** Whether the row can be carried: rows left out of the list cannot. */
    private fun movable(index: Int): Boolean = index in rows.indices && !rows[index].dimmed

    /** The last row a carried row may be put down on: the end of the rows that are in. */
    private fun lastMovable(): Int = max(0, rows.indexOfLast { !it.dimmed })

    /**
     * Takes the row into the list or out of it, and reads the rows again. Every
     * row keeps the place it was drawn at, so the one that changed sides is
     * seen travelling to where it now belongs rather than jumping there.
     */
    private fun toggleRow(index: Int) {
        val change = toggle ?: return
        val item = rows.getOrNull(index) ?: return
        val before = HashMap<String, Float>(rows.size)
        for (i in rows.indices) before[rows[i].id] = slots.getOrElse(i) { i.toFloat() }
        change(item.id)
        val next = provider?.invoke() ?: return
        rows.clear()
        rows.addAll(next)
        slots = FloatArray(next.size) { i -> before[next[i].id] ?: i.toFloat() }
        cursor = max(0, next.indexOfFirst { it.id == item.id })
        host.onReorderSound(if (item.dimmed) XmbView.SOUND_ENTER else XmbView.SOUND_BACK)
        host.onReorderHaptic()
        host.onReorderInvalidate()
    }

    private fun rowAt(y: Float): Int {
        if (rowHeight <= 0f || y < topLineY || y > bottomLineY) return -1
        val index = floor((y - listTop + scroll) / rowHeight).toInt()
        return if (index in rows.indices) index else -1
    }

    private fun rowCenter(slot: Float): Float = listTop - scroll + rowHeight * (slot + 0.5f)

    // ------------------------------------------------------------ animation

    fun animate(step: Float): Boolean {
        var moving = false
        val next = approach(openPos, if (isOpen) 1f else 0f, step, 13f)
        if (next != openPos) {
            openPos = next
            requestBlur()
            moving = true
        }
        if (openPos <= 0.004f && !isOpen && rows.isNotEmpty()) rows.clear()
        for (i in slots.indices) {
            if (i == held && !heldByKeys) continue
            val settled = approach(slots[i], i.toFloat(), step, 18f)
            if (settled != slots[i]) {
                slots[i] = settled
                moving = true
            }
        }
        if (flingVelocity != 0f) {
            val was = scroll
            scroll = (scroll + flingVelocity * step).coerceIn(0f, scrollMax)
            flingVelocity *= exp(-FLING_DECAY * step)
            if (scroll == was || abs(flingVelocity) < minFling * 0.5f) flingVelocity = 0f
            moving = true
        }
        // A row carried to either end of the frame scrolls the list under it.
        if (held >= 0 && !heldByKeys && scrollMax > 0f && rowHeight > 0f) {
            val edge = rowHeight
            val speed = when {
                fingerY < listTop + edge -> -(listTop + edge - fingerY) / edge
                fingerY > bottomLineY - edge -> (fingerY - (bottomLineY - edge)) / edge
                else -> 0f
            }.coerceIn(-1.5f, 1.5f)
            if (speed != 0f) {
                val was = scroll
                scroll = (scroll + speed * rowHeight * 9f * step).coerceIn(0f, scrollMax)
                if (scroll != was) {
                    follow()
                    moving = true
                }
            }
        }
        return moving
    }

    private fun requestBlur() {
        val step = (openPos * BLUR_STRENGTH * BLUR_STEPS).roundToInt()
        if (step == blurStep) return
        blurStep = step
        blurTaken = host.onReorderBlur(step / BLUR_STEPS)
    }

    // -------------------------------------------------------------- drawing

    fun draw(canvas: Canvas) {
        if (openPos <= 0.004f || viewWidth <= 0 || viewHeight <= 0 || rows.isEmpty()) {
            hintBounds.setEmpty()
            return
        }
        measure()
        scrimPaint.color = Color.argb(
            (openPos * (if (blurTaken) 130f else 178f)).toInt().coerceIn(0, 255), 0, 0, 0
        )
        canvas.drawRect(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat(), scrimPaint)
        drawRule(canvas, topLineY)
        drawRule(canvas, bottomLineY)
        drawTitle(canvas)
        drawRows(canvas)
        drawHints(canvas)
    }

    private fun measure() {
        padding = 40f * scale
        contentLeft = padding
        contentRight = viewWidth - padding - insetRight
        titlePaint.textSize = 20f * scale * textScale
        labelPaint.textSize = 21f * scale * textScale
        subPaint.textSize = 14f * scale * textScale
        hintPaint.textSize = 16f * scale * textScale
        iconSize = 44f * scale
        rowHeight = max(iconSize * 1.3f, (labelPaint.textSize + subPaint.textSize) * 1.9f)
        gripWidth = 28f * scale
        val headerHeight = max(titlePaint.textSize * 1.6f, 30f * scale)
        topLineY = insetTop + 24f * scale + headerHeight
        bottomLineY = viewHeight - insetBottom - 24f * scale - max(hintPaint.textSize * 2.4f, 40f * scale)
        listTop = topLineY + 10f * scale
        scrollMax = max(0f, rows.size * rowHeight - (bottomLineY - listTop))
        scroll = scroll.coerceIn(0f, scrollMax)
    }

    private fun drawRule(canvas: Canvas, y: Float) {
        val eased = 1f - (1f - openPos) * (1f - openPos)
        val half = viewWidth / 2f * eased
        val cx = viewWidth / 2f
        val alpha = (openPos * 255f).toInt().coerceIn(0, 255)
        linePaint.strokeWidth = max(1f, scale)
        linePaint.color = Color.argb((alpha * 0.85f).toInt(), 255, 255, 255)
        linePaint.setShadowLayer(6f * scale, 0f, 0f, Color.argb((alpha * 0.6f).toInt(), 255, 255, 255))
        canvas.drawLine(cx - half, y, cx + half, y, linePaint)
        linePaint.clearShadowLayer()
    }

    private fun drawTitle(canvas: Canvas) {
        val baseline = topLineY - titlePaint.textSize * 0.55f
        var left = contentLeft
        val cache = glyphCache
        val icon = glyph
        if (cache != null && icon != null) {
            val side = titlePaint.textSize * 1.5f * cache.overscan
            val cy = baseline - titlePaint.textSize * 0.34f
            dst.set(left, cy - side / 2f, left + side, cy + side / 2f)
            bitmapPaint.alpha = (openPos * 255f).toInt().coerceIn(0, 255)
            canvas.drawBitmap(cache.get(icon), null, dst, bitmapPaint)
            left += side + 10f * scale
        }
        titlePaint.alpha = (openPos * 240f).toInt().coerceIn(0, 255)
        titlePaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())
        canvas.drawText(ellipsise(titlePaint, title, contentRight - left), left, baseline, titlePaint)
    }

    private fun drawRows(canvas: Canvas) {
        val saved = canvas.save()
        canvas.clipRect(0f, topLineY + 1f, viewWidth.toFloat(), bottomLineY - 1f)
        for (i in rows.indices) {
            if (i == held) continue
            drawRow(canvas, i, rowCenter(slots[i]), lifted = false)
        }
        // The carried row is over everything else, wherever it is.
        if (held in rows.indices) drawRow(canvas, held, rowCenter(slots[held]), lifted = true)
        canvas.restoreToCount(saved)
    }

    private fun drawRow(canvas: Canvas, index: Int, cy: Float, lifted: Boolean) {
        if (cy < topLineY - rowHeight || cy > bottomLineY + rowHeight) return
        val item = rows[index]
        val arrival = ((openPos - 0.3f - min(index, 10) * 0.04f) / 0.45f).coerceIn(0f, 1f)
        if (arrival <= 0.004f) return
        val shown = 1f - (1f - arrival) * (1f - arrival)
        val shift = (1f - shown) * 16f * scale
        val focused = index == cursor && (held < 0 || lifted)
        // A row left out of the list is drawn faded, the band of the cursor
        // aside, which is where the user is and not what the row is.
        val eased = shown * (if (item.dimmed) DIMMED_ALPHA else 1f)

        if (lifted || focused) {
            band.set(
                contentLeft - 12f * scale, cy - rowHeight * 0.46f,
                contentRight + 12f * scale, cy + rowHeight * 0.46f
            )
            bandPaint.color = if (lifted) accent else Color.WHITE
            bandPaint.alpha = ((if (lifted) 70f else 22f) * shown).toInt().coerceIn(0, 255)
            if (lifted) {
                bandPaint.setShadowLayer(14f * scale, 0f, 4f * scale, 0x88000000.toInt())
            } else {
                bandPaint.clearShadowLayer()
            }
            canvas.drawRoundRect(band, 10f * scale, 10f * scale, bandPaint)
            bandPaint.clearShadowLayer()
        }

        val size = iconSize * (if (lifted) 1.08f else 1f)
        val iconX = contentLeft + iconSize / 2f + shift
        host.onReorderDrawIcon(canvas, item, iconX, cy, size, eased)

        val textLeft = contentLeft + iconSize + 18f * scale + shift
        val textRight = contentRight - gripWidth * 1.8f
        labelPaint.alpha = (eased * (if (focused || lifted) 245f else 200f)).toInt().coerceIn(0, 255)
        if (lifted) {
            labelPaint.setShadowLayer(8f * scale, 0f, 0f, Color.argb(labelPaint.alpha * 3 / 5, 255, 255, 255))
        } else {
            labelPaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())
        }
        val sub = item.sub
        val labelBaseline = if (sub != null) cy - 2f * scale else cy + labelPaint.textSize * 0.36f
        canvas.drawText(ellipsise(labelPaint, item.label, textRight - textLeft), textLeft, labelBaseline, labelPaint)
        labelPaint.clearShadowLayer()
        if (sub != null) {
            subPaint.alpha = (eased * 170f).toInt().coerceIn(0, 255)
            subPaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())
            canvas.drawText(
                ellipsise(subPaint, sub, textRight - textLeft), textLeft,
                cy + subPaint.textSize + 4f * scale, subPaint
            )
        }

        // The grip: three short rules, the sign of a row that can be carried.
        if (item.dimmed) return
        val gx = contentRight - gripWidth / 2f
        val gw = gripWidth * 0.42f
        gripPaint.strokeWidth = max(1.5f, 2.2f * scale)
        gripPaint.color = if (lifted) accent else Color.WHITE
        gripPaint.alpha = (eased * (if (lifted) 255f else 150f)).toInt().coerceIn(0, 255)
        for (k in -1..1) {
            val y = cy + k * 6.5f * scale
            canvas.drawLine(gx - gw, y, gx + gw, y, gripPaint)
        }
    }

    /**
     * Under the lower rule: what to do on the left, the way out on the right,
     * drawn the way the information page draws its own.
     */
    private fun drawHints(canvas: Canvas) {
        val alpha = openPos
        val cy = bottomLineY + max(hintPaint.textSize * 1.4f, 24f * scale)
        val baseline = cy + hintPaint.textSize * 0.36f

        val text = context.getString(R.string.info_back)
        val radius = hintPaint.textSize * 0.52f
        val gap = 9f * scale
        val width = radius * 2f + gap + hintPaint.measureText(text)
        val left = contentRight - width
        val shaftRight = left + radius * 2f
        val head = radius * 0.72f
        hintArrow.reset()
        hintArrow.moveTo(shaftRight, cy)
        hintArrow.lineTo(left, cy)
        hintArrow.moveTo(left + head, cy - head)
        hintArrow.lineTo(left, cy)
        hintArrow.lineTo(left + head, cy + head)
        hintEdgePaint.strokeWidth = max(1.5f, 2f * scale)
        hintEdgePaint.strokeCap = Paint.Cap.ROUND
        hintEdgePaint.strokeJoin = Paint.Join.ROUND
        hintEdgePaint.color = accent
        hintEdgePaint.alpha = (alpha * 235f).toInt().coerceIn(0, 255)
        canvas.drawPath(hintArrow, hintEdgePaint)

        hintPaint.alpha = (alpha * 225f).toInt().coerceIn(0, 255)
        hintPaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())
        canvas.drawText(text, left + radius * 2f + gap, baseline, hintPaint)

        val how = context.getString(
            if (toggle != null) R.string.reorder_hint_toggle else R.string.reorder_hint
        )
        hintPaint.alpha = (alpha * 150f).toInt().coerceIn(0, 255)
        canvas.drawText(
            ellipsise(hintPaint, how, left - contentLeft - 24f * scale), contentLeft, baseline, hintPaint
        )
        hintPaint.clearShadowLayer()

        val margin = 14f * scale
        hintBounds.set(left - margin, cy - radius - margin, contentRight + margin, cy + radius + margin)
    }

    private fun ellipsise(paint: Paint, text: String, available: Float): String {
        if (available <= 0f || paint.measureText(text) <= available) return text
        val room = available - paint.measureText(ELLIPSIS)
        if (room <= 0f) return ELLIPSIS
        val fits = paint.breakText(text, 0, text.length, true, room, null)
        return text.substring(0, fits).trimEnd() + ELLIPSIS
    }

    private fun approach(current: Float, target: Float, dt: Float, rate: Float): Float {
        if (current == target || dt <= 0f) return current
        val next = current + (target - current) * (1f - exp(-rate * dt))
        return if (abs(target - next) < 0.0008f) target else next
    }
}
