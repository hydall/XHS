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
import android.view.ViewConfiguration
import com.xhl.xmb.R
import com.xhl.xmb.model.XmbInfoRow
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The information page: the whole screen given over to a list of names and what
 * they say, the way the console shows what it is running on.
 *
 * It is not a menu. There is nothing in it to move a cursor over and nothing to
 * open, so the cross behind it has no business being on screen at all: while the
 * page is up the bar, the columns, the clock and the alphabet strip are taken
 * away, and what is behind the window — the wave, the wallpaper, whichever is
 * the background — is blurred and taken down, so the page is read off a surface
 * rather than off the moving picture the launcher usually is. Both happen over
 * the length of the fold, in either direction: nothing here appears or vanishes.
 *
 * What is drawn is the console's frame: two rules across the screen with the
 * title above the upper one, the hint of the way out below the lower one, and
 * the rows between them, names to the left of the middle and values to the
 * right. The rules are drawn from the middle out as the page arrives, which is
 * what gives it the width of the screen before there is anything written on it.
 *
 * The way out is back, in every form the launcher understands it: the gesture,
 * the key, a swipe back the way the page came in, or the hint itself.
 */
class XmbInfoScreen(
    private val context: Context,
    typeface: Typeface?,
    private val host: Host
) {

    interface Host {
        fun onInfoSound(kind: Int)
        fun onInfoInvalidate()

        /**
         * Asks for everything behind the window to be blurred, 0 to 1 of the
         * strongest blur there is. The answer says whether the platform took
         * it: where it did not — an older Android, or a device with window
         * blurs turned off — the page is the only thing separating the text
         * from the wave, and it carries a heavier scrim instead.
         */
        fun onInfoBlur(amount: Float): Boolean

        /** A link row was touched; the host opens the address. */
        fun onInfoLink(url: String)

        /** The confirm page was answered: true is the yes, false the no. */
        fun onInfoConfirm(accepted: Boolean)
    }

    private companion object {
        const val AXIS_NONE = 0
        const val AXIS_X = 1
        const val AXIS_Y = 2

        /** How far the page blurs what is behind it, of the strongest blur. */
        const val BLUR_STRENGTH = 0.85f

        /**
         * The blur is asked for in steps and not by the frame: every change is
         * a window attribute the window manager has to be told about, and sixty
         * of those a second buys nothing the eye can tell from eight.
         */
        const val BLUR_STEPS = 8f

        /** How much of the screen a swipe has to cover before the page is let go of. */
        const val DISMISS_FRACTION = 0.18f

        const val ELLIPSIS = "…"
    }

    // ---------------------------------------------------------------- state

    /** True from the moment the page is asked for until it is left. */
    var isOpen: Boolean = false
        private set

    /** How far in the page is: 0 gone, 1 all the way. */
    private var openPos = 0f

    /**
     * Whether the page owns the touches. It keeps them for the length of its
     * way out too, so the tap that dismissed it does not go on to open whatever
     * it happened to land on behind it.
     */
    val blocksInput: Boolean
        get() = isOpen || openPos > 0.2f

    /**
     * How much of the screen the page has taken over, eased. This is what the
     * cross behind it is faded and shrunk by, so the two movements are one.
     */
    val coverage: Float
        get() = openPos * openPos * (3f - 2f * openPos)

    private var title = ""
    private var glyph: String? = null
    private var rows: List<XmbInfoRow> = emptyList()

    /**
     * True while the page is asking a yes or no instead of showing rows: a
     * centred question with two buttons under it, see [confirm].
     */
    private var confirmMode = false
    private var confirmMessage = ""
    private var confirmYes = ""
    private var confirmNo = ""

    /** Which button the cursor is on: 0 the no, 1 the yes. */
    private var confirmChoice = 0

    /** Where the two buttons were painted, so touching one presses it. */
    private val noBounds = RectF()
    private val yesBounds = RectF()

    /** How far the rows are scrolled, for a page taller than the screen. */
    private var scroll = 0f
    private var scrollMax = 0f

    /** The step of the blur the host was last asked for, so it is asked once. */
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
    private var topLineY = 0f
    private var bottomLineY = 0f
    private var contentLeft = 0f
    private var contentRight = 0f

    // --------------------------------------------------------------- paints

    private val scrimPaint = Paint()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.typeface = typeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.typeface = typeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
        textAlign = Paint.Align.RIGHT
    }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.typeface = typeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.typeface = typeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
    }
    private val hintEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }

    /** The message of the confirm page, centred and wrapped. */
    private val messagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.typeface = typeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }

    /** The yes and no of the confirm page, the one under the cursor lit. */
    private val buttonPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.typeface = typeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }

    private val dst = RectF()

    /** The arrow of the way out, rebuilt where it is drawn. */
    private val hintArrow = Path()

    /** Where the hint of the way out was painted, so touching it takes it. */
    private val hintBounds = RectF()

    /**
     * Where each link's value was painted, so touching it opens the address.
     * Kept in step with the rows they came from, one rectangle to one link.
     */
    private val linkBounds = ArrayList<RectF>()
    private val linkUrls = ArrayList<String>()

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
                dragging = axis == AXIS_Y && scrollMax > 0f
                dragAnchor = scroll
                travelX = pastSlop(travelX)
                travelY = pastSlop(travelY)
            }
            if (axis == AXIS_X) {
                accX += travelX
                // Pushed back the way it came in, which is what a swipe back
                // means everywhere else in the launcher: out of a sub column,
                // out of the search, and here out of the page.
                if (-accX > viewWidth * DISMISS_FRACTION) close()
            } else {
                accY += travelY
                // Only a page too tall for the screen is scrolled at all; a
                // page that fits stays exactly where it was put.
                if (dragging) {
                    scroll = (dragAnchor + accY).coerceIn(0f, scrollMax)
                    host.onInfoInvalidate()
                }
            }
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (!isOpen) return true
            // The hint is the way out written down, so it is also the way out.
            if (confirmMode) {
                when {
                    yesBounds.contains(e.x, e.y) -> answerConfirm(true)
                    noBounds.contains(e.x, e.y) -> answerConfirm(false)
                    hintBounds.contains(e.x, e.y) -> answerConfirm(false)
                }
                return true
            }
            if (hintBounds.contains(e.x, e.y)) close()
            else {
                for (i in linkBounds.indices) {
                    if (linkBounds[i].contains(e.x, e.y)) {
                        val url = linkUrls.getOrNull(i) ?: continue
                        host.onInfoSound(XmbView.SOUND_LAUNCH)
                        host.onInfoLink(url)
                        close(playSound = false, immediate = true)
                        break
                    }
                }
            }
            return true
        }
    })

    // ------------------------------------------------------------ public API

    /**
     * Puts [rows] on screen under [title]. [glyph] is the icon of the row the
     * page was opened from, so the page is headed by the same thing that led
     * into it. A page with nothing to say is not opened at all.
     */
    fun open(title: String, glyph: String?, rows: List<XmbInfoRow>) {
        if (rows.isEmpty()) return
        confirmMode = false
        this.title = title
        this.glyph = glyph
        this.rows = rows
        scroll = 0f
        axis = AXIS_NONE
        dragging = false
        isOpen = true
        host.onInfoSound(XmbView.SOUND_ENTER)
        host.onInfoInvalidate()
    }

    /**
     * Puts a question on screen instead of rows: [message] centred, with a
     * [yes] and a [no] under it. The no is what the cursor stands on first,
     * since the yes is the thing that cannot be taken back.
     *
     * It is headed the same way the information page is, by [title] and the
     * [glyph] of the row that asked the question: the question is put in the
     * same frame as the page, so it is named in the same place too.
     */
    fun confirm(title: String, glyph: String?, message: String, yes: String, no: String) {
        confirmMode = true
        this.title = title
        this.glyph = glyph
        confirmMessage = message
        confirmYes = yes
        confirmNo = no
        confirmChoice = 0
        rows = emptyList()
        scroll = 0f
        axis = AXIS_NONE
        dragging = false
        isOpen = true
        host.onInfoSound(XmbView.SOUND_NOTICE)
        host.onInfoInvalidate()
    }

    /**
     * Leaves the page. Returns true when there was one to leave.
     *
     * [immediate] takes it off the screen where it stands instead of folding it
     * away, and hands the blur straight back: it is what the launcher going out
     * of sight uses, where there is no frame left to fold anything in.
     */
    fun close(playSound: Boolean = true, immediate: Boolean = false): Boolean {
        if (!isOpen && (!immediate || openPos <= 0f)) return false
        val was = isOpen
        isOpen = false
        dragging = false
        axis = AXIS_NONE
        if (immediate) {
            openPos = 0f
            rows = emptyList()
            confirmMode = false
            requestBlur()
        }
        if (was && playSound) host.onInfoSound(XmbView.SOUND_BACK)
        host.onInfoInvalidate()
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

    /**
     * The page has the navigation keys while it is up. There is nothing to move
     * a cursor over, so everything that is not the way out either scrolls a
     * page too tall for the screen or is swallowed: nothing behind the page may
     * move under a key meant for it. The confirm page is the one place there is
     * a cursor: left and right walk it between the two buttons.
     */
    fun handleKey(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_BACK,
        KeyEvent.KEYCODE_BUTTON_B -> {
            if (confirmMode) answerConfirm(false) else close()
            true
        }

        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_BUTTON_A -> {
            if (confirmMode) answerConfirm(confirmChoice == 1) else close()
            true
        }

        KeyEvent.KEYCODE_DPAD_LEFT -> {
            if (confirmMode) moveConfirm(-1) else close()
            true
        }

        KeyEvent.KEYCODE_DPAD_RIGHT -> {
            if (confirmMode) moveConfirm(1)
            true
        }

        KeyEvent.KEYCODE_DPAD_UP -> { scrollBy(-rowHeight * 2f); true }
        KeyEvent.KEYCODE_DPAD_DOWN -> { scrollBy(rowHeight * 2f); true }
        // Not ours, and not the cross's either while the page is up.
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
            host.onInfoInvalidate()
        }
    }

    private fun scrollBy(amount: Float) {
        if (scrollMax <= 0f) return
        scroll = (scroll + amount).coerceIn(0f, scrollMax)
        host.onInfoInvalidate()
    }

    /** Walks the confirm cursor to the other button, wrapping around. */
    private fun moveConfirm(delta: Int) {
        confirmChoice = (confirmChoice + delta).coerceIn(0, 1)
        host.onInfoSound(XmbView.SOUND_MOVE)
        host.onInfoInvalidate()
    }

    /** The confirm page was answered; the host is told and the page leaves. */
    private fun answerConfirm(accepted: Boolean) {
        if (!isOpen) return
        host.onInfoSound(if (accepted) XmbView.SOUND_ENTER else XmbView.SOUND_BACK)
        close(playSound = false, immediate = true)
        host.onInfoConfirm(accepted)
    }

    // ------------------------------------------------------------ animation

    /** Carries the fold one frame on. Returns true while it is still moving. */
    fun animate(step: Float): Boolean {
        val next = approach(openPos, if (isOpen) 1f else 0f, step, 13f)
        if (next == openPos) return false
        openPos = next
        requestBlur()
        // Nothing of the page is left on screen: the rows go with it, so a page
        // opened again never flashes what the last one held.
        if (openPos <= 0.004f && !isOpen) {
            if (rows.isNotEmpty()) rows = emptyList()
            confirmMode = false
        }
        return true
    }

    /** Asks the host for as much blur as the page has arrived, in steps. */
    private fun requestBlur() {
        val step = (openPos * BLUR_STRENGTH * BLUR_STEPS).roundToInt()
        if (step == blurStep) return
        blurStep = step
        blurTaken = host.onInfoBlur(step / BLUR_STEPS)
    }

    // -------------------------------------------------------------- drawing

    /** Draws the page over whatever is left of the cross behind it. */
    fun draw(canvas: Canvas) {
        if (openPos <= 0.004f || viewWidth <= 0 || viewHeight <= 0 ||
            (rows.isEmpty() && !confirmMode)
        ) {
            hintBounds.setEmpty()
            noBounds.setEmpty()
            yesBounds.setEmpty()
            return
        }
        measure()

        // What is behind the window is blurred where the platform will do it;
        // where it will not, this is the whole of the separation, so it goes
        // down further. Either way the page is read off something still.
        scrimPaint.color = Color.argb(
            (openPos * (if (blurTaken) 130f else 178f)).toInt().coerceIn(0, 255),
            0, 0, 0
        )
        canvas.drawRect(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat(), scrimPaint)

        drawRule(canvas, topLineY)
        drawRule(canvas, bottomLineY)
        // The head of the page is the same whichever is inside the frame: a
        // question is asked under the name of the row that asked it, the way
        // the information page is headed by the row it was opened from.
        drawTitle(canvas)
        if (confirmMode) drawConfirm(canvas) else drawRows(canvas)
        drawHint(canvas)
    }

    private fun measure() {
        padding = 40f * scale
        contentLeft = padding
        contentRight = viewWidth - padding - insetRight

        titlePaint.textSize = 20f * scale * textScale
        labelPaint.textSize = 19f * scale * textScale
        valuePaint.textSize = 19f * scale * textScale
        hintPaint.textSize = 16f * scale * textScale
        messagePaint.textSize = 22f * scale * textScale
        buttonPaint.textSize = 19f * scale * textScale
        rowHeight = valuePaint.textSize * 1.9f

        val headerHeight = max(titlePaint.textSize * 1.6f, 30f * scale)
        topLineY = insetTop + 24f * scale + headerHeight
        bottomLineY = viewHeight - insetBottom - 24f * scale - max(hintPaint.textSize * 2.4f, 40f * scale)

        val room = bottomLineY - topLineY - padding
        scrollMax = max(0f, rows.size * rowHeight - room)
        scroll = scroll.coerceIn(0f, scrollMax)
    }

    /**
     * One rule of the frame, drawn from the middle out as the page arrives: it
     * has the width of the screen before there is anything written on it, which
     * is how the console opens a page of its own.
     */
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
        val alpha = openPos
        val baseline = topLineY - titlePaint.textSize * 0.55f
        var left = contentLeft

        val cache = glyphCache
        val icon = glyph
        if (cache != null && icon != null) {
            val side = titlePaint.textSize * 1.5f * cache.overscan
            val cy = baseline - titlePaint.textSize * 0.34f
            dst.set(left, cy - side / 2f, left + side, cy + side / 2f)
            bitmapPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
            canvas.drawBitmap(cache.get(icon), null, dst, bitmapPaint)
            left += side + 10f * scale
        }

        titlePaint.alpha = (alpha * 240f).toInt().coerceIn(0, 255)
        titlePaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())
        canvas.drawText(
            ellipsise(titlePaint, title, contentRight - left),
            left,
            baseline,
            titlePaint
        )
    }

    /**
     * The rows, names to the left of the middle and values to the right of it.
     *
     * The two columns are measured off the widest name and the widest value and
     * then centred as one block, so the page is laid out around what is written
     * on it rather than around a place picked in advance — a translation twice
     * as long as the next one still meets its values in the middle.
     *
     * Each row arrives a moment after the one above it. The stagger is short
     * enough that the page reads as one thing settling rather than as a list
     * being filled in, and long enough that the eye is walked down it.
     */
    private fun drawRows(canvas: Canvas) {
        linkBounds.clear()
        linkUrls.clear()
        var widestLabel = 0f
        var widestValue = 0f
        for (row in rows) {
            widestLabel = max(widestLabel, labelPaint.measureText(row.label))
            widestValue = max(widestValue, valuePaint.measureText(row.value))
        }
        val gap = 20f * scale
        val available = contentRight - contentLeft
        // A block wider than the screen gives up the value column first: the
        // names are what the values are read against, so they are kept whole.
        val room = max(0f, available - gap)
        val labelWidth = min(widestLabel, room * 0.55f)
        val valueWidth = min(widestValue, room - labelWidth)
        val total = labelWidth + gap + valueWidth
        val start = contentLeft + max(0f, (available - total) / 2f)
        val labelRight = start + labelWidth
        val valueLeft = labelRight + gap

        val top = topLineY + padding
        val bottom = bottomLineY
        // A page that fits stands in the middle of its frame, the way the
        // console centres a handful of lines; one that does not starts at the
        // top and is scrolled.
        val height = rows.size * rowHeight
        val first = if (scrollMax > 0f) top - scroll else top + (bottom - top - height) / 2f

        val saved = canvas.save()
        canvas.clipRect(contentLeft, top - rowHeight * 0.5f, contentRight, bottom)
        for ((i, row) in rows.withIndex()) {
            val cy = first + rowHeight * (i + 0.5f)
            if (cy < top - rowHeight || cy > bottom + rowHeight) continue
            val arrival = ((openPos - 0.3f - i * 0.05f) / 0.45f).coerceIn(0f, 1f)
            if (arrival <= 0.004f) continue
            val eased = 1f - (1f - arrival) * (1f - arrival)
            val baseline = cy + valuePaint.textSize * 0.36f
            val shift = (1f - eased) * 16f * scale

            labelPaint.alpha = (eased * 165f).toInt().coerceIn(0, 255)
            labelPaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())
            canvas.drawText(
                ellipsise(labelPaint, row.label, labelWidth),
                labelRight - shift,
                baseline,
                labelPaint
            )

            val valueText = ellipsise(valuePaint, row.value, valueWidth)
            // A row with an address is a link: its value is drawn in the accent
            // colour with a rule under it, and its place is remembered so a
            // touch on it can open the address.
            if (row.url != null) {
                valuePaint.color = accent
                valuePaint.alpha = (eased * 240f).toInt().coerceIn(0, 255)
                valuePaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())
                canvas.drawText(valueText, valueLeft + shift, baseline, valuePaint)
                val vw = valuePaint.measureText(valueText)
                linkBounds.add(
                    RectF(
                        valueLeft + shift,
                        cy - rowHeight * 0.5f,
                        valueLeft + shift + vw + 8f * scale,
                        cy + rowHeight * 0.5f
                    )
                )
                linkUrls.add(row.url)
                valuePaint.color = Color.WHITE
            } else {
                valuePaint.alpha = (eased * 240f).toInt().coerceIn(0, 255)
                valuePaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())
                canvas.drawText(valueText, valueLeft + shift, baseline, valuePaint)
            }
        }
        canvas.restoreToCount(saved)
    }

    /**
     * The confirm page: the question written large in the middle of the frame,
     * with the yes and the no under it. The button the cursor is on is lit
     * rather than boxed, and the cursor starts on the no, since the yes is the
     * one that cannot be taken back.
     */
    private fun drawConfirm(canvas: Canvas) {
        val alpha = openPos
        val maxWidth = contentRight - contentLeft - padding * 2
        val lines = wrapText(messagePaint, confirmMessage, maxWidth)
        val lineHeight = messagePaint.textSize * 1.45f
        val messageBlockHeight = lines.size * lineHeight

        val btnPadding = 22f * scale
        val btnGap = 28f * scale
        val noWidth = buttonPaint.measureText(confirmNo) + btnPadding * 2
        val yesWidth = buttonPaint.measureText(confirmYes) + btnPadding * 2
        val btnHeight = buttonPaint.textSize * 1.9f
        val totalBtnWidth = noWidth + btnGap + yesWidth
        val btnLeft = viewWidth / 2f - totalBtnWidth / 2f

        val gap = 30f * scale
        val totalH = messageBlockHeight + gap + btnHeight
        val midY = (topLineY + bottomLineY) / 2f
        val top = midY - totalH / 2f

        messagePaint.alpha = (alpha * 235f).toInt().coerceIn(0, 255)
        messagePaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())
        for ((i, line) in lines.withIndex()) {
            val baseline = top + lineHeight * i + messagePaint.textSize * 0.8f
            canvas.drawText(line, viewWidth / 2f, baseline, messagePaint)
        }

        val btnTop = top + messageBlockHeight + gap
        val btnCenterY = btnTop + btnHeight / 2f
        val btnBaseline = btnCenterY + buttonPaint.textSize * 0.36f

        drawConfirmButton(
            canvas, confirmNo, btnLeft, btnTop, noWidth, btnHeight, btnBaseline,
            confirmChoice == 0, noBounds
        )
        drawConfirmButton(
            canvas, confirmYes, btnLeft + noWidth + btnGap, btnTop, yesWidth, btnHeight,
            btnBaseline, confirmChoice == 1, yesBounds
        )
    }

    /**
     * One button of the confirm page. Nothing is drawn around it: the one the
     * cursor is on is the one that glows, the same halo the name under the
     * cursor carries on the bar, so the page marks its choice the way the rest
     * of the launcher marks where it stands. The glow here does not breathe —
     * there are two words on the screen and one of them is lit, and a light
     * that came and went would read as something still arriving.
     */
    private fun drawConfirmButton(
        canvas: Canvas,
        text: String,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        baseline: Float,
        selected: Boolean,
        bounds: RectF
    ) {
        val alpha = openPos
        bounds.set(left, top, left + width, top + height)
        buttonPaint.color = if (selected) accent else Color.WHITE
        buttonPaint.alpha = (alpha * (if (selected) 245 else 170)).toInt().coerceIn(0, 255)
        if (selected) {
            buttonPaint.setShadowLayer(
                8f * scale,
                0f,
                0f,
                Color.argb((buttonPaint.alpha * 0.8f).toInt().coerceIn(0, 255), 255, 255, 255)
            )
        } else {
            buttonPaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())
        }
        canvas.drawText(text, left + width / 2f, baseline, buttonPaint)
        buttonPaint.clearShadowLayer()
    }

    /** Breaks [text] into lines no wider than [maxWidth], at word boundaries. */
    private fun wrapText(paint: Paint, text: String, maxWidth: Float): List<String> {
        if (maxWidth <= 0f || paint.measureText(text) <= maxWidth) return listOf(text)
        val words = text.split(' ')
        val lines = ArrayList<String>()
        var current = StringBuilder()
        for (word in words) {
            if (current.isEmpty()) {
                current.append(word)
            } else if (paint.measureText("$current $word") <= maxWidth) {
                current.append(' ').append(word)
            } else {
                lines.add(current.toString())
                current = StringBuilder(word)
            }
        }
        if (current.isNotEmpty() || lines.isEmpty()) lines.add(current.toString())
        return lines
    }

    /**
     * The way out, written under the lower rule: an arrow pointing back the way
     * the page came in, and the word for what it does. It is drawn where it can
     * be touched, since a hint that says how to leave may as well be the
     * leaving.
     */
    private fun drawHint(canvas: Canvas) {
        val alpha = openPos
        val text = context.getString(R.string.info_back)
        val radius = hintPaint.textSize * 0.52f
        val gap = 9f * scale
        val width = radius * 2f + gap + hintPaint.measureText(text)
        val cy = bottomLineY + max(hintPaint.textSize * 1.4f, 24f * scale)
        val left = contentRight - width

        // The arrow is given the room the circle had, so the hint sits where it
        // always sat: a shaft the width of that room with a head on its left.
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
        hintEdgePaint.setShadowLayer(4f * scale, 0f, 2f * scale, 0x99000000.toInt())
        canvas.drawPath(hintArrow, hintEdgePaint)
        hintEdgePaint.clearShadowLayer()

        hintPaint.alpha = (alpha * 225f).toInt().coerceIn(0, 255)
        hintPaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())
        canvas.drawText(text, left + radius * 2f + gap, cy + hintPaint.textSize * 0.36f, hintPaint)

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
}
