package com.xhl.xmb.data

import android.content.Context
import android.content.SharedPreferences
import com.xhl.xmb.theme.MaterialYou
import com.xhl.xmb.theme.XmbTheme
import com.xhl.xmb.theme.XmbThemes
import com.xhl.xmb.ui.Glyphs

class Prefs(context: Context) {

    private val appContext: Context = context.applicationContext

    private val sp: SharedPreferences =
        appContext.getSharedPreferences("xmb", Context.MODE_PRIVATE)

    var themeId: String
        get() = sp.getString(K_THEME, XmbThemes.AUTO) ?: XmbThemes.AUTO
        set(v) = sp.edit().putString(K_THEME, v).apply()

    /**
     * The colour mixed in the RGB picker, with the alpha it is stored with left
     * alone. It is kept whether or not the mixed gradient is the one in use, so
     * going off to a preset and back does not lose it.
     */
    var customColor: Int
        get() = sp.getInt(K_CUSTOM_COLOR, XmbThemes.DEFAULT_CUSTOM)
        set(v) = sp.edit().putInt(K_CUSTOM_COLOR, v).apply()

    /**
     * The colour Android took from the wallpaper, or null where the system has
     * none — that is the whole of what the Material You gradient is built out
     * of, and it is read from the system rather than stored here.
     */
    fun materialYouColor(): Int? = MaterialYou.color(appContext)

    /** The gradient in use, whichever of the ways of choosing one it came from. */
    fun theme(): XmbTheme = XmbThemes.resolve(themeId, customColor, materialYouColor())

    /**
     * 0 = the wave, 1 = the wallpaper Android itself shows, 2 = the wave drawn
     * over that wallpaper.
     */
    var backgroundMode: Int
        get() {
            val raw = sp.getInt(K_BACKGROUND_MODE, BACKGROUND_WAVE)
            return if (raw == BACKGROUND_PSP) {
                waveType = WAVE_TYPE_PSP
                BACKGROUND_WAVE.also {
                    sp.edit().putInt(K_BACKGROUND_MODE, it).apply()
                }
            } else {
                raw.coerceIn(BACKGROUND_WAVE, BACKGROUND_WAVE_ON_WALLPAPER)
            }
        }
        set(v) = sp.edit().putInt(
            K_BACKGROUND_MODE, v.coerceIn(BACKGROUND_WAVE, BACKGROUND_WAVE_ON_WALLPAPER)
        ).apply()

    /** 0 = PS3 (XMB), 1 = PSP. */
    var waveType: Int
        get() = sp.getInt(K_WAVE_TYPE, WAVE_TYPE_PS3).coerceIn(WAVE_TYPE_PS3, WAVE_TYPE_PSP)
        set(v) = sp.edit().putInt(
            K_WAVE_TYPE, v.coerceIn(WAVE_TYPE_PS3, WAVE_TYPE_PSP)
        ).apply()

    /** Percentage of black laid over the wallpaper. */
    var wallpaperDim: Int
        get() = sp.getInt(K_WALLPAPER_DIM, 35).coerceIn(0, 90)
        set(v) = sp.edit().putInt(K_WALLPAPER_DIM, v.coerceIn(0, 90)).apply()

    /** Percentage of the strongest blur applied to the wallpaper. */
    var wallpaperBlur: Int
        get() = sp.getInt(K_WALLPAPER_BLUR, 0).coerceIn(0, 100)
        set(v) = sp.edit().putInt(K_WALLPAPER_BLUR, v.coerceIn(0, 100)).apply()

    /** 0 = slow, 1 = normal, 2 = fast */
    var waveSpeed: Int
        get() = sp.getInt(K_SPEED, 1).coerceIn(0, 2)
        set(v) = sp.edit().putInt(K_SPEED, v.coerceIn(0, 2)).apply()

    /** 0 = low, 1 = normal, 2 = high */
    var waveAmount: Int
        get() = sp.getInt(K_AMOUNT, 1).coerceIn(0, 2)
        set(v) = sp.edit().putInt(K_AMOUNT, v.coerceIn(0, 2)).apply()

    /** 0 = follow the clock, 1 = always day, 2 = always night */
    var dayNight: Int
        get() = sp.getInt(K_DAY_NIGHT, 0).coerceIn(0, 2)
        set(v) = sp.edit().putInt(K_DAY_NIGHT, v.coerceIn(0, 2)).apply()

    var particles: Boolean
        get() = sp.getBoolean(K_PARTICLES, true)
        set(v) = sp.edit().putBoolean(K_PARTICLES, v).apply()

