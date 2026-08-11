package com.xhl.xmb.data

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import com.xhl.xmb.R
import com.xhl.xmb.model.XmbAction
import com.xhl.xmb.model.XmbCategory
import com.xhl.xmb.model.XmbItem
import com.xhl.xmb.theme.XmbThemes
import com.xhl.xmb.ui.Glyphs
import java.text.Collator
import java.util.Locale

/**
 * Builds the XMB tree: the columns of the horizontal bar in the order the PS3
 * uses, plus the Settings sub menus.
 *
 * The bar comes in two flavours, see [Prefs.categoryMode]: the automatic PS3
 * columns, or Settings plus whatever columns the user built themselves plus
 * All applications.
 */
class MenuBuilder(
    private val context: Context,
    private val prefs: Prefs,
    private val host: Host
) {

    interface Host {
        fun launchApp(entry: AppRepository.Entry, source: Rect)
        fun launchIntent(intent: Intent, source: Rect)
        fun onThemeChanged()
        fun onDisplayPrefsChanged()
        fun onAppIconModeChanged()
        /** The bar has to be rebuilt: a column was added, edited or removed. */
        fun onCustomCategoriesChanged()
        /** Opens the search over everything installed, as the second Home does. */
        fun openSearch()
        fun createCustomCategory()
        fun renameCustomCategory(id: String, currentName: String)
        fun deleteCustomCategory(id: String, name: String)
        /** Puts everything back the way it shipped, once the user has agreed to it. */
        fun resetSettings()
        /**
         * Whether the wallpaper behind the cross can be blurred at all on this
         * device, in the background it is being shown in. A slider that cannot
         * do anything says so rather than moving for nothing.
         */
        fun wallpaperBlurWorks(): Boolean
    }

    /**
     * One column of the bar without its contents: what it is called and where it
     * stands. A column the user built carries itself along in [custom], so the
     * assignments are read out of the preferences once per bar and not once per
     * column.
     */
    class BarCategory(
        val id: String,
        val label: String,
        val glyph: String,
        val custom: CustomCategory? = null
    )

    @Volatile
    private var apps: List<AppRepository.Entry> = emptyList()

    /** Rebuilds the tree from the applications loaded last, after a setting changed. */
    fun rebuild(): List<XmbCategory> = build(apps)

    fun build(installed: List<AppRepository.Entry>): List<XmbCategory> {
        apps = installed
        return barCategories().map { XmbCategory(it.id, it.label, it.glyph, itemsFor(it)) }
    }

    /**
     * The bar itself: the PS3 columns or Settings plus the user's own, and the
     * search always at the very end of either.
     *
     * This is the one place the bar is described, so the favourite column can be
     * picked from the same list the bar is built from.
     */
    fun barCategories(): List<BarCategory> {
        val columns = ArrayList<BarCategory>()
        if (prefs.categoryMode == Prefs.CATEGORY_CUSTOM) {
            columns.add(BarCategory("settings", s(R.string.cat_settings), Glyphs.SETTINGS))
            columns.add(BarCategory("apps", s(R.string.cat_all_apps), Glyphs.APPS))
            for (category in prefs.customCategories) {
                columns.add(
                    BarCategory(
                        "custom_" + category.id,
                        category.name.ifBlank { s(R.string.cc_untitled) },
                        category.glyph,
                        category
                    )
                )
            }
        } else {
            columns.add(BarCategory("settings", s(R.string.cat_settings), Glyphs.SETTINGS))
            columns.add(BarCategory("photo", s(R.string.cat_photo), Glyphs.PHOTO))
            columns.add(BarCategory("music", s(R.string.cat_music), Glyphs.MUSIC))
            columns.add(BarCategory("video", s(R.string.cat_video), Glyphs.VIDEO))
            columns.add(BarCategory("game", s(R.string.cat_game), Glyphs.GAME))
            columns.add(BarCategory("apps", s(R.string.cat_apps), Glyphs.APPS))
            columns.add(BarCategory("network", s(R.string.cat_network), Glyphs.NETWORK))
            columns.add(BarCategory("friends", s(R.string.cat_friends), Glyphs.FRIENDS))
        }
        // Last on the bar whatever the bar is made of, so it is always found in
        // the same place: one step past the end of everything else.
        if (prefs.searchCategory) {
            columns.add(BarCategory(SEARCH_CATEGORY, s(R.string.search_title), Glyphs.SEARCH))
        }
        return columns
    }

    private fun itemsFor(category: BarCategory): List<XmbItem> = when (category.id) {
        "settings" -> settingsItems()
        "apps" -> allApps()
        "photo" -> group(AppRepository.Group.PHOTO)
        "music" -> group(AppRepository.Group.MUSIC)
        "video" -> group(AppRepository.Group.VIDEO)
        "game" -> group(AppRepository.Group.GAME)
        "network" -> group(AppRepository.Group.NETWORK)
        "friends" -> group(AppRepository.Group.FRIENDS)
        SEARCH_CATEGORY -> searchColumn()
        else -> category.custom?.let { customItems(it) } ?: listOf(emptyItem())
    }

    /**
     * The search column: one row, and opening it hands the whole screen over to
     * the search, the same one going back from the bar opens.
     */
    private fun searchColumn(): List<XmbItem> = listOf(
        XmbItem(
            id = "search_open",
            label = s(R.string.search_title),
            sub = s(R.string.search_title_sub),
            glyph = Glyphs.SEARCH,
            // Not a Command: this opens something instead of changing a value,
            // so the menu is not read again behind it and it keeps one sound.
            action = XmbAction.Launch { host.openSearch() }
        )
    )

    // -------------------------------------------------------------- columns

    private fun group(g: AppRepository.Group): List<XmbItem> {
        val items = apps.filter { it.group == g }.map { appItem(it) }
        return items.ifEmpty { listOf(emptyItem()) }
    }

    private fun allApps(): List<XmbItem> {
        val items = apps.map { appItem(it) }
        return items.ifEmpty { listOf(emptyItem()) }
    }

    /** The assigned applications, in the order the column stores them. */
    private fun customItems(category: CustomCategory): List<XmbItem> {
        val items = assigned(category).map { appItem(it) }
        return items.ifEmpty { listOf(emptyCustomItem()) }
    }

    /**
     * The entries of a column, ordered by the column and not by name. A package
     * can have more than one launcher entry; those keep their own order.
     */
    private fun assigned(category: CustomCategory): List<AppRepository.Entry> {
        val byPackage = apps.groupBy { it.packageName }
        return category.packages.flatMap { byPackage[it].orEmpty() }
    }

    // --------------------------------------------------------------- search

    /**
     * Everything installed that answers to [query], best match first.
     *
     * A name that starts with what was typed comes before one that only has a
     * word starting with it, which comes before a name that merely contains it;
     * the package name is searched last, so typing "vending" still finds the
     * Play Store. An empty query is simply the whole list, so the search opens
     * on something rather than on nothing.
     */
    fun searchItems(query: String): List<XmbItem> {
        val needle = query.trim().lowercase(Locale.getDefault())
        if (needle.isEmpty()) return allApps()
        val collator = Collator.getInstance()
        val found = apps
            .mapNotNull { entry -> rank(entry, needle)?.let { entry to it } }
            .sortedWith(
                Comparator<Pair<AppRepository.Entry, Int>> { a, b ->
                    if (a.second != b.second) a.second - b.second
                    else collator.compare(a.first.label, b.first.label)
                }
            )
            .map { appItem(it.first) }
        return found.ifEmpty { listOf(notFoundItem(query)) }
    }

    /** Lower is a better match; null when the entry does not match at all. */
    private fun rank(entry: AppRepository.Entry, needle: String): Int? {
        val label = entry.label.lowercase(Locale.getDefault())
        return when {
            label.startsWith(needle) -> 0
            startsAWord(label, needle) -> 1
            label.contains(needle) -> 2
            entry.packageName.lowercase(Locale.getDefault()).contains(needle) -> 3
            else -> null
        }
    }

    /** True when the text starts one of the words of the name ("play" in "Google Play"). */
    private fun startsAWord(label: String, needle: String): Boolean {
        var at = label.indexOf(needle)
        while (at > 0) {
            val before = label[at - 1]
            if (!before.isLetterOrDigit()) return true
            at = label.indexOf(needle, at + 1)
        }
        return false
    }

    private fun notFoundItem(query: String): XmbItem = XmbItem(
        id = "search_empty",
        label = s(R.string.search_empty),
        sub = context.getString(R.string.search_empty_sub, query),
        glyph = Glyphs.SEARCH
    )

    private fun appItem(entry: AppRepository.Entry): XmbItem = XmbItem(
        id = entry.key,
        label = entry.label,
        iconKey = entry.iconKey,
        iconLoader = entry.loadIcon,
        bannerLoader = entry.loadBanner,
        action = XmbAction.Launch { source -> host.launchApp(entry, source) },
        packageName = entry.packageName
    )

    private fun emptyItem(): XmbItem = XmbItem(
        id = "empty",
        label = s(R.string.empty_category),
        sub = s(R.string.empty_category_sub),
        glyph = Glyphs.FOLDER
    )

    /** Placeholder of a column the user made but has not filled yet. */
    private fun emptyCustomItem(): XmbItem = XmbItem(
        id = "empty_custom",
        label = s(R.string.empty_category),
        sub = s(R.string.cc_empty_sub),
        glyph = Glyphs.FOLDER
    )

    /**
     * The Settings column: what the launcher is made of first — how it looks,
     * how it behaves, what its columns are — then the two doors into the
     * settings of the system, and what it is at the bottom.
     */
    private fun settingsItems(): List<XmbItem> = listOf(
        XmbItem(
            id = "st_theme",
            label = s(R.string.st_theme),
            sub = s(backgroundModeName(prefs.backgroundMode)),
            glyph = Glyphs.PALETTE,
            action = XmbAction.Submenu { themeItems() }
        ),
        XmbItem(
            id = "st_interface",
            label = s(R.string.st_interface),
            sub = s(R.string.st_interface_sub),
            glyph = Glyphs.DISPLAY,
            action = XmbAction.Submenu { interfaceItems() }
        ),
        XmbItem(
            id = "th_categories",
            label = s(R.string.th_categories),
            sub = s(categoryModeName(prefs.categoryMode)),
            glyph = Glyphs.FOLDER,
            action = XmbAction.Submenu { categoryItems() }
        ),
        toggle("th_sound", R.string.th_sound, Glyphs.SOUND, prefs.sounds) {
            prefs.sounds = it
        },
        XmbItem(
            id = "th_reset",
            label = s(R.string.th_reset),
            sub = s(R.string.th_reset_sub),
            glyph = Glyphs.BACK,
            // Nothing is undone by asking again, so the row only puts the
            // question; the host is what actually clears the settings.
            action = XmbAction.Command { host.resetSettings() }
        ),
        intentItem("st_home", R.string.users_home_app, Glyphs.SCREEN_FULL, Settings.ACTION_HOME_SETTINGS),
        intentItem("st_system", R.string.st_system, Glyphs.GEAR, Settings.ACTION_SETTINGS),
        XmbItem(
            id = "st_about",
            label = s(R.string.st_about),
            glyph = Glyphs.INFO,
            action = XmbAction.Submenu { aboutItems() }
        )
    )

    // --------------------------------------------------------------- theme

    /**
     * Everything the background is made of: which of the three it is, and then
     * the settings that belong to the one in use. The colour is listed wherever
     * the wave is drawn, since over the wallpaper it is the wave itself that is
     * coloured; day and night belong to the gradient, which is only drawn with
     * the PS3 background, the wave on its own.
     */
    private fun themeItems(): List<XmbItem> {
        val mode = prefs.backgroundMode
        val items = ArrayList<XmbItem>()
        items.add(
            backgroundModeItem(
                Prefs.BACKGROUND_WAVE, R.string.background_wave, R.string.background_wave_sub,
                Glyphs.SPARKLE
            )
        )
        items.add(
            backgroundModeItem(
                Prefs.BACKGROUND_WAVE_ON_WALLPAPER, R.string.background_wave_on_wallpaper,
                R.string.background_wave_on_wallpaper_sub, Glyphs.SPARKLE
            )
        )
        items.add(
            backgroundModeItem(
                Prefs.BACKGROUND_WALLPAPER, R.string.background_wallpaper,
                R.string.background_wallpaper_sub, Glyphs.PHOTO
            )
        )
        if (mode != Prefs.BACKGROUND_WALLPAPER) items.add(colorItem())
        if (mode == Prefs.BACKGROUND_WAVE) items.add(dayNightItem())
        if (mode != Prefs.BACKGROUND_WALLPAPER) items.addAll(waveItems())
        if (mode != Prefs.BACKGROUND_WAVE) items.addAll(wallpaperItems())
        return items
    }

    /** The gradient with the wave on its own, the ribbons over the wallpaper. */
    private fun colorItem(): XmbItem = XmbItem(
        id = "th_color",
        label = s(R.string.th_color),
        sub = s(XmbThemes.byId(prefs.themeId, prefs.customColor).nameRes),
        glyph = Glyphs.PALETTE,
        action = XmbAction.Submenu { colorItems() }
    )

    /** Which half of the gradient is used; there is no gradient without the wave alone. */
    private fun dayNightItem(): XmbItem = XmbItem(
        id = "th_daynight",
        label = s(R.string.th_daynight),
        sub = s(dayNightName(prefs.dayNight)),
        glyph = Glyphs.POWER,
        action = XmbAction.Options {
            (0..2).map { mode ->
                optionItem("daynight_$mode", dayNightName(mode), prefs.dayNight == mode) {
                    prefs.dayNight = mode
                    host.onThemeChanged()
                }
            }
        }
    )

    private fun dayNightName(mode: Int): Int = when (mode) {
        1 -> R.string.daynight_day
        2 -> R.string.daynight_night
        else -> R.string.daynight_auto
    }

    /** Only good for the wave, so only listed while the wave is drawn. */
    private fun waveItems(): List<XmbItem> = listOf(
        XmbItem(
            id = "th_speed",
            label = s(R.string.th_wave_speed),
            sub = s(waveSpeedName(prefs.waveSpeed)),
            glyph = Glyphs.SPEED,
            action = XmbAction.Options {
                (0..2).map { mode ->
                    optionItem("speed_$mode", waveSpeedName(mode), prefs.waveSpeed == mode) {
                        prefs.waveSpeed = mode
                        host.onDisplayPrefsChanged()
                    }
                }
            }
        ),
        XmbItem(
            id = "th_amount",
            label = s(R.string.th_wave_amount),
            sub = s(waveAmountName(prefs.waveAmount)),
            glyph = Glyphs.SPARKLE,
            action = XmbAction.Options {
                (0..2).map { mode ->
                    optionItem("amount_$mode", waveAmountName(mode), prefs.waveAmount == mode) {
                        prefs.waveAmount = mode
                        host.onDisplayPrefsChanged()
                    }
                }
            }
        ),
        toggle("th_particles", R.string.th_particles, Glyphs.SPARKLE, prefs.particles) {
            prefs.particles = it
        }
    )

    private fun waveSpeedName(mode: Int): Int = when (mode) {
        0 -> R.string.speed_slow
        2 -> R.string.speed_fast
        else -> R.string.speed_normal
    }

    private fun waveAmountName(mode: Int): Int = when (mode) {
        0 -> R.string.amount_low
        2 -> R.string.amount_high
        else -> R.string.amount_normal
    }

    // ------------------------------------------------------------ interface

    /** How the cross is driven, and how much room everything on it takes. */
    private fun interfaceItems(): List<XmbItem> = listOf(
        XmbItem(
            id = "th_control",
            label = s(R.string.th_control),
            sub = s(controlModeName(prefs.controlMode)),
            glyph = if (prefs.controlMode == Prefs.CONTROL_TAP) Glyphs.TOUCH else Glyphs.SWIPE,
            action = XmbAction.Submenu { controlItems() }
        ),
        XmbItem(
            id = "th_category_labels",
            label = s(R.string.th_category_labels),
            sub = s(categoryLabelsName(prefs.categoryLabels)),
            glyph = Glyphs.APPS,
            action = XmbAction.Submenu { categoryLabelItems() }
        ),
        toggle("th_index_bar", R.string.th_index_bar, Glyphs.HASH, prefs.indexBar) {
            prefs.indexBar = it
        },
        XmbItem(
            id = "th_clock",
            label = s(R.string.th_clock),
            sub = s(clockModeName(prefs.clockMode)),
            glyph = Glyphs.CLOCK,
            action = XmbAction.Options {
                (Prefs.CLOCK_OFF..Prefs.CLOCK_MODERN).map { mode ->
                    optionItem("clock_$mode", clockModeName(mode), prefs.clockMode == mode) {
                        prefs.clockMode = mode
                        host.onDisplayPrefsChanged()
                    }
                }
            }
        ),
        toggle("th_fullscreen", R.string.th_fullscreen, Glyphs.SCREEN_FULL, prefs.fullscreen) {
            prefs.fullscreen = it
        },
        toggle("th_landscape", R.string.th_landscape, Glyphs.DISPLAY, prefs.forceLandscape) {
            prefs.forceLandscape = it
        },
        slider("th_text_size", R.string.th_text_size, Glyphs.DISPLAY, 70, 140, { prefs.textSize }) {
            prefs.textSize = it
        },
        slider("th_icon_size", R.string.th_icon_size, Glyphs.APPS, 70, 140, { prefs.iconSize }) {
            prefs.iconSize = it
        },
        XmbItem(
            id = "th_app_icon",
            label = s(R.string.th_app_icon),
            sub = s(appIconModeName(prefs.appIconMode)),
            glyph = Glyphs.APPS,
            action = XmbAction.Submenu { appIconItems() }
        ),
        slider("th_category_position", R.string.th_category_position, Glyphs.USERS, -120, 120, { prefs.categoryVerticalOffset }) {
            prefs.categoryVerticalOffset = it
        },
        slider("th_item_position", R.string.th_item_position, Glyphs.FOLDER, -120, 120, { prefs.itemHorizontalOffset }) {
            prefs.itemHorizontalOffset = it
        }
    )

    private fun clockModeName(mode: Int): Int = when (mode) {
        Prefs.CLOCK_OFF -> R.string.value_off
        Prefs.CLOCK_MODERN -> R.string.clock_modern
        else -> R.string.clock_original
    }

    /** The twelve gradients of the console, "Original", and the mixed one. */
    private fun colorItems(): List<XmbItem> {
        val night = prefs.night()
        val items = XmbThemes.presets.map { theme ->
            val selected = theme.id == prefs.themeId
            XmbItem(
                id = "color_" + theme.id,
                label = s(theme.nameRes),
                sub = when {
                    selected -> s(R.string.value_selected)
                    theme.subRes != 0 -> s(theme.subRes)
                    else -> null
                },
                current = selected,
                swatch = theme.swatch(night),
                action = XmbAction.Command {
                    prefs.themeId = theme.id
                    host.onThemeChanged()
                }
            )
        }
        val mixed = prefs.themeId == XmbThemes.CUSTOM
        return items + XmbItem(
            id = "color_" + XmbThemes.CUSTOM,
            label = s(R.string.color_custom),
            sub = if (mixed) s(R.string.value_selected) else s(R.string.color_custom_sub),
            current = mixed,
            swatchOf = { XmbThemes.custom(prefs.customColor).swatch(prefs.night()) },
            action = XmbAction.Submenu { customColorItems() }
        )
    }

    /**
     * The RGB picker: the colour the gradient is mixed from, one channel to a
     * row. Dragging a channel is also what picks the mixed gradient — the wave
     * changes under the finger, so the background is the preview and there is
     * nothing to confirm afterwards.
     */
    private fun customColorItems(): List<XmbItem> = listOf(
        XmbItem(
            id = "color_custom_use",
            label = s(R.string.color_custom_use),
            sub = hex(prefs.customColor),
            current = prefs.themeId == XmbThemes.CUSTOM,
            swatchOf = { prefs.customColor },
            action = XmbAction.Command { useCustomColor() }
        ),
        channelItem("color_custom_r", R.string.color_red, 16),
        channelItem("color_custom_g", R.string.color_green, 8),
        channelItem("color_custom_b", R.string.color_blue, 0)
    )

    /** One channel of the mixed colour, 0 to 255, with a disc of that much of it. */
    private fun channelItem(id: String, labelRes: Int, shift: Int): XmbItem = XmbItem(
        id = id,
        label = s(labelRes),
        sub = channel(shift).toString(),
        swatchOf = { channelSwatch(shift) },
        action = XmbAction.Slider(0, 255, { channel(shift) }) { value ->
            prefs.customColor =
                (prefs.customColor and (0xff shl shift).inv()) or (value shl shift)
            useCustomColor()
        }
    )

    private fun channel(shift: Int): Int = (prefs.customColor shr shift) and 0xff

    /** The channel on its own: how much red there is, in red. */
    private fun channelSwatch(shift: Int): Int = Color.rgb(
        if (shift == 16) channel(16) else 0,
        if (shift == 8) channel(8) else 0,
        if (shift == 0) channel(0) else 0
    )

    private fun useCustomColor() {
        prefs.themeId = XmbThemes.CUSTOM
        host.onThemeChanged()
    }

    private fun hex(color: Int): String = String.format(Locale.US, "#%06X", color and 0xffffff)

    // ------------------------------------------------------------ wallpaper

    /**
     * What the Android wallpaper brings along, listed while it is part of the
     * background — under the wave as well as on its own.
     */
    private fun wallpaperItems(): List<XmbItem> = listOf(
        slider(
            "bg_dim", R.string.th_wallpaper_dim, Glyphs.DISPLAY, 0, 90,
            { prefs.wallpaperDim }, percent(prefs.wallpaperDim)
        ) { prefs.wallpaperDim = it },
        slider(
            "bg_blur", R.string.th_wallpaper_blur, Glyphs.PHOTO, 0, 100,
            { prefs.wallpaperBlur }, blurValue()
        ) { prefs.wallpaperBlur = it },
        XmbItem(
            id = "bg_pick",
            label = s(R.string.th_wallpaper_pick),
            sub = s(R.string.th_wallpaper_pick_sub),
            glyph = Glyphs.PHOTO,
            action = XmbAction.Launch { source ->
                host.launchIntent(Intent(Intent.ACTION_SET_WALLPAPER), source)
            }
        )
    )

    private fun backgroundModeItem(mode: Int, labelRes: Int, subRes: Int, glyph: String): XmbItem =
        XmbItem(
            id = "background_$mode",
            label = s(labelRes),
            sub = if (prefs.backgroundMode == mode) s(R.string.value_selected) else s(subRes),
            current = prefs.backgroundMode == mode,
            glyph = glyph,
            action = XmbAction.Command {
                prefs.backgroundMode = mode
                host.onDisplayPrefsChanged()
            }
        )

    private fun backgroundModeName(mode: Int): Int = when (mode) {
        Prefs.BACKGROUND_WALLPAPER -> R.string.background_wallpaper
        Prefs.BACKGROUND_WAVE_ON_WALLPAPER -> R.string.background_wave_on_wallpaper
        else -> R.string.background_wave
    }

    private fun percent(value: Int): String = context.getString(R.string.percent, value)

    /**
     * What the blur row writes under its name. Where the wallpaper cannot be
     * blurred the percentage would be a promise the launcher cannot keep, so the
     * row says that instead of pretending.
     */
    private fun blurValue(): String {
        val value = percent(prefs.wallpaperBlur)
        if (host.wallpaperBlurWorks()) return value
        return context.getString(R.string.th_wallpaper_blur_unavailable, value)
    }

    private fun controlItems(): List<XmbItem> = listOf(
        controlItem(Prefs.CONTROL_SWIPE, R.string.control_swipe, R.string.control_swipe_sub, Glyphs.SWIPE),
        controlItem(Prefs.CONTROL_TAP, R.string.control_tap, R.string.control_tap_sub, Glyphs.TOUCH)
    )

    private fun controlItem(mode: Int, labelRes: Int, subRes: Int, glyph: String): XmbItem = XmbItem(
        id = "control_$mode",
        label = s(labelRes),
        sub = if (prefs.controlMode == mode) s(R.string.value_selected) else s(subRes),
        current = prefs.controlMode == mode,
        glyph = glyph,
        action = XmbAction.Command {
            prefs.controlMode = mode
            host.onDisplayPrefsChanged()
        }
    )

    private fun controlModeName(mode: Int): Int =
        if (mode == Prefs.CONTROL_TAP) R.string.control_tap else R.string.control_swipe

    /** Whether the bar writes a name under every category or only under one. */
    private fun categoryLabelItems(): List<XmbItem> = listOf(
        categoryLabelItem(Prefs.LABELS_CURRENT, R.string.labels_current, R.string.labels_current_sub),
        categoryLabelItem(Prefs.LABELS_ALL, R.string.labels_all, R.string.labels_all_sub)
    )

    private fun categoryLabelItem(mode: Int, labelRes: Int, subRes: Int): XmbItem = XmbItem(
        id = "category_labels_$mode",
        label = s(labelRes),
        sub = if (prefs.categoryLabels == mode) s(R.string.value_selected) else s(subRes),
        current = prefs.categoryLabels == mode,
        glyph = Glyphs.APPS,
        action = XmbAction.Command {
            prefs.categoryLabels = mode
            host.onDisplayPrefsChanged()
        }
    )

    private fun categoryLabelsName(mode: Int): Int =
        if (mode == Prefs.LABELS_ALL) R.string.labels_all else R.string.labels_current

    // ------------------------------------------------------ custom categories

    /** Picks the flavour of the bar, and edits the columns of the custom one. */
    private fun categoryItems(): List<XmbItem> {
        val items = ArrayList<XmbItem>()
        items.add(
            categoryModeItem(
                Prefs.CATEGORY_STANDARD, R.string.category_standard, R.string.category_standard_sub,
                Glyphs.APPS
            )
        )
        items.add(
            categoryModeItem(
                Prefs.CATEGORY_CUSTOM, R.string.category_custom, R.string.category_custom_sub,
                Glyphs.FOLDER
            )
        )
        items.add(favoriteCategoryItem())
        items.add(
            toggle(
                "th_search_category", R.string.th_search_category, Glyphs.SEARCH,
                prefs.searchCategory, applied = { host.onCustomCategoriesChanged() }
            ) { prefs.searchCategory = it }
        )
        items.add(
            XmbItem(
                id = "cc_new",
                label = s(R.string.cc_new),
                sub = s(R.string.cc_new_sub),
                glyph = Glyphs.PLUS,
                action = XmbAction.Command { host.createCustomCategory() }
            )
        )
        for (category in prefs.customCategories) {
            items.add(
                XmbItem(
                    id = "cc_" + category.id,
                    label = category.name.ifBlank { s(R.string.cc_untitled) },
                    sub = context.getString(R.string.apps_count, category.packages.size),
                    glyph = category.glyph,
                    action = XmbAction.Submenu { customCategoryItems(category.id) }
                )
            )
        }
        return items
    }

    /**
     * The column the launcher opens on, picked from the bar as it stands. A
     * favourite left behind by a bar that changed — a deleted column, or the
     * other flavour of the bar — is simply not in the list any more, and the row
     * says so rather than pointing at something that is not there.
     */
    private fun favoriteCategoryItem(): XmbItem {
        val current = barCategories().firstOrNull { it.id == prefs.favoriteCategory }
        return XmbItem(
            id = "th_favorite",
            label = s(R.string.th_favorite),
            sub = current?.label ?: s(R.string.favorite_none),
            glyph = current?.glyph ?: Glyphs.SPARKLE,
            action = XmbAction.Submenu {
                // Read again rather than captured: the bar this is picked from
                // is edited in the very menu this row sits in.
                val columns = barCategories()
                val chosen = prefs.favoriteCategory
                val items = ArrayList<XmbItem>(columns.size + 1)
                items.add(
                    XmbItem(
                        id = "favorite_none",
                        label = s(R.string.favorite_none),
                        sub = if (chosen.isEmpty()) s(R.string.value_selected) else s(R.string.favorite_none_sub),
                        current = chosen.isEmpty(),
                        glyph = Glyphs.TOGGLE_OFF,
                        action = XmbAction.Command { prefs.favoriteCategory = "" }
                    )
                )
                for (column in columns) {
                    items.add(
                        XmbItem(
                            id = "favorite_" + column.id,
                            label = column.label,
                            sub = if (column.id == chosen) s(R.string.value_selected) else null,
                            current = column.id == chosen,
                            glyph = column.glyph,
                            action = XmbAction.Command { prefs.favoriteCategory = column.id }
                        )
                    )
                }
                items
            }
        )
    }

    private fun categoryModeItem(mode: Int, labelRes: Int, subRes: Int, glyph: String): XmbItem =
        XmbItem(
            id = "category_mode_$mode",
            label = s(labelRes),
            sub = if (prefs.categoryMode == mode) s(R.string.value_selected) else s(subRes),
            current = prefs.categoryMode == mode,
            glyph = glyph,
            action = XmbAction.Command {
                prefs.categoryMode = mode
                host.onCustomCategoriesChanged()
            }
        )

    /**
     * Everything that can be done to one column. The column is looked up again
     * on every rebuild so renaming it, or deleting it, is reflected at once.
     */
    private fun customCategoryItems(id: String): List<XmbItem> {
        val categories = prefs.customCategories
        val category = categories.firstOrNull { it.id == id } ?: return emptyList()
        // Where the column stands among the custom ones, counted for the user.
        val place = position(categories.indexOfFirst { it.id == id }, categories.size)
        return listOf(
            XmbItem(
                id = "cc_apps_$id",
                label = s(R.string.cc_apps),
                sub = context.getString(R.string.apps_count, category.packages.size),
                glyph = Glyphs.APPS,
                action = XmbAction.Submenu { customCategoryApps(id) }
            ),
            XmbItem(
                id = "cc_order_$id",
                label = s(R.string.cc_order),
                sub = s(R.string.cc_order_sub),
                glyph = Glyphs.UP,
                action = XmbAction.Submenu { customCategoryOrder(id) }
            ),
            XmbItem(
                id = "cc_rename_$id",
                label = s(R.string.cc_rename),
                sub = category.name.ifBlank { s(R.string.cc_untitled) },
                glyph = Glyphs.INFO,
                action = XmbAction.Command { host.renameCustomCategory(id, category.name) }
            ),
            XmbItem(
                id = "cc_icon_$id",
                label = s(R.string.cc_icon),
                glyph = category.glyph,
                action = XmbAction.Submenu { customCategoryGlyphs(id) }
            ),
            moveItem("cc_left_$id", R.string.cc_move_left, place, Glyphs.BACK) {
                prefs.moveCustomCategory(id, -1)
            },
            moveItem("cc_right_$id", R.string.cc_move_right, place, Glyphs.FORWARD) {
                prefs.moveCustomCategory(id, 1)
            },
            moveItem("cc_first_$id", R.string.cc_move_first, place, Glyphs.BACK) {
                prefs.moveCustomCategoryToEdge(id, true)
            },
            moveItem("cc_last_$id", R.string.cc_move_last, place, Glyphs.FORWARD) {
                prefs.moveCustomCategoryToEdge(id, false)
            },
            XmbItem(
                id = "cc_delete_$id",
                label = s(R.string.cc_delete),
                glyph = Glyphs.BACK,
                action = XmbAction.Command {
                    host.deleteCustomCategory(id, category.name.ifBlank { s(R.string.cc_untitled) })
                }
            )
        )
    }

    /** The applications of one column, in their order, each with its own moves. */
    private fun customCategoryOrder(id: String): List<XmbItem> {
        val category = prefs.customCategory(id) ?: return emptyList()
        val entries = assigned(category).distinctBy { it.packageName }
        val items = entries.mapIndexed { index, entry ->
            XmbItem(
                id = "cc_order_" + id + "_" + entry.packageName,
                label = entry.label,
                sub = position(index, entries.size),
                iconKey = entry.iconKey,
                iconLoader = entry.loadIcon,
                bannerLoader = entry.loadBanner,
                action = XmbAction.Submenu { customCategoryAppMoves(id, entry.packageName) }
            )
        }
        return items.ifEmpty { listOf(emptyCustomItem()) }
    }

    /**
     * Moving one application about. The column behind stays open, so every step
     * is watched from here: the row travels while the menu stays put.
     */
    private fun customCategoryAppMoves(id: String, packageName: String): List<XmbItem> {
        val category = prefs.customCategory(id) ?: return emptyList()
        val entries = assigned(category).distinctBy { it.packageName }
        val place = position(entries.indexOfFirst { it.packageName == packageName }, entries.size)
        return listOf(
            moveItem("cc_up_" + id + "_" + packageName, R.string.cc_move_up, place, Glyphs.UP) {
                prefs.moveCustomCategoryApp(id, packageName, -1)
            },
            moveItem("cc_down_" + id + "_" + packageName, R.string.cc_move_down, place, Glyphs.DOWN) {
                prefs.moveCustomCategoryApp(id, packageName, 1)
            },
            moveItem("cc_top_" + id + "_" + packageName, R.string.cc_move_first, place, Glyphs.UP) {
                prefs.moveCustomCategoryAppToEdge(id, packageName, true)
            },
            moveItem("cc_bottom_" + id + "_" + packageName, R.string.cc_move_last, place, Glyphs.DOWN) {
                prefs.moveCustomCategoryAppToEdge(id, packageName, false)
            }
        )
    }

    /** One step of a reordering, repeatable: the menu is rebuilt where it stands. */
    private fun moveItem(
        id: String,
        labelRes: Int,
        place: String?,
        glyph: String,
        perform: () -> Unit
    ): XmbItem = XmbItem(
        id = id,
        label = s(labelRes),
        sub = place,
        glyph = glyph,
        action = XmbAction.Command {
            perform()
            host.onCustomCategoriesChanged()
        }
    )

    /** "3 of 7", or nothing at all when there is nothing to move. */
    private fun position(index: Int, total: Int): String? =
        if (index < 0 || total <= 0) null else context.getString(R.string.cc_position, index + 1, total)

    /** The whole app list, with the ones already in the column marked. */
    private fun customCategoryApps(id: String): List<XmbItem> {
        val category = prefs.customCategory(id) ?: return emptyList()
        val items = apps.distinctBy { it.packageName }.map { entry ->
            val assigned = category.packages.contains(entry.packageName)
            XmbItem(
                id = "cc_app_" + id + "_" + entry.key,
                label = entry.label,
                sub = s(if (assigned) R.string.cc_assigned else R.string.cc_not_assigned),
                iconKey = entry.iconKey,
                iconLoader = entry.loadIcon,
                bannerLoader = entry.loadBanner,
                action = XmbAction.Command {
                    prefs.toggleCustomCategoryApp(id, entry.packageName)
                    host.onCustomCategoriesChanged()
                }
            )
        }
        return items.ifEmpty { listOf(emptyItem()) }
    }

    private fun customCategoryGlyphs(id: String): List<XmbItem> {
        val category = prefs.customCategory(id) ?: return emptyList()
        return CustomCategory.GLYPHS.map { glyph ->
            XmbItem(
                id = "cc_glyph_" + id + "_" + glyph,
                label = s(glyphName(glyph)),
                sub = if (category.glyph == glyph) s(R.string.value_selected) else null,
                current = category.glyph == glyph,
                glyph = glyph,
                action = XmbAction.Command {
                    prefs.setCustomCategoryGlyph(id, glyph)
                    host.onCustomCategoriesChanged()
                }
            )
        }
    }

    private fun categoryModeName(mode: Int): Int =
        if (mode == Prefs.CATEGORY_CUSTOM) R.string.category_custom else R.string.category_standard

    private fun glyphName(glyph: String): Int = when (glyph) {
        Glyphs.APPS -> R.string.icon_apps
        Glyphs.GAME -> R.string.icon_game
        Glyphs.MUSIC -> R.string.icon_music
        Glyphs.VIDEO -> R.string.icon_video
        Glyphs.PHOTO -> R.string.icon_photo
        Glyphs.NETWORK -> R.string.icon_network
        Glyphs.FRIENDS -> R.string.icon_friends
        Glyphs.USER -> R.string.icon_user
        Glyphs.CLOCK -> R.string.icon_clock
        Glyphs.PALETTE -> R.string.icon_palette
        Glyphs.SPARKLE -> R.string.icon_sparkle
        Glyphs.GEAR -> R.string.icon_gear
        Glyphs.STORAGE -> R.string.icon_storage
        Glyphs.LOCK -> R.string.icon_lock
        Glyphs.POWER -> R.string.icon_power
        Glyphs.SEARCH -> R.string.icon_search
        else -> R.string.icon_folder
    }

    private fun appIconItems(): List<XmbItem> = listOf(
        appIconItem(Prefs.APP_ICON_TV, R.string.app_icon_tv),
        appIconItem(Prefs.APP_ICON_ROUND, R.string.app_icon_round),
        appIconItem(Prefs.APP_ICON_SQUARE, R.string.app_icon_square),
        appIconItem(Prefs.APP_ICON_MATERIAL_YOU, R.string.app_icon_material_you)
    )

    private fun appIconItem(mode: Int, labelRes: Int): XmbItem = XmbItem(
        id = "app_icon_$mode",
        label = s(labelRes),
        sub = if (prefs.appIconMode == mode) s(R.string.value_selected) else null,
        current = prefs.appIconMode == mode,
        glyph = Glyphs.APPS,
        action = XmbAction.Command {
            prefs.appIconMode = mode
            host.onAppIconModeChanged()
        }
    )

    private fun appIconModeName(mode: Int): Int = when (mode) {
        Prefs.APP_ICON_TV -> R.string.app_icon_tv
        Prefs.APP_ICON_ROUND -> R.string.app_icon_round
        Prefs.APP_ICON_MATERIAL_YOU -> R.string.app_icon_material_you
        else -> R.string.app_icon_square
    }

    private fun aboutItems(): List<XmbItem> = listOf(
        infoItem("about_model", R.string.about_model, Build.MANUFACTURER + " " + Build.MODEL),
        infoItem(
            "about_android", R.string.about_android,
            Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")"
        ),
        infoItem("about_version", R.string.about_version, versionName()),
        infoItem("about_apps", R.string.about_apps, apps.size.toString())
    )

    // --------------------------------------------------------------- pieces

    private fun intentItem(
        id: String,
        labelRes: Int,
        glyph: String,
        action: String,
        subRes: Int = 0
    ): XmbItem = XmbItem(
        id = id,
        label = s(labelRes),
        sub = if (subRes != 0) s(subRes) else null,
        glyph = glyph,
        action = XmbAction.Launch { source -> host.launchIntent(Intent(action), source) }
    )

    /**
     * A setting with two states. Both of them are offered in the panel rather
     * than flipped on the spot: the row says what it is set to, and the panel
     * says what it could be set to instead.
     *
     * [applied] is what the new value is put to work by; most settings are read
     * back off the preferences by the display, and only a few change the bar.
     */
    private fun toggle(
        id: String,
        labelRes: Int,
        glyph: String,
        value: Boolean,
        applied: () -> Unit = { host.onDisplayPrefsChanged() },
        apply: (Boolean) -> Unit
    ): XmbItem = XmbItem(
        id = id,
        label = s(labelRes),
        sub = s(if (value) R.string.value_on else R.string.value_off),
        glyph = glyph,
        action = XmbAction.Options {
            listOf(
                optionItem(id + "_on", R.string.value_on, value) {
                    apply(true)
                    applied()
                },
                optionItem(id + "_off", R.string.value_off, !value) {
                    apply(false)
                    applied()
                }
            )
        }
    )

    /**
     * One value in the panel. It carries no icon: the panel is a list of words
     * to pick between, the way the console writes its option menus, and a
     * column of identical glyphs next to them would say nothing.
     */
    private fun optionItem(
        id: String,
        labelRes: Int,
        selected: Boolean,
        apply: () -> Unit
    ): XmbItem = XmbItem(
        id = id,
        label = s(labelRes),
        sub = if (selected) s(R.string.value_selected) else null,
        current = selected,
        action = XmbAction.Command { apply() }
    )

    private fun infoItem(id: String, labelRes: Int, value: String): XmbItem =
        XmbItem(id = id, label = s(labelRes), sub = value, glyph = Glyphs.INFO)

    private fun slider(
        id: String,
        labelRes: Int,
        glyph: String,
        minimum: Int,
        maximum: Int,
        value: () -> Int,
        sub: String? = null,
        apply: (Int) -> Unit
    ): XmbItem = XmbItem(
        id = id,
        label = s(labelRes),
        sub = sub,
        glyph = glyph,
        action = XmbAction.Slider(minimum, maximum, value) { newValue ->
            apply(newValue)
            host.onDisplayPrefsChanged()
        }
    )

    companion object {
        /** Id of the search column, the last one on the bar. */
        const val SEARCH_CATEGORY = "search"
    }

    private fun s(res: Int): String = context.getString(res)

    private fun versionName(): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0"
    } catch (t: Throwable) {
        "1.0"
    }
}
