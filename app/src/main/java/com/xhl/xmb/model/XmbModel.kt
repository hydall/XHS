package com.xhl.xmb.model

import android.graphics.Rect
import android.graphics.drawable.Drawable

/**
 * What happens when the cross-point item is activated.
 *
 * The view itself only knows how to open and close sub columns; everything
 * else is handed back to the host so that the menu tree stays declarative.
 */
sealed class XmbAction {

    /** Opens a new column to the right, exactly like Settings > Display Settings on a PS3. */
    class Submenu(val provider: () -> List<XmbItem>) : XmbAction()

    /** Starts an app / intent. Gets the on screen bounds of the icon for the zoom animation. */
    class Launch(val start: (Rect) -> Unit) : XmbAction()

    /** Immediate action (toggle, colour change...). The menu is rebuilt afterwards. */
    class Command(val perform: () -> Unit) : XmbAction()

    /**
     * A handful of values the row can be set to, shown in the panel rather
     * than stepped through one activation at a time: the panel says what the
     * choices are and which one is in use, instead of leaving the user to
     * cycle round until the wanted one comes up.
     *
     * The rows it hands back are ordinary items, and one of them carries
     * [XmbItem.current].
     */
    class Options(val provider: () -> List<XmbItem>) : XmbAction()

    /** A value adjusted directly by dragging horizontally on its selected row. */
    class Slider(
        val minimum: Int,
        val maximum: Int,
        val value: () -> Int,
        val apply: (Int) -> Unit
    ) : XmbAction()

    /** Closes the current sub column. */
    object Back : XmbAction()

    object None : XmbAction()
}

/**
 * A single row of the vertical bar.
 *
 * Exactly one of [glyph], [swatch] or [iconLoader] is used to paint the icon.
 */
class XmbItem(
    val id: String,
    val label: String,
    val sub: String? = null,
    /**
     * The row holding the value the setting is set to right now. A column that
     * has one opens on it instead of on its first row, the way the console
     * puts the cursor on the option that is already in use.
     */
    val current: Boolean = false,
    /** Key of a built in vector glyph, see [com.xhl.xmb.ui.Glyphs]. */
    val glyph: String? = null,
    /** Solid colour disc, used by the theme colour picker. */
    val swatch: Int? = null,
    /**
     * A disc whose colour is read again on every frame, for the rows of the RGB
     * picker: they are dragged, and the colour they stand for changes under the
     * finger, which a [swatch] fixed when the menu was built could not show.
     */
    val swatchOf: (() -> Int)? = null,
    /** Cache key of an application icon. */
    val iconKey: String? = null,
    /** Loads the application icon lazily, off the main thread. */
    val iconLoader: (() -> Drawable?)? = null,
    /** Loads the Android TV banner, used by the wide icon style. */
    val bannerLoader: (() -> Drawable?)? = null,
    val action: XmbAction = XmbAction.None,
    /** Long press payload (used for app info / uninstall). */
    val packageName: String? = null
)

/** One column of the horizontal bar. */
class XmbCategory(
    val id: String,
    val label: String,
    val glyph: String,
    val items: List<XmbItem>,
    /**
     * The column the search lives in. It has no rows of its own: standing on it
     * is the search, so the bar opens it on arrival and puts itself back on the
     * column it came from when the search is left.
     */
    val search: Boolean = false
)