    /**
     * Whether the sparkles are actually drawn. The handheld's background has
     * none of its own — the two drifting sheets are the whole of it — so they
     * are off there whatever the switch says, and the switch is not offered.
     * The stored value is left untouched, so the console's wave comes back with
     * the sparkles exactly as they were left.
     */
    fun particlesDrawn(): Boolean = particles && waveType != WAVE_TYPE_PSP

    var sounds: Boolean
        get() = sp.getBoolean(K_SOUNDS, true)
        set(v) = sp.edit().putBoolean(K_SOUNDS, v).apply()

    var fullscreen: Boolean
        get() = sp.getBoolean(K_FULLSCREEN, false)
        set(v) = sp.edit().putBoolean(K_FULLSCREEN, v).apply()

    var forceLandscape: Boolean
        get() = sp.getBoolean(K_LANDSCAPE, false)
        set(v) = sp.edit().putBoolean(K_LANDSCAPE, v).apply()

    /**
     * The clock in the corner, as one setting: 0 = none, 1 = the PS3 panel,
     * 2 = the compact modern one, 3 = the PSP status line with its battery.
     * It used to be a switch with a style beside it, and a launcher that has
     * been updated is read back out of those two.
     */
    var clockMode: Int
        get() {
            val stored = sp.getInt(K_CLOCK_MODE, -1)
            if (stored in CLOCK_OFF..CLOCK_PSP) return stored
            if (!sp.getBoolean(K_CLOCK, true)) return CLOCK_OFF
            return if (sp.getBoolean(K_ORIGINAL_CLOCK_STYLE, true)) CLOCK_ORIGINAL else CLOCK_MODERN
        }
        set(v) = sp.edit().putInt(K_CLOCK_MODE, v.coerceIn(CLOCK_OFF, CLOCK_PSP)).apply()

    /** Percentage of the standard XMB text size. */
    var textSize: Int
        get() = scaledPreference(K_TEXT_SIZE)
        set(v) = sp.edit().putInt(K_TEXT_SIZE, v.coerceIn(70, 140)).apply()

    /** Percentage of the standard XMB icon size. */
    var iconSize: Int
        get() = scaledPreference(K_ICON_SIZE)
        set(v) = sp.edit().putInt(K_ICON_SIZE, v.coerceIn(70, 140)).apply()

    /** 0 = swipe the cursor around, 1 = pick categories and items by tapping them. */
    var controlMode: Int
        get() = sp.getInt(K_CONTROL_MODE, CONTROL_SWIPE).coerceIn(CONTROL_SWIPE, CONTROL_TAP)
        set(v) = sp.edit().putInt(K_CONTROL_MODE, v.coerceIn(CONTROL_SWIPE, CONTROL_TAP)).apply()

    /** 0 = a label under the current category only, 1 = under every category. */
    var categoryLabels: Int
        get() = sp.getInt(K_CATEGORY_LABELS, LABELS_CURRENT).coerceIn(LABELS_CURRENT, LABELS_ALL)
        set(v) = sp.edit()
            .putInt(K_CATEGORY_LABELS, v.coerceIn(LABELS_CURRENT, LABELS_ALL)).apply()

    /**
     * The strip of initials down the right edge of a long application list.
     * Off unless asked for: the bar is a jump list, not part of the cross.
     */
    var indexBar: Boolean
        get() = sp.getBoolean(K_INDEX_BAR, false)
        set(v) = sp.edit().putBoolean(K_INDEX_BAR, v).apply()

    /** 0 = the PS3 columns, 1 = Settings, the user's own columns and All applications. */
    var categoryMode: Int
        get() = sp.getInt(K_CATEGORY_MODE, CATEGORY_STANDARD)
            .coerceIn(CATEGORY_STANDARD, CATEGORY_CUSTOM)
        set(v) = sp.edit()
            .putInt(K_CATEGORY_MODE, v.coerceIn(CATEGORY_STANDARD, CATEGORY_CUSTOM)).apply()

    /**
     * The column the launcher opens on: when it starts with the phone, and when
     * Home is asked for again with the bar already all there is.
     *
     * An id of the bar, see MenuBuilder — "apps", "custom_c1234", "search". Empty
     * means there is no favourite, and the launcher opens where it always did.
     */
    var favoriteCategory: String
        get() = sp.getString(K_FAVORITE_CATEGORY, DEFAULT_FAVORITE) ?: DEFAULT_FAVORITE
        set(v) = sp.edit().putString(K_FAVORITE_CATEGORY, v).apply()

