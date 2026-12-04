package com.xhl.xmb.ui

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.SystemClock
import android.text.format.DateFormat
import android.util.AttributeSet
import androidx.core.content.res.ResourcesCompat
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.xhl.xmb.R
import com.xhl.xmb.model.XmbAction
import com.xhl.xmb.model.XmbCategory
import com.xhl.xmb.model.XmbInfoRow
import com.xhl.xmb.model.XmbItem
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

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
        /**
         * The row was held down. The host answers by putting whatever can be
         * done to it in the panel, see [openPanel].
         */
        fun onLongPressItem(item: XmbItem, source: Rect)
        fun onSound(kind: Int)
        /** The clock in the corner was touched; the host opens the clock app. */
        fun onClockTapped(source: Rect)
        /** Everything installed that answers to the typed text, best match first. */
        fun onSearch(query: String): List<XmbItem>
        /** The search took over the screen: the host brings the keyboard up. */
        fun onSearchOpened()
        /** The search is leaving: the host puts the keyboard away. */
        fun onSearchClosed()
        /** The line being typed in was touched: the keyboard is asked for again. */
        fun onSearchKeyboard()

        /**
         * The information page asking for everything behind the window — the
         * wave, the wallpaper, whichever the background is — to be blurred by
         * [amount], 0 to 1 of the strongest blur there is. The answer says
         * whether the platform took it; see [XmbInfoScreen.Host.onInfoBlur].
         */
        fun onBackdropBlur(amount: Float): Boolean

        /** A link on the information page was touched; the host opens the address. */
        fun onInfoLink(url: String)

        /** The confirm page was answered: true is the yes, false the no. */
        fun onInfoConfirm(accepted: Boolean)
    }

    companion object {
        const val SOUND_MOVE = 0
        const val SOUND_ENTER = 1
        const val SOUND_BACK = 2
        const val SOUND_MOVE_DOWN = 3
        const val SOUND_LAUNCH = 4
        const val SOUND_NOTICE = 5
        const val SOUND_NOTICE_BACK = 6

        private const val AXIS_NONE = 0
        private const val AXIS_X = 1
        private const val AXIS_Y = 2

        private const val ELLIPSIS = "…"

        /**
         * Below this the release is the end of a drag and the column stops where
         * the finger left it; above it the column is thrown. A finger that was
         * brought to a stop before it lifted is well under this whatever it did
         * on the way, so stopping the list by hand keeps working exactly as it
         * did — the threshold is only here to tell a flick from a drift.
         */
        private const val FLING_MIN = 700f

        /** How long a thrown column stays willing to be thrown again, harder. */
        private const val FLING_STREAK_WINDOW = 700L

        /**
         * How quickly a coasting column loses its speed, per second. The whole
         * throw is worth roughly speed / this many rows, so a flick of twenty
         * rows a second carries about eight of them.
         */
        private const val FLING_DECAY = 2.6f

        /** The speed, in rows a second, a coast is not worth continuing below. */
        private const val FLING_STOP = 0.8f

        /** Shortest gap between two row ticks, so speed does not become a rattle. */
        private const val ROW_TICK_GAP = 45L

        /**
         * How long the alphabet strip stays out after the list stopped moving.
         * Long enough to be reached for, short enough not to sit on the wave.
         */
        private const val INDEX_HOLD = 1_500L

        /**
         * How long the name of a category takes to arrive under its icon, in
         * seconds. It is the one word that changes when the bar moves, so it is
         * worth seeing arrive — but the bar itself is at its next category in
         * about a tenth of a second, and a caption still fading in behind it
         * would read as lag rather than as movement.
         */
        private const val CATEGORY_LABEL_TIME = 0.16f

        /**
         * How much larger than its row box an icon of the icon set is drawn.
         *
         * An application icon fills its square edge to edge, a drawn glyph
         * stands alone inside it — the settings pack most of all, where the
         * symbol is short and wide with the wrench tucked in a corner. Every
         * glyph is fitted to one height by [GlyphCache], which settles the set
         * against itself; this is what the set as a whole is worth against a
         * row of names, and it is given to the icon alone: the row still lays
         * out on the box, so the text does not move.
         */
        private const val ITEM_GLYPH_SCALE = 1.06f

        /** How far past the last column the bar is pulled before the search opens. */
        private const val SEARCH_PULL = 0.45f

        /** How much of a dimmed row is left, see [XmbItem.dimmed]. */
        private const val DIMMED_ALPHA = 0.32f

        /** The clock styles, the same numbers the setting is stored as. */
        const val CLOCK_ORIGINAL = 1
        const val CLOCK_MODERN = 2
        const val CLOCK_PSP = 3

        /**
         * How many of the three bars of the PSP battery each charge is worth.
         * The console empties the icon a bar at a time and keeps the last one
         * for whatever is left, so anything still running shows at least one.
         */
        private const val BATTERY_TWO_BARS = 0.66f
        private const val BATTERY_ONE_BAR = 0.33f

        /** Below this the PSP battery is the red one that is about to give up. */
        private const val BATTERY_LOW = 0.12f
    }

    var callbacks: Callbacks? = null

    // ---------------------------------------------------------------- model

    private class SubLevel(
        val provider: () -> List<XmbItem>,
        var items: List<XmbItem>,
        start: Int = 0
    ) {
        var index = start
        // The column is already standing on its row when it unfolds: a setting
        // opens on the value it is set to, it does not scroll down to it.
        var pos = start.toFloat()
    }

    /**
     * A rectangle that can be tapped, rebuilt on every frame while the tap
     * control mode is on. [iconX] / [iconY] point at the icon the target was
     * built around, so a launch can zoom out of the row that was touched.
     */
    private class HitTarget(
        val bounds: RectF,
        val index: Int,
        val iconX: Float = 0f,
        val iconY: Float = 0f
    )

    private var categories: List<XmbCategory> = emptyList()
    private var catIndex = 0
    private var catPos = 0f
    private var catItemIndex = IntArray(0)
    private var catItemPos = FloatArray(0)

    private val levels = ArrayList<SubLevel>()
    private var targetDepth = 0
    private var depthPos = 0f

    private var initialised = false

    /**
     * Search over everything installed, in the shape the bar has room for.
     *
     * Where the user keeps the search category the search is that column and
     * nothing else: the bar stays where it is, the rows under the magnifier are
     * what answers to the query, and the only thing the column does differently
     * is write what is being typed beside its icon instead of its name, see
     * [columnSearch].
     *
     * Where the category is turned off there is no column to send the bar to, so
     * the search takes the screen instead: this is what back opens once there is
     * nothing left to close. [searchOpenPos] carries that cross fade — the root
     * menu leaves as the search arrives, and the search stays on screen while it
     * folds away.
     */
    private var searchOpen = false
    private var searchOpenPos = 0f
    private var searchQuery = ""
    private var searchItems: List<XmbItem> = emptyList()
    private var searchIndex = 0
    private var searchItemPos = 0f

    /**
     * The bar is standing in the search column, which is the whole of what the
     * search is when the user keeps that category: the keyboard came up as the
     * bar arrived and goes away again as it leaves, and what was typed goes with
     * it, so the column is always entered on the whole list.
     */
    private var columnSearch = false

    /**
     * The column the bar came from when it entered the search column, so going
     * back out of it returns there rather than to whatever column happens to sit
     * next to the search.
     *
     * Kept as an id and not as a place on the bar: an application installed
     * while the search is open rebuilds the bar under it.
     */
    private var searchReturn: String? = null

    /** Where a drag along the bar started, for the same reason. */
    private var dragFrom = 0

    private val categoryTargets = ArrayList<HitTarget>()
    private val itemTargets = ArrayList<HitTarget>()

    /**
     * Tap control mode.
     *
     * The cursor is no longer the only way in: a category is chosen by tapping
     * its icon and an item is opened by tapping its row. Because every row is a
     * target of its own, nothing is singled out any more — icons keep one size,
     * the selection halo is gone, and the labels are made readable against the
     * wave by a plain drop shadow instead.
     */
    var tapMode: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            panel.tapMode = value
            categoryTargets.clear()
            itemTargets.clear()
            invalidate()
        }

    /**
     * A sideways swipe moves the bar one column at most, however far the finger
     * travels: the bar still follows the finger, but only as far as the next
     * column either way, and a swipe inside a sub column is one step in or out.
     */
    var singleColumnSwipe: Boolean = false

    /** The sideways swipe under way has already made its one step. */
    private var gestureStepped = false

    /** True writes a label under every category, false only under the current one. */
    var allCategoryLabels: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            categoryLabelPos = 1f
            invalidate()
        }

    /**
     * How far the name of the current category has arrived: 0 the moment the
     * category changed, 1 once it is fully in place.
     *
     * Only the single name written under the cross point is animated. With a
     * label under every icon there is no swap to show — every name is already
     * on the bar — so the run is left finished there.
     */
    private var categoryLabelPos = 1f

    /** The name changed hands: it comes in again from below. */
    private fun startCategoryLabel() {
        if (allCategoryLabels) return
        categoryLabelPos = 0f
    }

    /**
     * The alphabet strip down the right edge.
     *
     * A jump list over a long column of applications: one entry per initial the
     * column actually uses, everything that does not start with a letter
     * gathered under a single hash at the top. Off unless it is asked for.
     *
     * It belongs to the scrolling and not to the screen: it comes out when the
     * column starts moving, stays out long enough to be reached for, and then
     * fades away again, so the bar is left alone the rest of the time.
     */
    var indexBar: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            indexScrubbing = false
            indexInset = 0f
            indexFade = 0f
            invalidate()
        }

    /** One entry of the strip: what is written, and the row it jumps to. */
    private class IndexEntry(val label: String, val hash: Boolean, val itemIndex: Int)

    private val indexEntries = ArrayList<IndexEntry>(28)
    /** The column the entries were read off, so they are only read once. */
    private var indexSource: List<XmbItem>? = null
    private val indexBounds = RectF()
    private var indexScrubbing = false
    /** The entry the finger is on, so running down the strip is heard once a letter. */
    private var indexAt = -1
    /**
     * What the strip takes off the right edge, so no label runs under it. It is
     * kept for as long as the column could show a strip at all, fade or no fade:
     * a name that reflowed every time the strip came and went would be worse
     * than a name that is a letter shorter throughout.
     */
    private var indexInset = 0f
    /** How far out the strip is: 0 gone, 1 fully there. */
    private var indexFade = 0f
    /** When the column last moved, which is what the strip comes out for. */
    private var indexAwake = -INDEX_HOLD
    private var indexFadeRunning = false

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
    private var categoryItemGap = 0f
    private var categoryLabelSize = 0f
    private var textLeft = 0f
    private var insetTop = 0f
    private var insetRight = 0f
    /** How much of the bottom the keyboard takes, so search results stay above it. */
    private var insetBottom = 0f
    /** The top edge told apart: what the bars take on their own, and what a cutout takes. */
    private var barTop = 0f
    private var cutoutTop = 0f
    /** The stretch of the width the cutout stands over, in this view's own pixels. */
    private var cutoutLeft = 0f
    private var cutoutRight = 0f
    private var textSizePreference = 100
    private var iconSizePreference = 100
    private var appIconMode = IconCache.MODE_SQUARE
    private var categoryVerticalOffset = 0
    private var itemHorizontalOffset = 0
    private var itemOffsetX = 0f

    private var glyphCache: GlyphCache? = null
    /** Colour of the glass the glyphs are cut from, see [setGlassTint]. */
    private var glassTint: Int = Color.WHITE
    private var iconCache: IconCache? = null
    private var glowBitmap: Bitmap? = null

    // --------------------------------------------------------------- paints

    /** The console font shipped in res/font, falling back to sans-serif-light. */
    private val uiTypeface: Typeface? = try {
        ResourcesCompat.getFont(context, R.font.xmb)
    } catch (t: Throwable) {
        null
    }

    /**
     * The option panel, drawn over everything else while it is up. It is fed
     * either by holding a row down or by a row whose whole purpose is to be one
     * of a handful of values, see [XmbAction.Options].
     */
    private val panel = XmbPanel(context, uiTypeface, object : XmbPanel.Host {
        override fun onPanelSound(kind: Int) {
            callbacks?.onSound(kind)
        }

        override fun onPanelHaptic() = haptic()

        override fun onPanelInvalidate() = invalidate()

        override fun onPanelPick(item: XmbItem, source: Rect) = pickFromPanel(item, source)
    })

    /**
     * The information page, drawn over everything and instead of everything:
     * while it is up the cross is faded away rather than dimmed, see [onDraw].
     */
    private val info = XmbInfoScreen(context, uiTypeface, object : XmbInfoScreen.Host {
        override fun onInfoSound(kind: Int) {
            callbacks?.onSound(kind)
        }

        override fun onInfoInvalidate() = invalidate()

        override fun onInfoBlur(amount: Float): Boolean =
            callbacks?.onBackdropBlur(amount) ?: false

        override fun onInfoLink(url: String) {
            callbacks?.onInfoLink(url)
        }

        override fun onInfoConfirm(accepted: Boolean) {
            callbacks?.onInfoConfirm(accepted)
        }
    })

    /**
     * The page a list is put in order on by dragging, drawn instead of the cross
     * the way the information page is.
     */
    private val reorder = XmbReorderScreen(context, uiTypeface, object : XmbReorderScreen.Host {
        override fun onReorderSound(kind: Int) {
            callbacks?.onSound(kind)
        }

        override fun onReorderHaptic() = haptic()

        override fun onReorderInvalidate() = invalidate()

        override fun onReorderBlur(amount: Float): Boolean =
            callbacks?.onBackdropBlur(amount) ?: false

        override fun onReorderDrawIcon(
            canvas: Canvas, item: XmbItem, cx: Float, cy: Float, size: Float, alpha: Float
        ) = drawItemIcon(canvas, item, cx, cy, size, alpha)
    })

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
    private val sliderTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = uiTypeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
    }
    private val categoryLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = uiTypeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = uiTypeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
    }
    private val indexPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = uiTypeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
    }
    private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = uiTypeface ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        color = Color.WHITE
        textAlign = Paint.Align.RIGHT
    }
    private val clockPanelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        alpha = 52
    }
    private val clockPanelEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x88FFFFFF.toInt()
    }
    private val submenuArrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
    }

    private val dst = RectF()
    private val clockPanelPath = Path()
    private val submenuArrowPath = Path()

    /** Scratch buffer of the lines one label was folded into, see [wrapText]. */
    private val wrapped = ArrayList<String>(2)

    // ------------------------------------------------------------ animation

    private var lastFrame = 0L
    private var marqueeStart = 0L
    private var marqueeRunning = false
    private var selectionGlowRunning = false
    private var searchCaretRunning = false
    private var selectedItemSince = SystemClock.uptimeMillis()

    var showClock: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    /** One of [CLOCK_ORIGINAL], [CLOCK_MODERN], [CLOCK_PSP]. */
    var clockStyle: Int = CLOCK_ORIGINAL
        set(value) {
            field = value
            invalidate()
        }

    private var clockTime = ""
    private var clockDate = ""
    private var originalClockText = ""
    private var pspClockText = ""
    private var clockStamp = 0L

    /**
     * What the battery looked like when it was last asked after, see
     * [readBattery]. The PSP line is the only thing that wants it, so it is
     * only ever read while that one is up.
     */
    private var batteryPresent = false
    private var batteryLevel = 1f
    private var batteryStamp = 0L

    /** Where the clock was last painted, so it can be touched to open the clock app. */
    private val clockBounds = RectF()

    // ---------------------------------------------------------------- input

    private var axis = AXIS_NONE
    /** How far the finger has travelled since it went down, along each axis. */
    private var accX = 0f
    private var accY = 0f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    /**
     * A gesture that carries the bar rather than nudging it.
     *
     * While it lasts the column is drawn at [dragAnchor] plus however far the
     * finger has moved, measured in rows: the list travels exactly as far as the
     * finger does, and the cursor is simply whichever row that leaves on the
     * cross point. The gesture is only a drag where dragging means something —
     * a sideways swipe inside a sub column is a step back out, not a bar to be
     * pulled along — so [dragging] is what tells the two apart.
     */
    private var dragging = false
    private var dragAnchor = 0f

    /**
     * The coast after a flick, in rows a second.
     *
     * The column leaves the finger at the speed the finger had and loses it
     * smoothly, so a throw carries on from the drag instead of handing over to
     * some pace of its own. Integrated a frame at a time in [onDraw], like every
     * other movement here.
     */
    private var glideVelocity = 0f
    /** Which way the last flick went, for recognising the next one as another. */
    private var flingDirection = 0
    /** Flicks in a row, each one throwing the column further than the last. */
    private var flingStreak = 0
    private var flingStamp = 0L
    /** The gesture began on a coasting column, so its tap only stops the coast. */
    private var caughtGlide = false
    private var lastRowTick = 0L
    private var editingSlider: XmbAction.Slider? = null

    private val gesture = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {

        override fun onDown(e: MotionEvent): Boolean {
            // A finger on a coasting column catches it, wherever between two rows
            // it happens to be; that touch is spent on the catching.
            caughtGlide = glideVelocity != 0f
            stopGlide()
            axis = AXIS_NONE
            accX = 0f
            accY = 0f
            dragging = false
            gestureStepped = false
            return true
        }

        override fun onScroll(
            e1: MotionEvent?,
            e2: MotionEvent,
            distanceX: Float,
            distanceY: Float
        ): Boolean {
            var travelX = distanceX
            var travelY = distanceY
            if (axis == AXIS_NONE) {
                val start = e1 ?: return true
                val dx = abs(e2.x - start.x)
                val dy = abs(e2.y - start.y)
                if (max(dx, dy) < touchSlop) return true
                axis = if (dx > dy) AXIS_X else AXIS_Y
                beginDrag()
                // The first report covers everything since the finger went down,
                // the slop it had to cross included. That part only bought the
                // gesture its name; it is not travel the bar makes, and counted
                // in it would have the column twitch the moment it is noticed.
                travelX = pastSlop(travelX)
                travelY = pastSlop(travelY)
            }
            if (axis == AXIS_X) {
                if (editingSlider != null) {
                    setSliderFromX(e2.x)
                    return true
                }
                accX += travelX
                if (dragging) dragBar() else stepBar()
            } else {
                accY += travelY
                if (dragging) dragColumn()
            }
            return true
        }

        override fun onFling(
            e1: MotionEvent?,
            e2: MotionEvent,
            velocityX: Float,
            velocityY: Float
        ): Boolean {
            // Only a column being dragged can be thrown: a sideways swipe is a
            // move of its own, and a locked column has nowhere to go.
            if (axis != AXIS_Y || !dragging) return false
            flingColumn(velocityY)
            return true
        }

        // With swipe control a tap anywhere on the screen opens whatever sits on
        // the cross point; the cursor is moved with swipes, never by aiming at a
        // row. With tap control the tap goes to what is under the finger.
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            // The clock owns its corner in both modes: touching it opens the
            // clock application instead of whatever the bar is pointing at.
            if (showClock && clockBounds.contains(e.x, e.y)) {
                callbacks?.onSound(SOUND_LAUNCH)
                callbacks?.onClockTapped(
                    Rect(
                        clockBounds.left.toInt(),
                        clockBounds.top.toInt(),
                        clockBounds.right.toInt(),
                        clockBounds.bottom.toInt()
                    )
                )
                return true
            }
            // The line being typed in owns the top of the search, in both
            // control modes: touching it is how the keyboard is called back
            // when the system decided not to put it up. In the column the line
            // starts where the names of the rows do, so the icons of the bar
            // left of it are still the bar and are touched as such.
            if (searchOpen && e.y < barY + catIconSel) {
                callbacks?.onSearchKeyboard()
                return true
            }
            if (columnSearch && e.y < barY + catIconSel &&
                e.x > columnX(0f) + itemOffsetX + textLeft
            ) {
                callbacks?.onSearchKeyboard()
                return true
            }
            // Stopping a list that is still coasting is all that touch was for.
            // Opening whatever it happened to stop on is never what was meant.
            if (caughtGlide) return true
            // With swipes the bar is not aimed at, but its own current icon
            // still answers where it leads somewhere: All applications, while
            // the bar has no search column, opens the search.
            if (!tapMode && onCurrentCategoryIcon(e.x, e.y) &&
                categories.getOrNull(catIndex)?.opensSearch == true
            ) {
                openSearch()
                return true
            }
            if (tapMode) tapAt(e.x, e.y) else activateSelected()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            if (tapMode) {
                val target = itemTargets.firstOrNull { it.bounds.contains(e.x, e.y) } ?: return
                val item = activeItems().getOrNull(target.index) ?: return
                callbacks?.onLongPressItem(item, iconRect(target.iconX, target.iconY))
                return
            }
            val item = activeItems().getOrNull(activeIndex()) ?: return
            callbacks?.onLongPressItem(item, selectedIconRect())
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
        // An application appearing or leaving changes what the search found.
        if (searchOpen) refreshSearchItems()
        // The search column is rebuilt with the rest of the bar and comes back
        // holding everything installed, so what the query found is written into
        // it again — under the cursor the user left there.
        if (columnSearch) refreshSearchColumn(keepCursor = true)
        // The category itself may have been turned off while the bar stood in
        // it, in which case the keyboard has nothing left to type into.
        syncSearchColumn(catIndex)
        resetSelectionTimer()
        invalidate()
    }

    /**
     * Jumps straight to a column, used once when the launcher starts.
     *
     * With [animate] the bar travels there instead of being already there, which
     * is what the favourite column asked for from an open launcher wants: the
     * user sees where the bar went rather than finding it somewhere else.
     */
    fun selectCategoryById(id: String, animate: Boolean = false): Boolean {
        val index = categories.indexOfFirst { it.id == id }
        if (index < 0) return false
        // Already there, and standing still: there is nothing to jump to.
        if (index == catIndex && catPos == index.toFloat()) return false
        val from = catIndex
        catIndex = index
        if (animate) {
            callbacks?.onSound(SOUND_MOVE)
            resetMarquee()
            startCategoryLabel()
        } else {
            catPos = index.toFloat()
        }
        resetSelectionTimer()
        invalidate()
        // The favourite column can be the search, and this is how it is entered:
        // with the phone, or with a Home asked for at home. Put on it rather
        // than seen travelling to it, the launcher has just started: there is no
        // column it came from, so back out of it takes the neighbour.
        syncSearchColumn(if (animate) from else index)
        return true
    }

    /** Re-reads the whole menu tree, keeping the open columns in place. */
    fun rebuild() {
        callbacks?.onRequestCategories()?.let { setCategories(it) }
        refreshOpenMenus()
    }

    /**
     * Writes every open sub column again from the provider it was opened with,
     * without touching the bar itself. This is what an application list that
     * changed under an open menu — something was installed, or removed — is
     * carried into: the column the user is looking at is one of those.
     */
    fun refreshOpenMenus() {
        for (level in levels) {
            // The cursor belongs to the row, not to its place in the column: a
            // menu that reorders itself keeps pointing at what the user picked.
            val selected = level.items.getOrNull(level.index)?.id
            level.items = level.provider()
            val moved = if (selected == null) -1 else level.items.indexOfFirst { it.id == selected }
            level.index = (if (moved >= 0) moved else level.index)
                .coerceIn(0, max(0, level.items.size - 1))
            level.pos = min(level.pos, max(0f, level.items.size - 1f))
        }
        invalidate()
    }

    /** Tints the selection halo with the current theme colour. */
    fun setAccent(color: Int) {
        glowPaint.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
        panel.setAccent(color)
        info.setAccent(color)
        reorder.setAccent(color)
        invalidate()
    }

    /**
     * The colour the category and menu icons are made of glass in: what the
     * wave behind them is showing, so the icons look like panes lit by it
     * rather than like white stickers laid on top.
     *
     * The colour is baked into the bitmaps, so a change means a new cache. An
     * application keeps its own artwork — unless its icons are being drawn as
     * glass too, which is cut out of the same colour; that cache is not thrown
     * away but told the new colour, and every icon goes on being drawn in the
     * old one until it has been cut again.
     */
    fun setGlassTint(color: Int) {
        if (glassTint == color) return
        glassTint = color
        iconCache?.tint = color
        val size = glyphCache?.renderSize ?: return
        glyphCache?.clear()
        glyphCache = GlyphCache(context, size, color)
        syncOverlays()
        invalidate()
    }

    fun setInsets(top: Float, right: Float, bottom: Float) {
        insetTop = top
        insetRight = right
        insetBottom = bottom
        syncOverlays()
        invalidate()
    }

    /**
     * The top edge in detail, for whatever has to be finer than [setInsets]:
     * the bars on their own, and the cutout together with the stretch of the
     * width it stands over. [setInsets] hands out the two of them rolled into
     * one number, which is right for everything laid out across the whole
     * width and wrong for anything that only holds one corner of the edge.
     */
    fun setTopEdge(bars: Float, cutout: Float, cutoutFrom: Float, cutoutTo: Float) {
        barTop = bars
        cutoutTop = cutout
        cutoutLeft = cutoutFrom
        cutoutRight = cutoutTo
        invalidate()
    }

    /**
     * How much of the top edge is really taken over the stretch between [left]
     * and [right]. The bars take the whole width while they are up and nothing
     * at all once they are hidden — which is what fullscreen does to them — and
     * a cutout only counts where the cutout actually is, so a notch out in the
     * middle of the edge leaves the corners beside it free.
     */
    private fun topEdgeOver(left: Float, right: Float): Float {
        val underCutout = cutoutTop > 0f && cutoutLeft < right && cutoutRight > left
        return max(barTop, if (underCutout) cutoutTop else 0f)
    }

    /**
     * The panel and the information page are laid out from the same numbers the
     * cross is, so they follow the text size, the insets and the shape of the
     * screen without keeping a copy of any of them.
     */
    private fun syncOverlays() {
        val textScale = textSizePreference / 100f
        panel.setMetrics(width, height, scale, textScale, insetTop, insetRight, insetBottom)
        panel.setGlyphCache(glyphCache)
        info.setMetrics(width, height, scale, textScale, insetTop, insetRight, insetBottom)
        info.setGlyphCache(glyphCache)
        reorder.setMetrics(width, height, scale, textScale, insetTop, insetRight, insetBottom)
        reorder.setGlyphCache(glyphCache)
    }

    // ---------------------------------------------------------------- panel

    val isPanelOpen: Boolean
        get() = panel.isOpen

    /** Takes the panel away without asking, used when the launcher is left. */
    fun closePanel(playSound: Boolean = true): Boolean = panel.close(playSound)

    /**
     * Puts [entries] in the panel under [title]. Every entry is an ordinary
     * row: a [XmbAction.Command] changes something and the menu is read again
     * behind the panel, a [XmbAction.Launch] opens something and the panel goes
     * with it. Anything else simply dismisses the panel.
     */
    fun openPanel(title: String, entries: List<XmbItem>) {
        if (entries.isEmpty()) return
        stopGlide()
        stopEditingSlider()
        panel.open(title, entries)
        invalidate()
    }

    // ----------------------------------------------------- information page

    val isInfoOpen: Boolean
        get() = info.isOpen

    /**
     * Takes the information page away, used when the launcher is left. It goes
     * where it stands rather than folding away: there is nobody watching the
     * fold, and the blur it asked for has to be handed back before the window
     * is laid out again for whatever comes next.
     */
    fun closeInfo(playSound: Boolean = true): Boolean =
        info.close(playSound, immediate = !playSound)

    /** Takes the reorder page away, used when the launcher is left. */
    fun closeReorder(playSound: Boolean = true): Boolean =
        reorder.close(playSound, immediate = !playSound)

    /**
     * Gives the whole screen over to the rows of [action] to be put in order by
     * dragging, and picked in or out where the action can do that. The menu
     * behind is read again after every change, so it shows what was done.
     */
    private fun openReorder(title: String, glyph: String?, action: XmbAction.Reorder) {
        stopGlide()
        stopEditingSlider()
        panel.close(playSound = false)
        val toggle = action.toggle
        reorder.open(
            title, glyph, action.provider,
            commit = { ids ->
                action.commit(ids)
                rebuild()
            },
            toggle = if (toggle == null) null else { id ->
                toggle(id)
                rebuild()
            }
        )
        invalidate()
    }

    /**
     * Gives the whole screen over to [rows] under [title]. What is behind it —
     * the cross, and the wave or wallpaper below the window — is faded away and
     * blurred while it is up; see [XmbInfoScreen].
     */
    private fun openInfo(title: String, glyph: String?, rows: List<XmbInfoRow>) {
        if (rows.isEmpty()) return
        stopGlide()
        stopEditingSlider()
        panel.close(playSound = false)
        info.open(title, glyph, rows)
        invalidate()
    }

    /**
     * Puts a question on screen instead of the cross, in the same page the
     * information uses: [message] centred with a [yes] and a [no] under it,
     * headed by [title] and [glyph] the way that page is headed by the row it
     * was opened from.
     */
    fun openConfirm(title: String, glyph: String?, message: String, yes: String, no: String) {
        stopGlide()
        stopEditingSlider()
        panel.close(playSound = false)
        info.confirm(title, glyph, message, yes, no)
        invalidate()
    }

    private fun pickFromPanel(item: XmbItem, source: Rect) {
        when (val action = item.action) {
            is XmbAction.Command -> {
                callbacks?.onSound(SOUND_ENTER)
                panel.close(playSound = false)
                action.perform()
                rebuild()
            }

            is XmbAction.Launch -> {
                panel.close(playSound = false)
                action.start(source)
            }

            else -> panel.close()
        }
        invalidate()
    }

    /**
     * The four numbers the layout is built from. This is read again on every
     * resume, so an unchanged set has to be a no-op: laying the view out afresh
     * throws the icon cache away, and every icon would visibly reload.
     */
    fun setLayoutPreferences(textSize: Int, iconSize: Int, categoryOffset: Int, itemOffset: Int) {
        val text = textSize.coerceIn(70, 140)
        val icon = iconSize.coerceIn(70, 140)
        val category = categoryOffset.coerceIn(-120, 120)
        val item = itemOffset.coerceIn(-120, 120)
        if (text == textSizePreference && icon == iconSizePreference &&
            category == categoryVerticalOffset && item == itemHorizontalOffset
        ) {
            return
        }
        textSizePreference = text
        iconSizePreference = icon
        categoryVerticalOffset = category
        itemHorizontalOffset = item
        updateLayout()
        invalidate()
    }

    /** Applies the chosen presentation to installed application icons only. */
    fun setAppIconMode(mode: Int) {
        val next = mode.coerceIn(IconCache.MODE_WIDE, IconCache.MODE_GLASS)
        if (next == appIconMode) return
        appIconMode = next
        // The style decides both what is rasterised and how wide a row is.
        updateLayout()
        invalidate()
    }

    /**
     * Leaves a slider that was being dragged. The menu is read again on the way
     * out, so a row that writes its value under its name shows the value the
     * slider was actually left at.
     */
    private fun stopEditingSlider() {
        if (editingSlider == null) return
        editingSlider = null
        rebuild()
    }

    /**
     * Collapses every open sub column, used when Home is pressed again.
     * Returns true when there actually was something to fold away, so the host
     * can tell a Home press that came back from an app from one asking for
     * more while the launcher is already the thing on screen.
     */
    fun resetToRoot(): Boolean {
        stopGlide()
        // The page is over everything, so it is the first thing Home takes away.
        if (info.close()) return true
        if (reorder.close()) return true
        // The panel is the innermost thing left, so it is the next to go.
        if (panel.close()) return true
        val hadSlider = editingSlider != null
        stopEditingSlider()
        if (targetDepth != 0) {
            targetDepth = 0
            resetMarquee()
            invalidate()
            return true
        }
        return hadSlider
    }

    // --------------------------------------------------------------- search

    /** True while the keyboard belongs to the search, whichever shape it has. */
    val isSearchOpen: Boolean
        get() = searchOpen || columnSearch

    /** Whether a touch landed on the icon of the current column, with nothing open below it. */
    private fun onCurrentCategoryIcon(x: Float, y: Float): Boolean {
        if (targetDepth != 0 || searchOpen || catIndex !in categories.indices) return false
        val cx = columnX(catIndex - catPos) + itemOffsetX
        return abs(x - cx) < catSpacing / 2f && abs(y - barY) < catIconSel * 0.8f
    }

    /** Where the search sits on the bar, or -1 while the bar has no such column. */
    private fun searchCategoryIndex(): Int = categories.indexOfFirst { it.search }

    /**
     * The search was asked for inside All applications: that column itself is
     * then the search, its own rows filtered by what is typed, instead of the
     * search taking the screen. It ends as soon as the bar leaves the column.
     */
    private var searchInApps = false

    /** The column of All applications that leads into the search, or -1. */
    private fun appsSearchIndex(): Int = categories.indexOfFirst { it.opensSearch }

    /**
     * The column the search is typed into right now, or would be: the search
     * column where the bar has one, otherwise All applications while the search
     * was asked for in it.
     */
    private fun searchHostIndex(): Int {
        val column = searchCategoryIndex()
        if (column >= 0) return column
        return if (searchInApps) appsSearchIndex() else -1
    }

    /**
     * Asks for the search, from wherever it was asked for: the back gesture at
     * the root of the menu, Home asked of the launcher whose favourite column
     * this is.
     *
     * With a search column on the bar the bar simply travels there — the search
     * is a category and is entered like one. Without it there is nowhere to send
     * the bar, so the search takes the screen instead.
     */
    fun openSearch() {
        var column = searchCategoryIndex()
        if (column < 0) {
            // No search column: the search is typed into All applications, the
            // list it would search anyway. Only a bar with neither falls back
            // to the search that takes the screen.
            column = appsSearchIndex()
            if (column < 0) {
                openSearchOverlay()
                return
            }
            searchInApps = true
        }
        if (columnSearch && catIndex == column && targetDepth == 0) {
            callbacks?.onSearchKeyboard()
            return
        }
        stopGlide()
        stopEditingSlider()
        val from = catIndex
        targetDepth = 0
        if (column != catIndex) {
            jumpCategory(column)
            callbacks?.onSound(SOUND_MOVE)
        }
        syncSearchColumn(from)
        invalidate()
    }

    /**
     * Takes the screen over with the search, empty query first: the search of a
     * bar that has no column for it, drawn instead of the menu over whatever
     * column the bar was left standing on.
     */
    private fun openSearchOverlay() {
        if (searchOpen) return
        stopGlide()
        stopEditingSlider()
        targetDepth = 0
        searchOpen = true
        searchQuery = ""
        searchIndex = 0
        searchItemPos = 0f
        refreshSearchItems()
        callbacks?.onSound(SOUND_ENTER)
        callbacks?.onSearchOpened()
        resetMarquee()
        invalidate()
    }

    /**
     * Leaves the search that took the screen. What was found stays on screen
     * while the column folds away, so it is the last thing to go rather than
     * blinking out at once, and the menu comes back on the column it left.
     *
     * The search that lives in a column is not closed but left, see [goBack]:
     * there is nothing over the menu to take away.
     */
    fun closeSearch(playSound: Boolean = true): Boolean {
        if (!searchOpen) return false
        stopGlide()
        searchOpen = false
        if (playSound) callbacks?.onSound(SOUND_BACK)
        callbacks?.onSearchClosed()
        resetMarquee()
        invalidate()
        return true
    }

    /**
     * Takes the bar off the search column, on to the column it came from — kept
     * by name, so an application installed while the search was open cannot send
     * the bar somewhere else — or on to the neighbour when there is nothing to
     * return to. False when the bar is not standing there, or when the search is
     * the whole of the bar and there is nowhere to step to.
     */
    private fun leaveSearchColumn(): Boolean {
        val column = searchHostIndex()
        if (column < 0 || catIndex != column) return false
        // Searching inside All applications is left where it is: the column
        // simply goes back to being the whole list.
        if (!categories[column].search) {
            searchInApps = false
            syncSearchColumn()
            return true
        }
        val back = searchReturn?.let { id -> categories.indexOfFirst { it.id == id } } ?: -1
        val target = if (back >= 0) back else column - 1
        if (target !in categories.indices) return false
        jumpCategory(target)
        syncSearchColumn()
        return true
    }

    /**
     * Hands the keyboard to the bar, or takes it back: standing in the search
     * column is the search, so the keyboard comes up as the bar arrives there
     * and goes away as it leaves. [from] is the column the bar came from, which
     * is where going back out of the search returns it to.
     *
     * Everything the bar can move by ends here — a swipe, a key, a tap on the
     * icon, the drag once the finger has left the screen — so the keyboard is
     * never up over a column that is not the search.
     */
    private fun syncSearchColumn(from: Int = -1) {
        val host = searchHostIndex()
        val wanted = !searchOpen && targetDepth == 0 && host >= 0 && catIndex == host
        // Searching in All applications lasts as long as the bar stays there.
        if (!wanted) searchInApps = false
        if (wanted == columnSearch) return
        columnSearch = wanted
        // Entered on the whole list and left with nothing typed: the query
        // belongs to the visit, not to the column.
        searchQuery = ""
        searchReturn =
            if (wanted) categories.getOrNull(from)?.takeIf { !it.search }?.id else null
        refreshSearchColumn(keepCursor = false)
        if (wanted) callbacks?.onSearchOpened() else callbacks?.onSearchClosed()
        resetMarquee()
        invalidate()
    }

    /**
     * Writes what the query found into the search column itself, so everything
     * that draws a column, scrolls one or opens a row of one goes on doing
     * exactly that: as a column of the bar the search is its rows and nothing
     * else. [keepCursor] is for the bar being rebuilt under an open search,
     * where the row the user is on is not to be lost.
     */
    private fun refreshSearchColumn(keepCursor: Boolean) {
        val column = if (columnSearch) searchHostIndex()
            else searchCategoryIndex().takeIf { it >= 0 } ?: appsSearchIndex()
        if (column < 0) return
        val was = categories[column]
        val standingOn = was.items.getOrNull(catItemIndex.getOrNull(column) ?: 0)?.id
        val items = callbacks?.onSearch(searchQuery).orEmpty()
        categories = categories.toMutableList().also {
            it[column] = XmbCategory(was.id, was.label, was.glyph, items, was.search, was.opensSearch)
        }
        if (column !in catItemIndex.indices) return
        if (keepCursor) {
            // The cursor belongs to the row the user is on, not to its place in
            // a list that has just been written again under it.
            val moved = items.indexOfFirst { it.id == standingOn }
            catItemIndex[column] =
                (if (moved >= 0) moved else catItemIndex[column]).coerceIn(0, max(0, items.size - 1))
            catItemPos[column] = min(catItemPos[column], max(0f, items.size - 1f))
        } else {
            // Another query is another list, ordered by how well it answers: the
            // cursor goes back to the best match rather than staying on whatever
            // row number it happened to be on.
            catItemIndex[column] = 0
            catItemPos[column] = 0f
        }
    }

    /**
     * The launcher is leaving the screen: whichever search had the keyboard
     * gives it back. The bar is left standing where it is — coming home to the
     * search column is coming home to the search, and [resumeSearch] asks for
     * the keyboard again there.
     */
    fun suspendSearch() {
        closeSearch(playSound = false)
        searchInApps = false
        if (!columnSearch) return
        columnSearch = false
        searchQuery = ""
        searchReturn = null
        refreshSearchColumn(keepCursor = false)
        callbacks?.onSearchClosed()
        invalidate()
    }

    /** Back on screen: a bar standing in the search column is the search again. */
    fun resumeSearch() = syncSearchColumn(catIndex)

    /**
     * Sends the bar to a column it was not stepped to: into the search and back
     * out of it.
     *
     * It travels rather than being put there, as the bar always does here — the
     * point of going back out of the search is seeing the bar arrive at the
     * column it was entered from, rather than finding it there.
     */
    private fun jumpCategory(index: Int) {
        if (index !in categories.indices || index == catIndex) return
        catIndex = index
        resetSelectionTimer()
        startCategoryLabel()
    }

    /** The text typed so far; the host feeds it in from the keyboard. */
    fun setSearchQuery(query: String) {
        if (query == searchQuery) return
        when {
            searchOpen -> {
                searchQuery = query
                searchIndex = 0
                refreshSearchItems()
            }

            columnSearch -> {
                searchQuery = query
                refreshSearchColumn(keepCursor = false)
            }

            else -> return
        }
        resetMarquee()
        invalidate()
    }

    /** Opens whatever the column is pointing at, used by the keyboard's Go key. */
    fun openSelected() {
        activateSelected()
    }

    private fun refreshSearchItems() {
        searchItems = callbacks?.onSearch(searchQuery).orEmpty()
        searchIndex = searchIndex.coerceIn(0, max(0, searchItems.size - 1))
    }

    /**
     * Back, from wherever it is asked: it folds one column away, and once there
     * is nothing left to fold it asks for the search over everything installed —
     * taking the bar to the search column, or taking the screen where there is
     * no such column. Asking again from there leaves the search, since the
     * search is then what back has to go back out of, and the bar comes back out
     * on the column it was asked from.
     */
    fun backOrSearch() {
        if (goBack()) return
        openSearch()
    }

    fun goBack(): Boolean {
        // The information page is a place of its own, and back is the way out
        // of it — before anything behind it is asked whether it has one.
        if (info.close()) return true
        if (reorder.close()) return true
        if (panel.close()) return true
        if (editingSlider != null) {
            stopEditingSlider()
            invalidate()
            return true
        }
        if (searchOpen) return closeSearch()
        // Standing in the search column, back is the way out of the search the
        // same way it is the way out of the search that took the screen: the bar
        // steps off it, and the keyboard goes with it.
        if (columnSearch && leaveSearchColumn()) {
            callbacks?.onSound(SOUND_BACK)
            resetMarquee()
            invalidate()
            return true
        }
        if (targetDepth <= 0) return false
        targetDepth--
        callbacks?.onSound(SOUND_BACK)
        resetMarquee()
        invalidate()
        return true
    }

    fun handleKey(keyCode: Int): Boolean {
        // The page has the keys before anything else: nothing behind it is on
        // screen at all while it is up.
        if (info.isOpen) return info.handleKey(keyCode)
        if (reorder.isOpen) return reorder.handleKey(keyCode)
        // Whatever is behind the panel stays where it is while the panel is up.
        if (panel.isOpen) return panel.handleKey(keyCode)
        // A key is a deliberate move and takes the column off whatever coast it
        // was on, rather than being added to it.
        stopGlide()
        return handleKeyCode(keyCode)
    }

    private fun handleKeyCode(keyCode: Int): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> { moveVertical(-1); true }
        KeyEvent.KEYCODE_DPAD_DOWN -> { moveVertical(1); true }
        KeyEvent.KEYCODE_DPAD_LEFT -> { if (!adjustSlider(-1)) moveHorizontal(-1); true }
        KeyEvent.KEYCODE_DPAD_RIGHT -> { if (!adjustSlider(1)) moveHorizontal(1); true }
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_BUTTON_A -> { activateSelected(); true }
        // Back is the way into the search as well as the way out of a column,
        // see [backOrSearch]; a gamepad only ever steps back out.
        KeyEvent.KEYCODE_BACK -> { backOrSearch(); true }
        KeyEvent.KEYCODE_BUTTON_B -> goBack()
        else -> false
    }

    // ---------------------------------------------------------------- sizes

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        updateLayout()
    }

    private fun updateLayout() {
        if (width <= 0 || height <= 0) return

        scale = min(width, height) / 720f
        val iconScale = iconSizePreference / 100f
        crossX = width * 0.235f
        barY = height * 0.24f + categoryVerticalOffset * scale
        catSpacing = 150f * scale
        catIconSel = 86f * scale * iconScale
        catIconUn = 62f * scale * iconScale
        itemSpacing = 80f * scale
        itemIconSel = 58f * scale * iconScale
        itemIconUn = 44f * scale * iconScale
        categoryItemGap = 22f * scale
        sepGap = 20f * scale
        textLeft = itemIconSel * IconCache.aspect(appIconMode) * 0.5f + 18f * scale
        itemOffsetX = itemHorizontalOffset * scale

        ringPaint.strokeWidth = 2.5f * scale
        placeholderPaint.strokeWidth = 2f * scale

        clockPaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())

        // Both caches are only worth building again when what they hold would
        // actually come out different. An icon cache thrown away and remade
        // reloads every application icon, and that is seen as a blink.
        val glyphSize = (catIconSel * 1.1f).toInt().coerceAtLeast(24)
        val glyphs = glyphCache
        if (glyphs == null || glyphs.renderSize != glyphSize || glyphs.tint != glassTint) {
            glyphs?.clear()
            glyphCache = GlyphCache(context, glyphSize, glassTint)
        }
        val iconSize = (itemIconSel * 1.35f).toInt().coerceAtLeast(24)
        val icons = iconCache
        if (icons == null || icons.sizePx != iconSize || icons.mode != appIconMode) {
            icons?.shutdown()
            iconCache = IconCache(iconSize, appIconMode, glassTint) { invalidate() }
        }

        // The label belongs to the category, so the column hangs below the
        // text and not below the icon it sits under.
        categoryLabelSize = 14f * scale
        categoryLabelPaint.textSize = categoryLabelSize
        val categoryIconHalf = catIconSel * (glyphCache?.overscan ?: 1f) / 2f
        val categoryBottom =
            barY + categoryIconHalf + categoryLabelSize + categoryLabelPaint.fontMetrics.descent
        selY = categoryBottom + categoryItemGap + itemIconSel / 2f

        glowBitmap = buildGlow((itemIconSel * 2.8f).toInt().coerceAtLeast(16))

        syncOverlays()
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
        // The cache is dropped, not just stopped: its threads are gone, so it
        // could never load anything again, and the layout has to build a new
        // one rather than keep this one on the strength of its size.
        iconCache?.shutdown()
        iconCache = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (iconCache == null) updateLayout()
    }

    // -------------------------------------------------------------- drawing

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastFrame == 0L) 0f else ((now - lastFrame) / 1_000_000_000.0).toFloat()
        lastFrame = now
        val step = dt.coerceIn(0f, 0.05f)
        var animating = false

        // A coast is movement of its own and is carried before anything settles.
        if (glide(step)) animating = true

        // A column held by a finger, or still coasting, is not animated towards
        // its cursor at all: it is exactly where the movement has left it, and it
        // only settles once both the finger and the speed have gone.
        val held = (dragging && axis == AXIS_Y) || glideVelocity != 0f
        val heldColumn = if (held && !searchOpen) targetDepth else -1
        val heldSearch = held && searchOpen
        if (!(dragging && axis == AXIS_X)) {
            val nextCatPos = approach(catPos, catIndex.toFloat(), step, 13f)
            if (nextCatPos != catPos) animating = true
            catPos = nextCatPos
        }

        if (categoryLabelPos < 1f) {
            categoryLabelPos = min(1f, categoryLabelPos + step / CATEGORY_LABEL_TIME)
            animating = true
        }

        for (i in catItemPos.indices) {
            if (heldColumn == 0 && i == catIndex) continue
            val target = columnTarget(
                categories.getOrNull(i)?.items ?: emptyList(),
                catItemIndex.getOrElse(i) { 0 }
            )
            val next = approach(catItemPos[i], target, step, 16f)
            if (next != catItemPos[i]) {
                catItemPos[i] = next
                animating = true
            }
        }
        for ((li, level) in levels.withIndex()) {
            if (heldColumn == li + 1) continue
            val next = approach(level.pos, columnTarget(level.items, level.index), step, 16f)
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

        val nextSearch = approach(searchOpenPos, if (searchOpen) 1f else 0f, step, 15f)
        if (nextSearch != searchOpenPos) animating = true
        searchOpenPos = nextSearch

        if (!heldSearch) {
            val target = columnTarget(searchItems, searchIndex)
            val nextSearchItem = approach(searchItemPos, target, step, 16f)
            if (nextSearchItem != searchItemPos) {
                searchItemPos = nextSearchItem
                animating = true
            }
        }

        if (info.animate(step)) animating = true
        if (reorder.animate(step)) animating = true

        marqueeRunning = false
        selectionGlowRunning = false
        searchCaretRunning = false
        // The targets follow the animation, so they are collected while drawing.
        categoryTargets.clear()
        itemTargets.clear()

        // The information page is not laid over the cross, it is instead of it:
        // everything below is drawn into a layer that fades out and settles back
        // a little as the page arrives, and once the page is all the way in it is
        // not drawn at all. The targets are collected while drawing, so a cross
        // that is not drawn has none — nothing behind the page can be touched.
        val covered = max(info.coverage, reorder.coverage)
        val crossFade = 1f - covered
        val drawsCross = crossFade > 0.004f
        val crossLayer = if (drawsCross && covered > 0.004f) {
            val id = canvas.saveLayerAlpha(
                0f, 0f, width.toFloat(), height.toFloat(),
                (crossFade * 255f).toInt().coerceIn(0, 255)
            )
            val shrink = 1f - 0.05f * covered
            canvas.scale(shrink, shrink, crossX, selY)
            id
        } else {
            -1
        }

        // The menu and the search share the screen for the length of one fold.
        val searchFade = searchOpenPos
        val menuFade = 1f - searchFade

        // Measured before the columns are drawn, so no name runs under the strip,
        // and drawn after the clock, which owns the corner it starts below.
        val indexAvailable = indexBarAvailable()
        indexInset = if (indexAvailable) indexBarWidth() else 0f
        val indexWanted = indexAvailable &&
            (indexScrubbing || SystemClock.uptimeMillis() - indexAwake < INDEX_HOLD)
        indexFade = approach(indexFade, if (indexWanted) 1f else 0f, step, 11f)
        // The wait before the strip goes is counted in frames like everything
        // else here, so the view has to keep drawing while it is out.
        indexFadeRunning = indexWanted || indexFade > 0.004f

        if (drawsCross) {
            if (categories.isNotEmpty() && menuFade > 0.004f) {
                val open = min(1f, depthPos)
                val rootAlpha = (1f - 0.5f * open) * menuFade

                val first = max(0, floor(catPos).toInt() - 1)
                val last = min(categories.size - 1, ceil(catPos).toInt() + 1)
                for (c in first..last) {
                    val prox = max(0f, 1f - abs(c - catPos))
                    if (prox <= 0.002f) continue
                    // An open sub column belongs to one category: the neighbouring
                    // ones leave the screen instead of standing next to it.
                    val columnAlpha = prox * rootAlpha * (if (c == catIndex) 1f else 1f - open)
                    if (columnAlpha <= 0.004f) continue
                    drawColumn(
                        canvas,
                        categories[c].items,
                        catItemPos[c],
                        columnX(c - catPos),
                        columnAlpha,
                        1f,
                        targetDepth == 0 && c == catIndex && !searchOpen,
                        labelFocus(c - catPos) * (1f - open)
                    )
                }

                drawCategoryIcons(canvas, menuFade)

                for (li in levels.indices) {
                    val level = li + 1
                    val d = depthPos - level
                    val alpha =
                        (if (d >= 0f) 1f - 0.5f * min(1f, d) else max(0f, 1f + d)) * menuFade
                    if (alpha <= 0.004f) continue
                    val expand = if (d >= 0f) 1f else max(0f, 1f + d)
                    drawColumn(
                        canvas,
                        levels[li].items,
                        levels[li].pos,
                        columnX(level.toFloat()),
                        alpha,
                        expand,
                        level == targetDepth && !searchOpen,
                        1f - (depthPos - level).coerceIn(0f, 1f)
                    )
                    if (depthPos >= level - 0.996f) {
                        drawSubmenuArrow(canvas, level - 1, alpha * expand)
                    }
                }
            }

            if (searchFade > 0.004f) drawSearch(canvas, searchFade)

            if (showClock) drawClock(canvas) else clockBounds.setEmpty()

            // Laid out on every frame it could be reached on, drawn only while it
            // is actually out: a strip that has faded away is still there to be
            // touched.
            if (indexAvailable) {
                val indexSpacing = layoutIndexBar()
                if (indexFade > 0.004f) drawIndexBar(canvas, indexFade, indexSpacing)
            } else {
                indexBounds.setEmpty()
            }

            // The panel belongs to the cross behind the page and goes with it:
            // over everything the cross draws, the clock and the strip included.
            val panelMoving = panel.animate(step)
            val panelDrawing = panel.draw(canvas)
            if (panelMoving || panelDrawing) animating = true
        } else {
            // The cross is not on screen, so neither is anything it could be
            // touched by. The panel is still carried, so it is gone by the time
            // the page hands the screen back.
            if (panel.animate(step)) animating = true
            clockBounds.setEmpty()
            indexBounds.setEmpty()
        }

        if (crossLayer >= 0) canvas.restoreToCount(crossLayer)

        // The page is over everything, the panel included: while it is up it is
        // the only thing on screen at all.
        info.draw(canvas)
        reorder.draw(canvas)

        if (animating || marqueeRunning || selectionGlowRunning || searchCaretRunning ||
            indexFadeRunning
        ) {
            postInvalidateOnAnimation()
        }
    }

    /**
     * The search: what is being typed where the bar would be, and everything
     * that answers to it in a column below, drawn by the same code that draws
     * every other column.
     */
    private fun drawSearch(canvas: Canvas, fade: Float) {
        drawSearchHeader(canvas, fade)
        if (searchItems.isEmpty()) return
        drawColumn(
            canvas,
            searchItems,
            searchItemPos,
            columnX(0f),
            fade,
            fade,
            searchOpen,
            1f
        )
    }

    private fun drawSearchHeader(canvas: Canvas, fade: Float) {
        val cache = glyphCache ?: return
        val x = columnX(0f) + itemOffsetX

        if (!tapMode) drawGlow(canvas, x, barY, catIconSel * 2.4f, fade * 0.55f)
        val bmp = cache.get(Glyphs.SEARCH)
        val side = catIconSel * cache.overscan
        dst.set(x - side / 2f, barY - side / 2f, x + side / 2f, barY + side / 2f)
        bitmapPaint.alpha = (fade * 255f).toInt().coerceIn(0, 255)
        canvas.drawBitmap(bmp, null, dst, bitmapPaint)

        drawSearchLine(canvas, x, fade, searchItems, caret = searchOpen)
    }

    /**
     * The search line: what is being typed, and how much of what is installed
     * answers to it, written to the right of the icon at [x].
     *
     * It is the same line in both shapes of the search — over the whole screen,
     * and beside the icon of the search column, where it stands instead of the
     * name of the category. The icon does not move between the two, so what
     * changes when the search takes the screen is only what is written by it.
     */
    private fun drawSearchLine(
        canvas: Canvas,
        x: Float,
        fade: Float,
        items: List<XmbItem>,
        caret: Boolean
    ) {
        val textScale = textSizePreference / 100f
        val left = x + textLeft
        val right = width - 24f * scale - insetRight - indexInset
        if (right <= left) return

        val typed = searchQuery.isNotEmpty()
        labelPaint.textSize = 26f * scale * textScale
        labelPaint.alpha = (fade * (if (typed) 1f else 0.55f) * 255f).toInt().coerceIn(0, 255)
        applyLabelShadow(labelPaint)
        val text = if (typed) searchQuery else context.getString(R.string.search_hint)

        val saved = canvas.save()
        canvas.clipRect(left, barY - itemSpacing, right, barY + itemSpacing)
        // A long query keeps its end in view: it is the last letters that are
        // being worked on, so the text slides left rather than being cut off.
        val textWidth = labelPaint.measureText(text)
        val shift = max(0f, textWidth - (right - left) + 14f * scale)
        val baseline = barY + labelPaint.textSize * 0.34f
        canvas.drawText(text, left - shift, baseline, labelPaint)

        // The caret blinks on the spot the next letter lands on.
        if (caret) {
            searchCaretRunning = true
            val on = (SystemClock.uptimeMillis() % 1_060L) < 620L
            if (on) {
                val caretX = left - shift + textWidth + 4f * scale
                sliderTrackPaint.strokeWidth = 2.5f * scale
                sliderTrackPaint.alpha = (fade * 220f).toInt().coerceIn(0, 255)
                canvas.drawLine(
                    caretX,
                    baseline - labelPaint.textSize * 0.86f,
                    caretX,
                    baseline + labelPaint.textSize * 0.2f,
                    sliderTrackPaint
                )
            }
        }

        subPaint.textSize = 15f * scale * textScale
        subPaint.alpha = (fade * 0.72f * 255f).toInt().coerceIn(0, 255)
        applyLabelShadow(subPaint)
        canvas.drawText(
            context.getString(R.string.search_found, foundCount(items)),
            left,
            baseline + subPaint.textSize + 12f * scale,
            subPaint
        )
        canvas.restoreToCount(saved)
    }

    /** The placeholder row is not a result, so it is not counted as one. */
    private fun foundCount(items: List<XmbItem>): Int =
        if (items.size == 1 && items[0].action == XmbAction.None) 0 else items.size

    private fun drawCategoryIcons(canvas: Canvas, fade: Float) {
        val cache = glyphCache ?: return
        val open = min(1f, depthPos)
        val dim = (1f - 0.45f * open) * fade
        val first = max(0, floor(catPos).toInt() - 4)
        val last = min(categories.size - 1, ceil(catPos).toInt() + 5)
        for (c in first..last) {
            val x = columnX(c - catPos) + itemOffsetX
            if (x < -catSpacing || x > width + catSpacing) continue
            val prox = max(0f, 1f - abs(c - catPos))
            // Tap control gives every category the same weight: no growing and
            // no halo, so nothing is singled out on the bar.
            val emphasis = if (tapMode) 1f else prox
            val size = catIconUn + (catIconSel - catIconUn) * emphasis
            // An open sub column leaves its own category alone on the bar, the
            // way the console does it: the rest of the bar simply goes away.
            val alpha = (0.5f + 0.5f * emphasis) * dim * (if (c == catIndex) 1f else 1f - open)
            if (alpha <= 0.004f) continue

            if (!tapMode && prox > 0.01f) {
                drawGlow(canvas, x, barY, catIconSel * 2.4f, alpha * prox * 0.55f)
            }
            val bmp = cache.get(categories[c].glyph)
            val side = size * cache.overscan
            dst.set(x - side / 2f, barY - side / 2f, x + side / 2f, barY + side / 2f)
            bitmapPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
            canvas.drawBitmap(bmp, null, dst, bitmapPaint)
            if (tapMode && alpha > 0.05f) {
                categoryTargets.add(
                    HitTarget(
                        RectF(
                            x - catSpacing / 2f,
                            barY - side / 2f - 6f * scale,
                            x + catSpacing / 2f,
                            barY + side / 2f + categoryLabelSize + 6f * scale
                        ),
                        c
                    )
                )
            }
            // The bar standing in the search column is the search, so that
            // column says what is being typed rather than what it is called:
            // the line goes to the right of the icon, where the names of the
            // rows are, and keeps the name below it for every other column and
            // for this one as soon as the bar has moved on.
            if (columnSearch && c == catIndex && c == searchHostIndex()) {
                if (open < 0.996f) {
                    drawSearchLine(
                        canvas, x, alpha * (1f - open), categories[c].items, caret = true
                    )
                }
                continue
            }
            // The name of the category goes with the rest of the bar: while a
            // sub column is open only the icon it belongs to is left standing.
            if ((allCategoryLabels || c == catIndex) && open < 0.996f) {
                // The single name under the cross point arrives: it fades up
                // out of the icon it belongs to rather than being swapped for
                // the last one where it stood. Eased out, so the whole of the
                // short run is spent slowing down into place.
                val arrival = if (allCategoryLabels) 1f else categoryLabelPos
                val eased = 1f - (1f - arrival) * (1f - arrival)
                categoryLabelPaint.textSize =
                    categoryLabelSize * (0.85f + 0.15f * emphasis) * (0.9f + 0.1f * eased)
                categoryLabelPaint.alpha =
                    (alpha * (1f - open) * eased * 255f).toInt().coerceIn(0, 255)
                if (tapMode) {
                    applyLabelShadow(categoryLabelPaint)
                } else {
                    categoryLabelPaint.clearShadowLayer()
                }
                val saved = canvas.save()
                canvas.clipRect(x - catSpacing / 2f, barY, x + catSpacing / 2f, height.toFloat())
                canvas.drawText(
                    categories[c].label,
                    x,
                    barY + side / 2f + categoryLabelPaint.textSize +
                        (1f - eased) * categoryLabelSize * 0.7f,
                    categoryLabelPaint
                )
                canvas.restoreToCount(saved)
            }
        }
    }

    private fun drawColumn(
        canvas: Canvas,
        items: List<XmbItem>,
        pos: Float,
        x: Float,
        alpha: Float,
        expand: Float,
        active: Boolean,
        textFocus: Float
    ) {
        if (items.isEmpty()) return
        val itemX = x + itemOffsetX
        // A column pushed off the left edge by a deep sub menu has nothing left
        // to show: its rows end where the next column begins.
        if (!active && itemX + catSpacing < 0f) return
        val spacing = itemSpacing * max(0.02f, expand)
        // The window is measured on the unfolded column: while a column folds
        // away its rows pile up on the cross point, they never become more.
        val above = ceil((selY + itemSpacing) / itemSpacing).toInt() + 1
        val below = ceil((height - selY + itemSpacing) / itemSpacing).toInt() + 1
        val minI = max(0, floor(pos).toInt() - above)
        val maxI = min(items.size - 1, ceil(pos).toInt() + below)
        val categoryRowHeight = itemSpacing * expand
        val categoryRowBottom = barY + categoryRowHeight / 2f
        // Anchor the immediate rows to the category icon edges, not their centres.
        val upperNeighborRawY = selY - itemSpacing - sepGap * expand
        val upperNeighborY = barY - catIconSel / 2f - itemIconUn / 2f - categoryItemGap
        val upperRowShift = (upperNeighborRawY - upperNeighborY).coerceAtLeast(0f)
        // Rows that can be tapped must not fade away under the finger.
        val idleFade = if (active && !tapMode) {
            ((SystemClock.uptimeMillis() - selectedItemSince - 5_000L) / 400f).coerceIn(0f, 1f)
        } else {
            0f
        }
        // The names belong to the column standing on the cross point. A column
        // leaving it — sideways towards its neighbour, or backwards behind the
        // sub column it opened — gives them up on the way out and is left as a
        // strip of icons, so the words on screen are never two columns' at once.
        val textFade = textFocus.coerceIn(0f, 1f)
        // It keeps the width it laid those names out at for as long as any of
        // them is still legible. Narrowing them to the column the moment the
        // cursor moved on is the cut the eye catches: the names would be chopped
        // mid word while still fully lit. Cut where there is nothing left to cut.
        val wideText = active || textFade > 0.004f
        // Centre of the row sitting [d] slots away from the cross point. Rows
        // above the category bar are offset by one slot; the offset is spread
        // over the preceding movement so labels and icons never jump when a row
        // crosses the bar.
        fun rowCenter(d: Float): Float {
            val rawY = selY + d * spacing + sepGap * d.coerceIn(-1f, 1f) * expand
            val transition = ((categoryRowBottom + spacing - rawY) / spacing)
                .coerceIn(0f, 1f)
            val easedTransition = transition * transition * (3f - 2f * transition)
            return rawY - upperRowShift * easedTransition
        }

        for (i in minI..maxI) {
            val d = i - pos
            val sel = max(0f, 1f - abs(d))
            // In tap mode nothing is singled out, so every row is drawn the way
            // the selected one would be.
            val emphasis = if (tapMode) 1f else sel
            val iconSize = itemIconUn + (itemIconSel - itemIconUn) * emphasis
            val y = rowCenter(d)
            val rowAlpha = alpha * fadeTop(y) * fadeBottom(y)
            val textAlpha = rowAlpha * if (sel > 0.97f) 1f else 1f - idleFade
            if (rowAlpha <= 0.004f) continue

            val item = items[i]
            // A row that is listed but not part of what the list is about is
            // faded, icon and name both, without leaving the list.
            val dim = if (item.dimmed) DIMMED_ALPHA else 1f

            // The column in front reaches to the edge of the screen, minus
            // whatever the display keeps for itself there, so a folded name is
            // measured against the width it is really given.
            val rowClipRight =
                if (wideText) width - 24f * scale - insetRight - indexInset
                else itemX + catSpacing - 14f * scale

            if (!tapMode && sel > 0.02f) {
                drawGlow(canvas, itemX, y, itemIconSel * 2.6f, rowAlpha * sel * 0.5f)
            }
            drawItemIcon(canvas, item, itemX, y, iconSize, rowAlpha * dim * (0.75f + 0.25f * emphasis))

            val labelX = itemX + textLeft
            if (labelX < rowClipRight && textAlpha * textFade > 0.004f) {
                drawItemText(
                    canvas, item, labelX, y, rowClipRight, sel, emphasis,
                    textAlpha * textFade * dim, active, wideText
                )
            }

            // Only the column the user is actually in accepts taps; the columns
            // behind an open submenu are just context. A row owns the band that
            // reaches halfway to each of its neighbours, so the bar has no dead
            // stripes between the rows.
            if (tapMode && active && rowAlpha > 0.3f) {
                itemTargets.add(
                    HitTarget(
                        RectF(
                            itemX - itemIconSel * 0.9f,
                            rowCenter(d - 0.5f),
                            // The row keeps the whole width it ever had: the
                            // strip only shortens the name, and while it is away
                            // its edge of the screen is the row's again. A strip
                            // that is out takes the touch before this is read.
                            rowClipRight + indexInset,
                            rowCenter(d + 0.5f)
                        ),
                        i,
                        itemX,
                        y
                    )
                )
            }
        }
    }

    private fun drawSubmenuArrow(canvas: Canvas, parentLevel: Int, alpha: Float) {
        val left = columnX(parentLevel.toFloat()) + itemOffsetX
        val right = left + catSpacing
        val centerX = (left + right) / 2f
        val centerY = selY
        val halfWidth = 12f * scale
        val halfHeight = 8f * scale
        submenuArrowPath.reset()
        submenuArrowPath.moveTo(centerX - halfWidth, centerY)
        submenuArrowPath.lineTo(centerX + halfWidth, centerY - halfHeight)
        submenuArrowPath.lineTo(centerX + halfWidth, centerY + halfHeight)
        submenuArrowPath.close()
        submenuArrowPaint.alpha = (alpha * 190f).toInt().coerceIn(0, 255)
        canvas.drawPath(submenuArrowPath, submenuArrowPaint)
    }

    private fun drawItemText(
        canvas: Canvas,
        item: XmbItem,
        labelX: Float,
        centerY: Float,
        clipRight: Float,
        sel: Float,
        emphasis: Float,
        alpha: Float,
        active: Boolean,
        wide: Boolean
    ) {
        val slider = item.action as? XmbAction.Slider
        val editing = slider != null && slider === editingSlider
        val sub = if (editing) context.getString(R.string.drag_to_set) else item.sub
        val hasSub = sub != null && emphasis > 0.4f
        val textScale = textSizePreference / 100f
        labelPaint.textSize = (20f + 6f * emphasis) * scale * textScale
        labelPaint.alpha = (alpha * (0.55f + 0.45f * emphasis) * 255f).toInt().coerceIn(0, 255)
        if (tapMode) {
            applyLabelShadow(labelPaint)
        } else {
            labelPaint.clearShadowLayer()
        }
        if (!tapMode && active && sel > 0.97f) {
            // Complete 1.33-second cycle: 80% glow, 20% glow, then 80% again.
            val phase = (SystemClock.uptimeMillis() % 1_333L) / 1_333f
            val glowAlpha = 0.5f + 0.3f * cos(phase * (Math.PI * 2.0).toFloat())
            // Tied to the alpha of the label, so the glow leaves with the text.
            labelPaint.setShadowLayer(
                8f * scale,
                0f,
                0f,
                Color.argb(
                    (glowAlpha * labelPaint.alpha).toInt().coerceIn(0, 255),
                    255, 255, 255
                )
            )
            selectionGlowRunning = true
        }

        val available = clipRight - labelX
        // The column the user is in owns the width up to the edge of the screen,
        // so a name too long for it is folded onto a second line instead of
        // being cut off by that edge. It is folded the same way while the column
        // is handing that width back, so a name never reflows under a cursor
        // that has already left. The columns behind it are a different matter:
        // they are meant to slide under their neighbour, so their names keep
        // being cut where the next column starts — by which point there is
        // nothing of them left to read.
        val lines = wrapText(labelPaint, item.label, available, if (wide) 2 else 1).toList()
        val lineHeight = labelPaint.textSize * 1.02f
        val labelSpread = (lines.size - 1) * lineHeight / 2f

        if (hasSub) {
            subPaint.textSize = 15f * scale * textScale
            subPaint.alpha = (alpha * emphasis * 0.72f * 255f).toInt().coerceIn(0, 255)
            if (tapMode) {
                applyLabelShadow(subPaint)
            } else {
                subPaint.clearShadowLayer()
            }
            val subLines = wrapText(subPaint, sub ?: "", available, if (wide) 2 else 1).toList()
            val subLineHeight = subPaint.textSize * 1.02f
            val subSpread = (subLines.size - 1) * subLineHeight / 2f
            val totalSpread = 2 * labelSpread + 2 * subSpread
            val baseline = (if (hasSub) centerY - 3f * scale else centerY + labelPaint.textSize * 0.36f) - totalSpread / 2f
            val saved = canvas.save()
            canvas.clipRect(labelX, centerY - itemSpacing, clipRight, centerY + itemSpacing)
            for (i in lines.indices) {
                val line = lines[i]
                val lineY = baseline + i * lineHeight
                if (active && sel > 0.97f && labelPaint.measureText(line) > available) {
                    marqueeRunning = true
                    val elapsed = SystemClock.uptimeMillis() - marqueeStart
                    val gap = 70f * scale
                    val cycle = labelPaint.measureText(line) + gap
                    val shift = if (elapsed < 1300L) 0f
                    else ((elapsed - 1300L) / 1000f * 55f * scale) % cycle
                    canvas.drawText(line, labelX - shift, lineY, labelPaint)
                    if (shift > 0f) {
                        canvas.drawText(line, labelX - shift + cycle, lineY, labelPaint)
                    }
                } else {
                    canvas.drawText(line, labelX, lineY, labelPaint)
                }
            }
            val subBaseline = centerY + subPaint.textSize + 6f * scale + totalSpread / 2f
            for (i in subLines.indices) {
                canvas.drawText(
                    subLines[i],
                    labelX,
                    subBaseline + i * subLineHeight,
                    subPaint
                )
            }
            slider?.takeIf { editing }?.let {
                drawSlider(canvas, it, labelX, subBaseline + subLines.size * subLineHeight - 8f * scale, clipRight, alpha * emphasis)
            }
            canvas.restoreToCount(saved)
            return
        }
        // A second line grows around the row rather than pushing it down: half
        // of it goes above the single line baseline, and the other half takes
        // the value written under the name with it.
        val spread = labelSpread
        val baseline =
            (if (hasSub) centerY - 3f * scale else centerY + labelPaint.textSize * 0.36f) - spread

        val saved = canvas.save()
        canvas.clipRect(labelX, centerY - itemSpacing, clipRight, centerY + itemSpacing)

        for (i in lines.indices) {
            val line = lines[i]
            val lineY = baseline + i * lineHeight
            // A single word can still be wider than the row it is folded into;
            // the selected one scrolls, like a long game title on the bar.
            if (active && sel > 0.97f && labelPaint.measureText(line) > available) {
                marqueeRunning = true
                val elapsed = SystemClock.uptimeMillis() - marqueeStart
                val gap = 70f * scale
                val cycle = labelPaint.measureText(line) + gap
                val shift = if (elapsed < 1300L) 0f
                else ((elapsed - 1300L) / 1000f * 55f * scale) % cycle
                canvas.drawText(line, labelX - shift, lineY, labelPaint)
                if (shift > 0f) {
                    canvas.drawText(line, labelX - shift + cycle, lineY, labelPaint)
                }
            } else {
                canvas.drawText(line, labelX, lineY, labelPaint)
            }
        }

        if (hasSub) {
            subPaint.textSize = 15f * scale * textScale
            subPaint.alpha = (alpha * emphasis * 0.72f * 255f).toInt().coerceIn(0, 255)
            if (tapMode) {
                applyLabelShadow(subPaint)
            } else {
                subPaint.clearShadowLayer()
            }
            val subBaseline = centerY + subPaint.textSize + 6f * scale + spread
            canvas.drawText(
                ellipsise(subPaint, sub ?: "", available, wide),
                labelX,
                subBaseline,
                subPaint
            )
            slider?.takeIf { editing }?.let {
                drawSlider(canvas, it, labelX, subBaseline + 13f * scale, clipRight, alpha * emphasis)
            }
        }
        canvas.restoreToCount(saved)
    }

    /**
     * Folds [text] into at most [maxLines] lines no wider than [available],
     * breaking on spaces where there are any and inside a word when a single
     * one is longer than the row. Whatever is left over is kept whole on the
     * last line: a name that does not fit even folded is scrolled past the edge
     * rather than thrown away.
     *
     * The list is reused between calls, so it is only good until the next one.
     */
    private fun wrapText(paint: Paint, text: String, available: Float, maxLines: Int): List<String> {
        wrapped.clear()
        if (available <= 0f || maxLines <= 1) {
            wrapped.add(text)
            return wrapped
        }
        var start = 0
        while (start < text.length) {
            if (wrapped.size == maxLines - 1) {
                wrapped.add(text.substring(start))
                break
            }
            val fits = paint.breakText(text, start, text.length, true, available, null)
            if (start + fits >= text.length) {
                wrapped.add(text.substring(start))
                break
            }
            var end = start + max(1, fits)
            val space = text.lastIndexOf(' ', end - 1)
            if (space > start) end = space
            wrapped.add(text.substring(start, end).trimEnd())
            start = end
            while (start < text.length && text[start] == ' ') start++
        }
        if (wrapped.isEmpty()) wrapped.add(text)
        return wrapped
    }

    /**
     * The value written under a name is never folded — one line is what it is
     * for — so it is cut short with an ellipsis instead of running off the edge.
     */
    private fun ellipsise(paint: Paint, text: String, available: Float, wide: Boolean): String {
        if (!wide || available <= 0f || paint.measureText(text) <= available) return text
        val room = available - paint.measureText(ELLIPSIS)
        if (room <= 0f) return ELLIPSIS
        val fits = paint.breakText(text, 0, text.length, true, room, null)
        return text.substring(0, fits).trimEnd() + ELLIPSIS
    }

    private fun drawSlider(
        canvas: Canvas,
        slider: XmbAction.Slider,
        left: Float,
        y: Float,
        clipRight: Float,
        alpha: Float
    ) {
        val right = min(clipRight - 8f * scale, left + 250f * scale)
        if (right <= left) return
        val fraction = ((slider.value() - slider.minimum).toFloat() /
            (slider.maximum - slider.minimum).toFloat()).coerceIn(0f, 1f)
        sliderTrackPaint.strokeWidth = 3f * scale
        sliderTrackPaint.alpha = (alpha * 90f).toInt().coerceIn(0, 255)
        canvas.drawLine(left, y, right, y, sliderTrackPaint)
        sliderTrackPaint.alpha = (alpha * 220f).toInt().coerceIn(0, 255)
        canvas.drawLine(left, y, left + (right - left) * fraction, y, sliderTrackPaint)
        canvas.drawCircle(left + (right - left) * fraction, y, 7f * scale, sliderTrackPaint)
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
        val swatch = item.swatchOf?.invoke() ?: item.swatch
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
            val bmp = iconCache?.get(key, loader, item.bannerLoader)
            if (bmp != null) {
                // The shape is already baked in, so the bitmap only has to keep
                // the proportions it was rasterised with. A glass icon carries
                // the room for its halo around it, and is drawn that much
                // larger so the icon itself still comes out at its own size.
                val height = size * (iconCache?.overscan ?: 1f)
                val width = height * bmp.width / bmp.height.toFloat()
                dst.set(cx - width / 2f, cy - height / 2f, cx + width / 2f, cy + height / 2f)
                bitmapPaint.alpha = a
                canvas.drawBitmap(bmp, null, dst, bitmapPaint)
            } else {
                placeholderPaint.alpha = (a * 0.4f).toInt().coerceIn(0, 255)
                val halfWidth = size / 2.6f * IconCache.aspect(appIconMode)
                dst.set(cx - halfWidth, cy - size / 2.6f, cx + halfWidth, cy + size / 2.6f)
                canvas.drawRoundRect(dst, size * 0.18f, size * 0.18f, placeholderPaint)
            }
            return
        }

        val cache = glyphCache ?: return
        val bmp = cache.get(item.glyph ?: "default")
        val side = size * cache.overscan * ITEM_GLYPH_SCALE
        dst.set(cx - side / 2f, cy - side / 2f, cx + side / 2f, cy + side / 2f)
        bitmapPaint.alpha = a
        canvas.drawBitmap(bmp, null, dst, bitmapPaint)
    }

    /**
     * What replaces the selection halo in tap mode: a soft drop shadow that
     * keeps every label readable over the wave without singling any row out.
     *
     * The shadow carries the alpha the text was given, so a row fading out
     * under the category bar takes its shadow with it instead of leaving a
     * dark smudge behind. Call this after setting the alpha of the paint.
     */
    private fun applyLabelShadow(paint: Paint) {
        val shade = (paint.alpha * 0.7f).toInt().coerceIn(0, 255)
        paint.setShadowLayer(6f * scale, 0f, 2.5f * scale, shade shl 24)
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
            originalClockText = SimpleDateFormat("M/d H:mm", Locale.getDefault()).format(date)
            // The handheld writes the day first and hands the hour to whatever
            // the phone is set to, so a 24 hour phone gets a 24 hour PSP.
            pspClockText = SimpleDateFormat("d/M", Locale.getDefault()).format(date) +
                " " + clockTime
            clockStamp = now
        }
        when (clockStyle) {
            CLOCK_ORIGINAL -> {
                drawOriginalClock(canvas)
                return
            }
            CLOCK_PSP -> {
                drawPspClock(canvas)
                return
            }
        }
        val right = width - 32f * scale - insetRight
        val top = 26f * scale + insetTop

        clockPaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())
        clockPaint.textSize = 34f * scale
        clockPaint.alpha = 235
        canvas.drawText(clockTime, right, top + clockPaint.textSize, clockPaint)
        val timeWidth = clockPaint.measureText(clockTime)

        val timeBottom = top + clockPaint.textSize
        clockPaint.textSize = 16f * scale
        clockPaint.alpha = 165
        val dateBaseline = timeBottom + 22f * scale
        canvas.drawText(clockDate, right, dateBaseline, clockPaint)

        val textWidth = max(timeWidth, clockPaint.measureText(clockDate))
        setClockBounds(right - textWidth, top, right, dateBaseline + clockPaint.textSize * 0.3f)
    }

    /**
     * The status line of the PSP: the date and hour in the top right corner
     * with the battery at the end of it, and nothing behind either of them —
     * the drop shadow is what holds the line together over the wave.
     */
    private fun drawPspClock(canvas: Canvas) {
        readBattery()

        clockPaint.textAlign = Paint.Align.RIGHT
        clockPaint.textSize = 28f * scale
        clockPaint.alpha = 255
        clockPaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0xB3000000.toInt())

        val right = width - 26f * scale - insetRight
        val height = clockPaint.textSize
        // The icon stands as tall as the digits beside it and about twice as
        // wide, the way the handheld draws it; the nub on its right is what
        // the whole line ends on.
        val bodyHeight = height * 0.66f
        val bodyWidth = bodyHeight * 1.85f
        val nubWidth = bodyHeight * 0.18f

        val textRight =
            if (batteryPresent) right - bodyWidth - nubWidth - 10f * scale else right
        val left = textRight - clockPaint.measureText(pspClockText)
        // The line hangs from what is really above this corner rather than from
        // the tallest thing anywhere along the edge: in fullscreen there are no
        // bars to hang from, and a notch pushes the line down only where the
        // notch itself is. That is why the width is measured first.
        val top = 14f * scale + topEdgeOver(left, right)
        val centerY = top + height / 2f

        if (batteryPresent) {
            drawPspBattery(canvas, right, centerY, bodyWidth, bodyHeight, nubWidth)
        }
        canvas.drawText(pspClockText, textRight, centerY + height * 0.36f, clockPaint)
        setClockBounds(left, top, right, top + height)
    }

    /**
     * The battery of the PSP: an outlined body with three bars in it, one of
     * them going out at each third of the charge. What is left of it turns red
     * once there is barely any, which is the console's own last warning.
     */
    private fun drawPspBattery(
        canvas: Canvas,
        right: Float,
        centerY: Float,
        bodyWidth: Float,
        bodyHeight: Float,
        nubWidth: Float
    ) {
        val low = batteryLevel <= BATTERY_LOW
        val color = if (low) 0xFFFF5A4A.toInt() else Color.WHITE
        val bodyRight = right - nubWidth
        val left = bodyRight - bodyWidth
        val top = centerY - bodyHeight / 2f
        val bottom = centerY + bodyHeight / 2f
        val stroke = max(1f, 2f * scale)

        clockPanelEdgePaint.style = Paint.Style.STROKE
        clockPanelEdgePaint.color = color
        clockPanelEdgePaint.strokeWidth = stroke
        clockPanelEdgePaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0xB3000000.toInt())
        dst.set(left, top, bodyRight, bottom)
        canvas.drawRect(dst, clockPanelEdgePaint)

        // The terminal, drawn filled so it reads as a cap rather than a box.
        clockPanelEdgePaint.style = Paint.Style.FILL
        dst.set(bodyRight, centerY - bodyHeight * 0.22f, bodyRight + nubWidth, centerY + bodyHeight * 0.22f)
        canvas.drawRect(dst, clockPanelEdgePaint)
        clockPanelEdgePaint.clearShadowLayer()

        val bars = when {
            batteryLevel > BATTERY_TWO_BARS -> 3
            batteryLevel > BATTERY_ONE_BAR -> 2
            low -> 0
            else -> 1
        }
        if (bars > 0) {
            val padding = stroke * 1.6f
            val inner = bodyWidth - padding * 2f
            val gap = inner * 0.11f
            val barWidth = (inner - gap * 2f) / 3f
            var barLeft = left + padding
            repeat(bars) {
                dst.set(barLeft, top + padding, barLeft + barWidth, bottom - padding)
                canvas.drawRect(dst, clockPanelEdgePaint)
                barLeft += barWidth + gap
            }
        }

        clockPanelEdgePaint.style = Paint.Style.STROKE
        clockPanelEdgePaint.color = 0x88FFFFFF.toInt()
    }

    /**
     * The charge, out of the broadcast the platform keeps standing. Asking for
     * it costs a look at a sticky intent, and the answer is kept for as long as
     * the clock text is, so it happens a handful of times a minute at most.
     */
    private fun readBattery() {
        val now = SystemClock.elapsedRealtime()
        if (batteryStamp != 0L && now - batteryStamp < 10_000L) return
        batteryStamp = now
        val status = try {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (t: Throwable) {
            null
        }
        if (status == null) {
            batteryPresent = false
            return
        }
        val level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scaleOf = status.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        // A device without one still answers, it just says so; a device that
        // does not say gets the icon anyway as long as it gave a charge.
        batteryPresent = status.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true) &&
            level >= 0 && scaleOf > 0
        if (batteryPresent) batteryLevel = (level.toFloat() / scaleOf).coerceIn(0f, 1f)
    }

    /** The painted clock plus a margin, so it is comfortable to hit. */
    private fun setClockBounds(left: Float, top: Float, right: Float, bottom: Float) {
        val margin = 10f * scale
        clockBounds.set(left - margin, top - margin, right + margin, bottom + margin)
    }

    private fun drawOriginalClock(canvas: Canvas) {
        val top = 16f * scale + insetTop
        val height = 48f * scale
        val right = width.toFloat()
        val radius = 4f * scale
        val iconRadius = 12f * scale
        val iconX = right - insetRight - iconRadius - 20f * scale
        val textX = iconX - iconRadius - 12f * scale
        clockPaint.textSize = 32f * scale
        val left = textX - clockPaint.measureText(originalClockText) - 14f * scale
        dst.set(left, top, right, top + height)
        clockPanelPath.reset()
        clockPanelPath.moveTo(left + radius, top)
        clockPanelPath.lineTo(right, top)
        clockPanelPath.lineTo(right, top + height)
        clockPanelPath.lineTo(left + radius, top + height)
        clockPanelPath.arcTo(
            RectF(left, top + height - radius * 2f, left + radius * 2f, top + height),
            90f,
            90f
        )
        clockPanelPath.lineTo(left, top + radius)
        clockPanelPath.arcTo(RectF(left, top, left + radius * 2f, top + radius * 2f), 180f, 90f)
        clockPanelPath.close()
        canvas.drawPath(clockPanelPath, clockPanelPaint)
        setClockBounds(left, top, right, top + height)

        clockPanelEdgePaint.strokeWidth = max(1f, scale)
        clockPanelEdgePaint.color = 0x66FFFFFF
        canvas.drawLine(left + radius, top, right, top, clockPanelEdgePaint)
        canvas.drawLine(left + radius, top + height, right, top + height, clockPanelEdgePaint)
        canvas.drawLine(left, top + radius, left, top + height - radius, clockPanelEdgePaint)
        dst.set(left, top, left + radius * 2f, top + radius * 2f)
        canvas.drawArc(dst, 180f, 90f, false, clockPanelEdgePaint)
        dst.set(left, top + height - radius * 2f, left + radius * 2f, top + height)
        canvas.drawArc(dst, 90f, 90f, false, clockPanelEdgePaint)

        // Clipping turns the blurred edge strokes into an inset glow. The right edge stays open.
        canvas.save()
        canvas.clipPath(clockPanelPath)
        clockPanelEdgePaint.color = 0xB3FFFFFF.toInt()
        clockPanelEdgePaint.strokeWidth = max(1f, scale)
        clockPanelEdgePaint.setShadowLayer(4f * scale, 0f, 0f, 0xCCFFFFFF.toInt())
        canvas.drawLine(left + radius, top, right, top, clockPanelEdgePaint)
        canvas.drawLine(left + radius, top + height, right, top + height, clockPanelEdgePaint)
        canvas.drawLine(left, top + radius, left, top + height - radius, clockPanelEdgePaint)
        dst.set(left, top, left + radius * 2f, top + radius * 2f)
        canvas.drawArc(dst, 180f, 90f, false, clockPanelEdgePaint)
        dst.set(left, top + height - radius * 2f, left + radius * 2f, top + height)
        canvas.drawArc(dst, 90f, 90f, false, clockPanelEdgePaint)
        clockPanelEdgePaint.clearShadowLayer()
        canvas.restore()

        val centerY = top + height * 0.55f
        clockPaint.textAlign = Paint.Align.RIGHT
        clockPaint.alpha = 255
        clockPaint.setShadowLayer(5f * scale, 0f, 2f * scale, 0x99000000.toInt())
        canvas.drawText(originalClockText, textX, centerY + clockPaint.textSize * 0.34f, clockPaint)

        clockPanelEdgePaint.color = Color.WHITE
        clockPanelEdgePaint.strokeWidth = 3f * scale
        clockPanelEdgePaint.setShadowLayer(4f * scale, 0f, 2f * scale, 0x99000000.toInt())
        canvas.drawCircle(iconX, centerY, iconRadius, clockPanelEdgePaint)
        val calendar = Calendar.getInstance()
        val hourAngle = Math.toRadians(
            ((calendar.get(Calendar.HOUR) + calendar.get(Calendar.MINUTE) / 60f) * 30f - 90f).toDouble()
        )
        val minuteAngle = Math.toRadians((calendar.get(Calendar.MINUTE) * 6f - 90f).toDouble())
        canvas.drawLine(
            iconX,
            centerY,
            iconX + cos(hourAngle).toFloat() * iconRadius * 0.5f,
            centerY + sin(hourAngle).toFloat() * iconRadius * 0.5f,
            clockPanelEdgePaint
        )
        canvas.drawLine(
            iconX,
            centerY,
            iconX + cos(minuteAngle).toFloat() * iconRadius * 0.72f,
            centerY + sin(minuteAngle).toFloat() * iconRadius * 0.72f,
            clockPanelEdgePaint
        )
        clockPanelEdgePaint.color = 0x88FFFFFF.toInt()
        clockPanelEdgePaint.clearShadowLayer()
    }

    // ----------------------------------------------------------- index strip

    /**
     * The initials the column actually uses, in the order it uses them, with
     * everything that does not start with a letter — digits, brackets, anything
     * — gathered under one hash at the very top of the strip.
     *
     * The list is kept until the column is replaced, so this only reads the
     * labels once per menu rather than once per frame.
     */
    private fun indexEntriesFor(items: List<XmbItem>): List<IndexEntry> {
        if (indexSource === items) return indexEntries
        indexSource = items
        indexEntries.clear()
        var hashAt = -1
        for ((i, item) in items.withIndex()) {
            val first = item.label.trimStart().firstOrNull() ?: continue
            if (first.isLetter()) {
                val letter = first.uppercaseChar().toString()
                if (indexEntries.none { it.label == letter }) {
                    indexEntries.add(IndexEntry(letter, false, i))
                }
            } else if (hashAt < 0) {
                hashAt = i
            }
        }
        if (hashAt >= 0) indexEntries.add(0, IndexEntry("#", true, hashAt))
        return indexEntries
    }

    /**
     * Whether this column has a strip at all: it belongs to a list of
     * applications too long for the screen. There is nothing to jump around in a
     * settings column, and nothing to jump to in a list already all in view.
     *
     * Being available is not being on screen — see [indexFade].
     */
    private fun indexBarAvailable(): Boolean {
        if (!indexBar || !tapMode || width <= 0 || itemSpacing <= 0f) return false
        // What the search found is ordered by how well it matches, not by name,
        // so there is no alphabet to run down there. An empty query is the whole
        // list in the order the other columns have it, and keeps its strip.
        if (searchOpen || searchOpenPos > 0.004f) return false
        if (columnSearch && searchQuery.isNotEmpty()) return false
        val items = activeItems()
        if (items.size <= visibleRows()) return false
        if (items.count { it.packageName != null } * 2 < items.size) return false
        return indexEntriesFor(items).size >= 2
    }

    private fun indexBarWidth(): Float = 34f * scale

    /**
     * Puts the strip where it belongs and returns how much room one entry gets,
     * or 0 when there is no strip to put anywhere.
     *
     * This is done whether or not the strip is on screen. A strip that has faded
     * away is only invisible: the edge it was on stays its own, and a finger
     * that reaches for where it was finds it and brings it back — the whole
     * point of a jump list is being there when the list is long, not being there
     * for the second and a half after the list last moved.
     */
    private fun layoutIndexBar(): Float {
        val entries = indexEntriesFor(activeItems())
        if (entries.isEmpty()) {
            indexBounds.setEmpty()
            return 0f
        }
        val right = width - insetRight - 4f * scale
        // The clock owns its corner: the strip starts under whatever it drew.
        val top = max(
            insetTop + 16f * scale,
            if (clockBounds.isEmpty) 0f else clockBounds.bottom + 6f * scale
        )
        val room = height - insetBottom - 16f * scale - top
        if (room <= 0f) {
            indexBounds.setEmpty()
            return 0f
        }
        val spacing = min(30f * scale, room / entries.size)
        val total = spacing * entries.size
        val start = top + (room - total) / 2f
        indexBounds.set(right - indexBarWidth(), start, right, start + total)
        return spacing
    }

    private fun drawIndexBar(canvas: Canvas, fade: Float, spacing: Float) {
        val entries = indexEntriesFor(activeItems())
        if (entries.isEmpty() || spacing <= 0f) return
        val centerX = indexBounds.right - indexBarWidth() / 2f
        val start = indexBounds.top

        val current = currentIndexEntry(entries)
        for ((i, entry) in entries.withIndex()) {
            val cy = start + spacing * (i + 0.5f)
            val on = i == current
            if (on) {
                swatchPaint.color = Color.WHITE
                swatchPaint.alpha = ((if (indexScrubbing) 70f else 40f) * fade).toInt()
                canvas.drawCircle(centerX, cy, spacing * 0.5f, swatchPaint)
            }
            val alpha = ((if (on) 255f else 130f) * fade).toInt().coerceIn(0, 255)
            if (entry.hash) {
                val cache = glyphCache ?: continue
                val side = spacing * (if (on) 0.84f else 0.72f) * cache.overscan
                dst.set(centerX - side / 2f, cy - side / 2f, centerX + side / 2f, cy + side / 2f)
                bitmapPaint.alpha = alpha
                canvas.drawBitmap(cache.get(Glyphs.HASH), null, dst, bitmapPaint)
            } else {
                indexPaint.textSize = spacing * (if (on) 0.80f else 0.68f)
                indexPaint.alpha = alpha
                applyLabelShadow(indexPaint)
                canvas.drawText(entry.label, centerX, cy + indexPaint.textSize * 0.36f, indexPaint)
            }
        }
    }

    /** The entry the cursor sits inside, so the strip shows where the list is. */
    private fun currentIndexEntry(entries: List<IndexEntry>): Int {
        val index = activeIndex()
        var found = 0
        for ((i, entry) in entries.withIndex()) {
            if (entry.itemIndex <= index) found = i
        }
        return found
    }

    /**
     * True when the strip took the gesture — the whole of it, from the touch
     * that landed on it to the release. The column must jump from letter to
     * letter here, not scroll along under the finger.
     */
    private fun handleIndexBarTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Being faded out is not being gone: the strip answers wherever
                // it was last laid out, and the touch brings it back into view.
                if (indexBounds.isEmpty || !indexBarAvailable()) return false
                val grab = 14f * scale
                if (event.x < indexBounds.left - grab ||
                    event.y < indexBounds.top - grab ||
                    event.y > indexBounds.bottom + grab
                ) {
                    return false
                }
                stopGlide()
                indexScrubbing = true
                indexAt = -1
                scrubIndex(event.y)
                return true
            }

            MotionEvent.ACTION_MOVE -> if (indexScrubbing) {
                scrubIndex(event.y)
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (indexScrubbing) {
                indexScrubbing = false
                // The wait starts when the finger leaves, not when it last
                // crossed a letter: a finger resting on one must not take the
                // strip away with it as it lifts.
                wakeIndexBar()
                return true
            }
        }
        return indexScrubbing
    }

    /**
     * The column moved, so the strip comes out — or stays out a while longer.
     * Called from everything that scrolls: the finger, the throw, the D-pad and
     * the strip itself.
     */
    private fun wakeIndexBar() {
        if (!indexBar) return
        indexAwake = SystemClock.uptimeMillis()
        invalidate()
    }

    /** Puts the column on the group the finger is on, without travelling there. */
    private fun scrubIndex(y: Float) {
        stopEditingSlider()
        wakeIndexBar()
        val entries = indexEntriesFor(activeItems())
        if (entries.isEmpty() || indexBounds.height() <= 0f) return
        val spacing = indexBounds.height() / entries.size
        val at = floor((y - indexBounds.top) / spacing).toInt().coerceIn(0, entries.size - 1)
        if (at == indexAt) return
        indexAt = at
        val target = entries[at].itemIndex
        if (target != activeIndex()) {
            setActiveIndex(target)
            // A jump is a jump: the column arrives at the letter instead of
            // scrolling past everything between here and it.
            setActivePos(target.toFloat())
            callbacks?.onSound(SOUND_MOVE)
            haptic()
            resetMarquee()
        }
        invalidate()
    }

    /**
     * Where the column [level] slots to the right of the root one stands.
     *
     * The columns are a fixed distance apart, so a deep enough menu would walk
     * off the right edge. Instead of letting it, the whole cross slides left by
     * however much the open column is over the line — and by nothing at all
     * while it still fits, so a menu one or two levels deep looks untouched.
     * The slide follows [depthPos], which is already animated, so opening and
     * closing a column carries the bar with it smoothly.
     */
    private fun columnX(level: Float): Float = crossX + level * catSpacing + depthShift()

    private fun depthShift(): Float {
        if (depthPos <= 0f) return 0f
        // What the open column needs to the right of its icons: its names.
        val room = textLeft + 260f * scale
        val limit = max(crossX * 0.35f, width - insetRight - indexInset - room)
        return min(0f, limit - (crossX + depthPos * catSpacing))
    }

    /**
     * How much of its names a category still holds, [d] slots from the cross
     * point.
     *
     * The names are handed over between the leaving column and the arriving one
     * rather than shown side by side: they are gone by the halfway mark, which
     * is exactly where the cursor changes hands and where the width a column is
     * given changes with it. The cut that width implies therefore always falls
     * on text that has already faded out, and the eye only ever reads the names
     * of the column the bar is actually on.
     */
    private fun labelFocus(d: Float): Float {
        val t = (1f - 2f * abs(d)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun fadeTop(y: Float): Float {
        val start = barY - 2000f * scale
        val end = barY + 26f * scale
        return ((y - start) / (end - start)).coerceIn(0f, 1f)
    }

    private fun fadeBottom(y: Float): Float {
        val edge = height - insetBottom - 46f * scale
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
        // The information page is the screen while it is up, its way out
        // included, for the same reason the panel is.
        if (info.blocksInput) {
            info.handleTouch(event)
            return true
        }
        if (reorder.blocksInput) {
            reorder.handleTouch(event)
            return true
        }
        // An open panel is the whole screen as far as touch goes, its way out
        // included: the tap that dismisses it is spent on the dismissing.
        if (panel.blocksInput) {
            panel.handleTouch(event)
            return true
        }
        // The alphabet strip is touched, not swiped over: it takes the whole
        // gesture so that running a finger down it jumps rather than scrolls.
        if (handleIndexBarTouch(event)) return true
        gesture.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        ) {
            // A bar left on the search column opens it here, at the end of the
            // gesture: taken over halfway through, the search would be pulled
            // about by a finger that is still dragging the bar. A gesture the
            // system took away counts as an end too — the bar is standing on
            // the search either way, and a column with nothing in it is not a
            // place to leave it.
            if (dragging && axis == AXIS_X) settleBarDrag()
            axis = AXIS_NONE
            accX = 0f
            accY = 0f
            // The column stops following the finger and settles on the row it
            // was left nearest to; the animation in onDraw does the settling.
            dragging = false
            invalidate()
        }
        return true
    }

    /** What is left of a movement once the touch slop is taken out of it. */
    private fun pastSlop(distance: Float): Float {
        val slop = touchSlop.toFloat()
        return when {
            distance > slop -> distance - slop
            distance < -slop -> distance + slop
            else -> 0f
        }
    }

    /**
     * Decides what the gesture just recognised actually is.
     *
     * Everything that is a scroll becomes a drag, so the bar tracks the finger;
     * everything else is left to the stepping code, which reads a swipe as one
     * move regardless of how far it went.
     */
    private fun beginDrag() {
        dragging = false
        if (axis == AXIS_X) {
            // Sideways there is only something to drag on the root bar. In a sub
            // column, in the search or on a slider, the swipe means something
            // else entirely and must not move the bar at all.
            if (editingSlider != null || searchOpen || targetDepth > 0) return
            if (categories.size < 2 || catSpacing <= 0f) return
            dragAnchor = catPos
            dragFrom = catIndex
        } else {
            // A vertical swipe leaves a slider behind, and leaving it reads the
            // menu again, so this happens before the column is measured.
            stopEditingSlider()
            if (itemSpacing <= 0f) return
            val items = activeItems()
            if (items.size < 2 || columnPinned(items.size)) return
            dragAnchor = activePos()
        }
        dragging = true
    }

    /**
     * The end of a drag along the bar: the keyboard is handed to the search
     * column if that is where the bar was left, and taken back if the drag
     * carried the bar off it. Not while the finger is still down — a keyboard
     * put up and pulled away again by a bar being dragged past the column would
     * be flicker rather than an answer.
     */
    private fun settleBarDrag() {
        if (searchOpen || catIndex !in categories.indices) return
        syncSearchColumn(dragFrom)
    }

    /** The category bar under the finger, one row of icons pulled sideways. */
    private fun dragBar() {
        if (categories.isEmpty() || catSpacing <= 0f) return
        val last = categories.size - 1
        val raw = dragAnchor + accX / catSpacing
        // Pulled on past the last column, which then is All applications, the
        // bar hands over to the search the way it used to reach the search
        // column standing one step further along.
        if (raw > last + SEARCH_PULL && catIndex == last &&
            categories[last].opensSearch && (!singleColumnSwipe || dragFrom == last)
        ) {
            dragging = false
            accX = 0f
            gestureStepped = true
            openSearch()
            return
        }
        var low = 0f
        var high = last.toFloat()
        if (singleColumnSwipe) {
            low = max(low, dragFrom - 1f)
            high = min(high, dragFrom + 1f)
        }
        catPos = raw.coerceIn(low, high)
        val next = catPos.roundToInt().coerceIn(0, categories.size - 1)
        if (next != catIndex) {
            catIndex = next
            callbacks?.onSound(SOUND_MOVE)
            haptic()
            resetMarquee()
            startCategoryLabel()
        }
        invalidate()
    }

    /**
     * The cursor under the finger, moving row for row with it.
     *
     * The rows follow the finger, the way any list on a touch screen does: a
     * swipe up pulls the column up, bringing the rows below onto the cross
     * point, and a swipe down brings back the ones above. [accY] counts a swipe
     * up as positive, so it goes onto the anchor.
     */
    private fun dragColumn() {
        if (itemSpacing <= 0f) return
        val items = activeItems()
        if (items.isEmpty()) return
        val pos = (dragAnchor + accY / itemSpacing).coerceIn(0f, items.size - 1f)
        setActivePos(pos)
        wakeIndexBar()
        val next = pos.roundToInt().coerceIn(0, items.size - 1)
        val current = activeIndex()
        if (next != current) {
            setActiveIndex(next)
            rowPassed(next > current)
            resetMarquee()
        }
        invalidate()
    }

    /** One swipe, one category: the sideways gestures that are not drags. */
    private fun stepBar() {
        val step = catSpacing * 0.42f
        if (step <= 0f) return
        // Reaching the search, or leaving it, is the whole of the gesture: what
        // is left of a long swipe must not carry the bar on past the column the
        // search was opened on or came back to.
        val wasOpen = searchOpen
        // One step a gesture, when a swipe may only ever cross one column.
        if (singleColumnSwipe && gestureStepped) {
            accX = 0f
            return
        }
        while (accX >= step) {
            accX -= step
            moveHorizontal(1)
            gestureStepped = true
            if (searchOpen != wasOpen || singleColumnSwipe) { accX = 0f; return }
        }
        while (accX <= -step) {
            accX += step
            moveHorizontal(-1)
            gestureStepped = true
            if (searchOpen != wasOpen || singleColumnSwipe) { accX = 0f; return }
        }
    }

    /**
     * Hands the column over from the finger to a coast of its own.
     *
     * It leaves at the speed the finger had — the same rows a second, only
     * measured in rows instead of pixels — and loses that speed smoothly, so a
     * throw carries on from the drag rather than dropping to some pace of its
     * own. A gentle release throws nothing at all: below [FLING_MIN] the column
     * simply settles where it was let go of. Flicking again while the last throw
     * is still fresh leaves faster still, which is how two hundred applications
     * are crossed in a few strokes instead of a few dozen.
     */
    private fun flingColumn(velocityY: Float) {
        val speed = abs(velocityY)
        val now = SystemClock.uptimeMillis()
        if (speed < FLING_MIN || itemSpacing <= 0f) {
            flingStreak = 0
            return
        }
        // A throw carries on the way the drag was going: the rows follow the
        // finger, so a flick up coasts on down the list, towards the last row.
        val direction = if (velocityY < 0) 1f else -1f
        flingStreak = if (now - flingStamp < FLING_STREAK_WINDOW &&
            direction.toInt() == flingDirection
        ) {
            min(flingStreak + 1, 4)
        } else {
            0
        }
        flingStamp = now
        flingDirection = direction.toInt()
        glideVelocity = direction * (speed / itemSpacing) * (1f + flingStreak * 0.6f)
        invalidate()
    }

    /** Ends a coast, leaving the column to settle on the row it reached. */
    private fun stopGlide() {
        if (glideVelocity == 0f) return
        glideVelocity = 0f
        invalidate()
    }

    /**
     * Carries a coasting column one frame further. Returns true while there is
     * still a coast to carry.
     *
     * The cursor follows the rows going by rather than leading them, exactly as
     * it does under a finger: the column is somewhere between two rows at any
     * moment, and the nearest one is what is selected.
     */
    private fun glide(step: Float): Boolean {
        if (glideVelocity == 0f) return false
        val items = activeItems()
        if (items.size < 2 || itemSpacing <= 0f || step <= 0f) {
            stopGlide()
            return false
        }
        val wanted = activePos() + glideVelocity * step
        val reached = wanted.coerceIn(0f, items.size - 1f)
        setActivePos(reached)
        val next = reached.roundToInt().coerceIn(0, items.size - 1)
        val current = activeIndex()
        if (next != current) {
            setActiveIndex(next)
            rowPassed(next > current)
            resetMarquee()
        }
        indexAwake = SystemClock.uptimeMillis()
        glideVelocity *= exp(-FLING_DECAY * step)
        // The ends of the list stop a coast, and so does the last of its speed.
        if (reached != wanted || abs(glideVelocity) < FLING_STOP) stopGlide()
        return true
    }

    /**
     * The tick of one row going past while the column is moving continuously.
     *
     * A fast coast crosses a row every few frames, and a tick each time would be
     * a rattle rather than feedback, so at speed the ticks thin out. A single
     * deliberate move is not this and is never thinned.
     */
    private fun rowPassed(down: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (now - lastRowTick < ROW_TICK_GAP) return
        lastRowTick = now
        callbacks?.onSound(if (down) SOUND_MOVE_DOWN else SOUND_MOVE)
        haptic()
    }

    private fun activeItems(): List<XmbItem> = when {
        searchOpen -> searchItems
        targetDepth == 0 -> categories.getOrNull(catIndex)?.items ?: emptyList()
        else -> levels.getOrNull(targetDepth - 1)?.items ?: emptyList()
    }

    /** Rows the screen has room for, counting the one on the cross point. */
    private fun visibleRows(): Int {
        if (itemSpacing <= 0f || height <= 0) return 0
        val room = height - insetBottom - 46f * scale - selY
        if (room < 0f) return 1
        return floor(room / itemSpacing).toInt() + 1
    }

    /**
     * True when a column is not to be scrolled at all.
     *
     * With tap control a list that already fits under its category icon has
     * nothing to scroll to: every row can be reached by touching it, so the
     * column simply stays where it is instead of sliding under the finger.
     */
    private fun columnPinned(size: Int): Boolean = tapMode && size in 1..visibleRows()

    /** Where a column settles: on its cursor, or on its first row when pinned. */
    private fun columnTarget(items: List<XmbItem>, index: Int): Float =
        if (columnPinned(items.size)) 0f else index.toFloat()

    private fun activeIndex(): Int = when {
        searchOpen -> searchIndex
        targetDepth == 0 -> catItemIndex.getOrNull(catIndex) ?: 0
        else -> levels.getOrNull(targetDepth - 1)?.index ?: 0
    }

    private fun setActiveIndex(index: Int) {
        when {
            searchOpen -> searchIndex = index
            targetDepth == 0 -> if (catIndex in catItemIndex.indices) catItemIndex[catIndex] = index
            else -> levels.getOrNull(targetDepth - 1)?.index = index
        }
    }

    /** Where the active column stands right now, cursor rows included. */
    private fun activePos(): Float = when {
        searchOpen -> searchItemPos
        targetDepth == 0 -> catItemPos.getOrNull(catIndex) ?: 0f
        else -> levels.getOrNull(targetDepth - 1)?.pos ?: 0f
    }

    private fun setActivePos(pos: Float) {
        when {
            searchOpen -> searchItemPos = pos
            targetDepth == 0 -> if (catIndex in catItemPos.indices) catItemPos[catIndex] = pos
            else -> levels.getOrNull(targetDepth - 1)?.pos = pos
        }
    }

    private fun moveVertical(delta: Int) {
        stopEditingSlider()
        val items = activeItems()
        if (items.isEmpty()) return
        val current = activeIndex()
        val next = (current + delta).coerceIn(0, items.size - 1)
        if (next == current) return
        setActiveIndex(next)
        callbacks?.onSound(if (delta > 0) SOUND_MOVE_DOWN else SOUND_MOVE)
        haptic()
        resetMarquee()
        wakeIndexBar()
        invalidate()
    }

    private fun moveHorizontal(delta: Int) {
        // The search is the only thing on screen, so there is nowhere sideways
        // to go: swiping back the way it came in leaves it, and leaves it on the
        // column it was opened from, see [closeSearch].
        if (searchOpen) {
            if (delta < 0) closeSearch()
            return
        }
        if (targetDepth > 0) {
            if (delta < 0) {
                goBack()
            } else {
                val item = activeItems().getOrNull(activeIndex()) ?: return
                // Both of these open something to the right of where they
                // stand, so both answer to being pushed that way.
                if (item.action is XmbAction.Submenu || item.action is XmbAction.Options ||
                    item.action is XmbAction.Reorder
                ) {
                    activate(item, selectedIconRect())
                }
            }
            return
        }
        if (categories.isEmpty()) return
        val next = (catIndex + delta).coerceIn(0, categories.size - 1)
        if (next == catIndex) {
            // One step past the last column: All applications leads on into
            // the search when the bar has no column for it.
            if (delta > 0 && categories[catIndex].opensSearch) openSearch()
            return
        }
        val from = catIndex
        catIndex = next
        callbacks?.onSound(SOUND_MOVE)
        haptic()
        resetMarquee()
        startCategoryLabel()
        invalidate()
        // The search column is stepped onto like any other; what it does that
        // the others do not is take the keyboard with the bar.
        syncSearchColumn(from)
    }

    private fun setSliderFromX(x: Float) {
        val slider = editingSlider ?: return
        val fraction = ((x - 24f * scale) / (width - 48f * scale)).coerceIn(0f, 1f)
        val value = (slider.minimum + (slider.maximum - slider.minimum) * fraction).toInt()
        if (value != slider.value()) slider.apply(value)
        invalidate()
    }

    private fun adjustSlider(direction: Int): Boolean {
        val slider = editingSlider ?: return false
        val step = max(1, (slider.maximum - slider.minimum) / 70)
        val value = (slider.value() + direction * step).coerceIn(slider.minimum, slider.maximum)
        if (value != slider.value()) slider.apply(value)
        invalidate()
        return true
    }

    private fun activateSelected() {
        val item = activeItems().getOrNull(activeIndex()) ?: return
        activate(item, selectedIconRect())
    }

    /** Short tick so flipping through the bar/columns is felt, not only heard. */
    private fun haptic() {
        try {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } catch (t: Throwable) {
            // feedback is optional
        }
    }

    /** The active column always settles on the cross point. */
    private fun selectedIconRect(): Rect =
        iconRect(columnX(targetDepth.toFloat()) + itemOffsetX, selY)

    /** Bounds of a selected size icon centred on the given point. */
    private fun iconRect(cx: Float, cy: Float): Rect {
        val half = itemIconSel / 2f
        val halfWidth = half * IconCache.aspect(appIconMode)
        return Rect(
            (cx - halfWidth).toInt(),
            (cy - half).toInt(),
            (cx + halfWidth).toInt(),
            (cy + half).toInt()
        )
    }

    // ------------------------------------------------------------- tap mode

    /** Routes a tap to the category icon or the row it landed on. */
    private fun tapAt(x: Float, y: Float) {
        categoryTargets.firstOrNull { it.bounds.contains(x, y) }?.let {
            tapCategory(it.index)
            return
        }
        itemTargets.firstOrNull { it.bounds.contains(x, y) }?.let {
            tapItem(it)
            return
        }
        // The band left of the search column is the way back out of it, the
        // same one an open sub column offers.
        if (searchOpen && y > barY + catIconSel && x < columnX(0f) + itemOffsetX - itemIconSel) {
            closeSearch()
            return
        }
        // Everything to the left of an open sub column still belongs to its
        // parent, so touching it steps back out, exactly like the right swipe.
        if (targetDepth > 0 &&
            y > barY + catIconSel &&
            x < columnX(targetDepth.toFloat()) + itemOffsetX - itemIconSel
        ) {
            goBack()
            return
        }
        // A tap on the empty part of the wave is not a request to open anything.
    }

    private fun tapCategory(index: Int) {
        if (index !in categories.indices) return
        val collapsing = targetDepth != 0
        if (!collapsing && index == catIndex) {
            // Touching All applications once it is open is reaching for the
            // search, while the bar has no search column of its own.
            if (categories[index].opensSearch) openSearch()
            return
        }
        stopEditingSlider()
        // Reaching for the bar means leaving any open sub column behind.
        if (collapsing) targetDepth = 0
        val moved = index != catIndex
        val from = catIndex
        catIndex = index
        callbacks?.onSound(if (moved) SOUND_MOVE else SOUND_BACK)
        haptic()
        resetMarquee()
        if (moved) startCategoryLabel()
        invalidate()
        // Touching the search icon is reaching for the search: the keyboard
        // comes up where the bar lands, as it does however the bar got there.
        syncSearchColumn(from)
    }

    private fun tapItem(target: HitTarget) {
        // Touching anything but the slider being dragged leaves it, and leaving
        // it reads the menu again, so the row is looked up after that.
        if (activeItems().getOrNull(target.index)?.action !== editingSlider) stopEditingSlider()
        val item = activeItems().getOrNull(target.index) ?: return
        // A sub column grows out of its parent row, so that row does have to
        // travel to the cross point first. Everything else opens where it
        // stands: with tap control the column is scrolled by swiping it, not
        // by touching what is in it.
        if (item.action is XmbAction.Submenu && target.index != activeIndex()) {
            setActiveIndex(target.index)
            haptic()
        }
        // The launch animation grows out of the row that was actually touched.
        activate(item, iconRect(target.iconX, target.iconY))
    }

    private fun activate(item: XmbItem, source: Rect) {
        when (val action = item.action) {
            is XmbAction.Submenu -> {
                val children = action.provider()
                if (children.isEmpty()) return
                while (levels.size > targetDepth) levels.removeAt(levels.size - 1)
                // A list of values opens on the value in use; a list that has no
                // such row (an application list, a set of moves) opens on top.
                val start = max(0, children.indexOfFirst { it.current })
                levels.add(SubLevel(action.provider, children, start))
                targetDepth = levels.size
                callbacks?.onSound(SOUND_ENTER)
            }

            is XmbAction.Launch -> {
                action.start(source)
            }

            is XmbAction.Command -> {
                callbacks?.onSound(SOUND_ENTER)
                action.perform()
                rebuild()
            }

            is XmbAction.Options -> {
                openPanel(item.label, action.provider())
            }

            is XmbAction.Reorder -> {
                openReorder(item.label, item.glyph, action)
            }

            is XmbAction.Info -> {
                // Headed by the row it was opened from, icon and name both, so
                // the page says which door it is on the other side of.
                openInfo(item.label, item.glyph, action.provider())
            }

            is XmbAction.Slider -> {
                editingSlider = action
                callbacks?.onSound(SOUND_ENTER)
            }

            XmbAction.Back -> goBack()
            XmbAction.None -> Unit
        }
        resetMarquee()
        invalidate()
    }

    private fun resetMarquee() {
        marqueeStart = SystemClock.uptimeMillis()
        resetSelectionTimer()
    }

    private fun resetSelectionTimer() {
        selectedItemSince = SystemClock.uptimeMillis()
    }
}