    /**
     * The search column, always the last one on the bar. The search is also
     * reached by going back from the bar, so it can be switched off here without
     * putting it out of reach.
     */
    var searchCategory: Boolean
        get() = sp.getBoolean(K_SEARCH_CATEGORY, true)
        set(v) = sp.edit().putBoolean(K_SEARCH_CATEGORY, v).apply()

    /** The columns built in Settings, in the order they appear on the bar. */
    var customCategories: List<CustomCategory>
        get() = CustomCategory.parse(sp.getString(K_CUSTOM_CATEGORIES, null))
        set(v) = sp.edit().putString(K_CUSTOM_CATEGORIES, CustomCategory.encode(v)).apply()

    fun customCategory(id: String): CustomCategory? = customCategories.firstOrNull { it.id == id }

    fun addCustomCategory(name: String, glyph: String = Glyphs.FOLDER) {
        val id = "c" + System.currentTimeMillis().toString(36)
        customCategories = customCategories + CustomCategory(id, name, glyph, emptyList())
    }

    fun removeCustomCategory(id: String) {
        customCategories = customCategories.filter { it.id != id }
    }

    private fun updateCustomCategory(id: String, edit: (CustomCategory) -> CustomCategory) {
        customCategories = customCategories.map { if (it.id == id) edit(it) else it }
    }

    fun renameCustomCategory(id: String, name: String) = updateCustomCategory(id) { it.withName(name) }

    fun setCustomCategoryGlyph(id: String, glyph: String) =
        updateCustomCategory(id) { it.withGlyph(glyph) }

    /** Assigns the package to the column, or takes it back out of it. */
    fun toggleCustomCategoryApp(id: String, packageName: String) =
        updateCustomCategory(id) { it.toggle(packageName) }

    /** Moves the column [delta] places along the bar. */
    fun moveCustomCategory(id: String, delta: Int) {
        val list = ArrayList(customCategories)
        val from = list.indexOfFirst { it.id == id }
        if (from < 0) return
        moveCustomCategoryTo(list, from, from + delta)
    }

    /** Moves the column to one end of the bar. */
    fun moveCustomCategoryToEdge(id: String, toStart: Boolean) {
        val list = ArrayList(customCategories)
        val from = list.indexOfFirst { it.id == id }
        if (from < 0) return
        moveCustomCategoryTo(list, from, if (toStart) 0 else list.size - 1)
    }

    private fun moveCustomCategoryTo(list: ArrayList<CustomCategory>, from: Int, index: Int) {
        val to = index.coerceIn(0, list.size - 1)
        if (to == from) return
        list.add(to, list.removeAt(from))
        customCategories = list
    }

    fun moveCustomCategoryApp(id: String, packageName: String, delta: Int) =
        updateCustomCategory(id) { it.move(packageName, delta) }

    fun moveCustomCategoryAppToEdge(id: String, packageName: String, toStart: Boolean) =
        updateCustomCategory(id) {
            it.moveTo(packageName, if (toStart) 0 else it.packages.size - 1)
        }

    /** 0 = wide, 1 = round, 2 = square, 3 = rounded, 4 = glass. */
    var appIconMode: Int
        get() = sp.getInt(K_APP_ICON_MODE, APP_ICON_TV).coerceIn(APP_ICON_TV, APP_ICON_GLASS)
        set(v) = sp.edit().putInt(K_APP_ICON_MODE, v.coerceIn(APP_ICON_TV, APP_ICON_GLASS)).apply()

    /** Vertical category offset in base XMB units. */
    var categoryVerticalOffset: Int
        get() = offsetPreference(K_CATEGORY_VERTICAL_OFFSET)
        set(v) = sp.edit().putInt(K_CATEGORY_VERTICAL_OFFSET, v.coerceIn(-120, 120)).apply()

    /** Shared horizontal offset for category icons and their item columns. */
    var itemHorizontalOffset: Int
        get() = offsetPreference(K_ITEM_HORIZONTAL_OFFSET)
        set(v) = sp.edit().putInt(K_ITEM_HORIZONTAL_OFFSET, v.coerceIn(-120, 120)).apply()

    /**
     * Whether the night half of the theme is the one in use. Over the wallpaper
     * there is no gradient to be day or night — only the ribbons carry the
     * colour — and the switch is not offered there, so the colour is the one
     * that was picked rather than what the clock would have made of it.
     */
    fun night(): Boolean =
        backgroundMode != BACKGROUND_WAVE_ON_WALLPAPER && XmbThemes.isNight(dayNight)

    fun reset() {
        sp.edit().clear().apply()
    }

    /** Multiplier applied to the wave animation clock. */
    fun waveSpeedFactor(): Float = when (waveSpeed) {
        0 -> 0.55f
        2 -> 1.8f
        else -> 1f
    }

    /** Multiplier applied to the wave brightness. */
    fun waveAmountFactor(): Float = when (waveAmount) {
        0 -> 0.6f
        2 -> 1.45f
        else -> 1f
    }

    private fun scaledPreference(key: String): Int {
        val value = sp.getInt(key, 100)
        return if (value in 0..2) 80 + value * 20 else value.coerceIn(70, 140)
    }

    private fun offsetPreference(key: String): Int {
        val value = sp.getInt(key, 0)
        return if (value in -1..1) value * 54 else value.coerceIn(-120, 120)
    }

    companion object {
        const val K_THEME = "theme"
        const val K_CUSTOM_COLOR = "custom_color"
        const val K_BACKGROUND_MODE = "background_mode"
        const val K_WALLPAPER_DIM = "wallpaper_dim"
        const val K_WALLPAPER_BLUR = "wallpaper_blur"
        const val K_SPEED = "wave_speed"
        const val K_AMOUNT = "wave_amount"
        const val K_DAY_NIGHT = "day_night"
        const val K_PARTICLES = "particles"
        const val K_SOUNDS = "sounds"
        const val K_FULLSCREEN = "fullscreen"
        const val K_LANDSCAPE = "landscape"
        const val K_CLOCK_MODE = "clock_mode"

        /** The two switches the clock was before, still read when it has not been set since. */
        const val K_CLOCK = "clock"
        const val K_ORIGINAL_CLOCK_STYLE = "original_clock_style"
        const val K_TEXT_SIZE = "text_size"
        const val K_ICON_SIZE = "icon_size"
        const val K_CONTROL_MODE = "control_mode"
        const val K_CATEGORY_MODE = "category_mode"
        const val K_CATEGORY_LABELS = "category_labels"
        const val K_INDEX_BAR = "index_bar"
        const val K_CUSTOM_CATEGORIES = "custom_categories"
        const val K_FAVORITE_CATEGORY = "favorite_category"
        const val K_SEARCH_CATEGORY = "search_category"
        const val K_APP_ICON_MODE = "app_icon_mode"
        const val K_CATEGORY_VERTICAL_OFFSET = "category_vertical_offset"
        const val K_ITEM_HORIZONTAL_OFFSET = "item_horizontal_offset"
        const val K_WAVE_TYPE = "wave_type"

        const val BACKGROUND_WAVE = 0
        const val BACKGROUND_WALLPAPER = 1
        const val BACKGROUND_WAVE_ON_WALLPAPER = 2

        /** The handheld's background: a corner gradient under two drifting sheets.
         *  Kept for migration — no longer a background mode of its own. */
        const val BACKGROUND_PSP = 3

        const val WAVE_TYPE_PS3 = 0
        const val WAVE_TYPE_PSP = 1

        /** Whether the Android wallpaper is what lies behind the cross. */
        fun wallpaperBehind(mode: Int): Boolean =
            mode == BACKGROUND_WALLPAPER || mode == BACKGROUND_WAVE_ON_WALLPAPER

        /**
         * Whether the background draws a gradient of its own — the one thing
         * the day and night halves of a theme are a choice between.
         */
        fun hasGradient(mode: Int): Boolean = mode == BACKGROUND_WAVE

        const val CONTROL_SWIPE = 0
        const val CONTROL_TAP = 1

        const val CATEGORY_STANDARD = 0
        const val CATEGORY_CUSTOM = 1

        /** Both flavours of the bar have this column, so it is a favourite that always exists. */
        const val DEFAULT_FAVORITE = "apps"

        const val LABELS_CURRENT = 0
        const val LABELS_ALL = 1

        const val CLOCK_OFF = 0
        const val CLOCK_ORIGINAL = 1
        const val CLOCK_MODERN = 2
        const val CLOCK_PSP = 3

        const val APP_ICON_TV = 0
        const val APP_ICON_ROUND = 1
        const val APP_ICON_SQUARE = 2
        const val APP_ICON_MATERIAL_YOU = 3

        /**
         * The themed icon of Material You, cut out of the wave as glass —
         * the shape of the application without the plate it usually sits on.
         */
        const val APP_ICON_GLASS = 4
    }
}
