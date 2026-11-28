package com.xhl.xmb.data

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Rect
import android.provider.Settings
import com.xhl.xmb.R
import com.xhl.xmb.model.XmbAction
import com.xhl.xmb.model.XmbCategory
import com.xhl.xmb.model.XmbInfoRow
import com.xhl.xmb.model.XmbItem
import com.xhl.xmb.theme.XmbThemes
import com.xhl.xmb.ui.Glyphs
import java.text.Collator
import java.util.Locale

/**
 * Builds the XMB tree: the columns of the horizontal bar in the order the PS3
 * uses, plus the Settings sub menus.
 *
 * The bar is Settings followed by the applications, laid out the way
 * [Prefs.appListMode] says: one All applications column, the user's category
 * columns, or those columns with All applications after them.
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
        seedCategories()
        val columns = barCategories()
        // Without a search column of its own the bar reaches the search through
        // All applications, which is always its last column.
        val searchColumn = columns.any { it.id == SEARCH_CATEGORY }
        return columns.map {
            XmbCategory(
                it.id, it.label, it.glyph, itemsFor(it),
                search = it.id == SEARCH_CATEGORY,
                opensSearch = !searchColumn && it.id == ALL_APPS
            )
        }
    }

    /**
     * The first time the applications are known, the automatic columns of the
     * console — Photo, Music, Video, Game, Network, Friends — are turned into
     * categories of the user's own, filled with what Android says belongs in
     * them. From then on they are ordinary categories, edited like any other.
     * A user who already built columns of their own is left with exactly those.
     */
    private fun seedCategories() {
        if (prefs.categoriesSeeded || apps.isEmpty()) return
        prefs.categoriesSeeded = true
        if (prefs.customCategories.isNotEmpty()) return
        val groups = listOf(
            Triple(AppRepository.Group.PHOTO, R.string.cat_photo, Glyphs.PHOTO),
            Triple(AppRepository.Group.MUSIC, R.string.cat_music, Glyphs.MUSIC),
            Triple(AppRepository.Group.VIDEO, R.string.cat_video, Glyphs.VIDEO),
            Triple(AppRepository.Group.GAME, R.string.cat_game, Glyphs.GAME),
            Triple(AppRepository.Group.NETWORK, R.string.cat_network, Glyphs.NETWORK),
            Triple(AppRepository.Group.FRIENDS, R.string.cat_friends, Glyphs.FRIENDS)
        )
        for ((group, name, glyph) in groups) {
            val packages = apps.filter { it.group == group }.map { it.packageName }.distinct()
            if (packages.isEmpty()) continue
            prefs.addCustomCategory(s(name), glyph, packages)
        }
    }

    /**
     * The bar itself: Settings, then the applications the way the list is set
     * to be shown. All applications is always the last column there is; the
     * search column only stands on a bar of categories alone, past the end of
     * them — elsewhere the search is reached through All applications.
     *
     * This is the one place the bar is described, so the favourite column can be
     * picked from the same list the bar is built from.
     */
    fun barCategories(): List<BarCategory> {
        val mode = prefs.appListMode
        val columns = ArrayList<BarCategory>()
        columns.add(BarCategory("settings", s(R.string.cat_settings), Glyphs.SETTINGS))
        if (Prefs.hasCategories(mode)) {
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
        }
        if (Prefs.hasAllApps(mode)) {
            columns.add(BarCategory(ALL_APPS, s(R.string.cat_all_apps), Glyphs.APPS))
        } else if (prefs.searchCategory) {
            columns.add(BarCategory(SEARCH_CATEGORY, s(R.string.search_title), Glyphs.SEARCH))
        }
        return columns
    }

    private fun itemsFor(category: BarCategory): List<XmbItem> = when (category.id) {
        "settings" -> settingsItems()
        ALL_APPS -> allApps()
        // The search column is a column like any other: its rows are what the
        // query found, and an empty query is everything installed, so the bar
        // reaching it already has the whole list under the magnifier. What is
        // typed replaces those rows, see [XmbView.setSearchQuery].
        SEARCH_CATEGORY -> searchItems("")
        else -> category.custom?.let { customItems(it) } ?: listOf(emptyItem())
    }

    // -------------------------------------------------------------- columns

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
     *
     * Every row of it carries a whole icon of the settings pack of the console:
     * the symbol of what the row is about with the wrench in its corner. What
     * is inside a row is marked with that wrench alone (see [Glyphs.WRENCH]):
     * one level down every row sets a value, and the value is what it says.
     */
    private fun settingsItems(): List<XmbItem> = listOf(
        XmbItem(
            id = "st_theme",
            label = s(R.string.st_theme),
            sub = s(backgroundModeName(prefs.backgroundMode)),
            glyph = Glyphs.SETTINGS_THEME,
            action = XmbAction.Submenu { themeItems() }
        ),
        XmbItem(
            id = "st_interface",
            label = s(R.string.st_interface),
            sub = s(R.string.st_interface_sub),
            glyph = Glyphs.SETTINGS_DISPLAY,
            action = XmbAction.Submenu { interfaceItems() }
        ),
        XmbItem(
            id = "th_categories",
            label = s(R.string.th_categories),
            sub = s(appListModeName(prefs.appListMode)),
            glyph = Glyphs.SETTINGS_COLUMNS,
            action = XmbAction.Submenu { categoryItems() }
        ),
        intentItem("st_system", R.string.st_system, Glyphs.SETTINGS_SYSTEM, Settings.ACTION_SETTINGS),
        XmbItem(
            id = "st_about",
            label = s(R.string.st_about),
            sub = s(R.string.st_about_sub),
            glyph = Glyphs.HELP,
            action = XmbAction.Info { aboutRows() }
        ),
        intentItem("st_home", R.string.users_home_app, Glyphs.HOME, Settings.ACTION_HOME_SETTINGS),
        XmbItem(
            id = "th_reset",
            label = s(R.string.th_reset),
            sub = s(R.string.th_reset_sub),
            glyph = Glyphs.SETTINGS_RESET,
            // Nothing is undone by asking again, so the row only puts the
            // question; the host is what actually clears the settings.
            action = XmbAction.Command { host.resetSettings() }
        )
    )

    // --------------------------------------------------------------- theme

    /**
     * Everything the background is made of: which background type it is, and
     * then the settings that belong to the one in use. The colour is listed
     * wherever a wave is drawn, since over the wallpaper it is the wave itself
     * that is coloured; day and night belong to the gradient, so they are
     * offered by the wave background — both PS3 and PSP draw a gradient.
     */
    private fun themeItems(): List<XmbItem> {
        val mode = prefs.backgroundMode
        val items = ArrayList<XmbItem>()
        items.add(
            XmbItem(
                id = "th_background_type",
                label = s(R.string.th_background_type),
                sub = s(backgroundModeName(mode)),
                glyph = Glyphs.WRENCH,
                action = XmbAction.Submenu { backgroundTypeItems() }
            )
        )
        items.add(
            XmbItem(
                id = "bg_pick",
                label = s(R.string.th_wallpaper_pick),
                sub = s(R.string.th_wallpaper_pick_sub),
                glyph = Glyphs.WRENCH,
                action = XmbAction.Launch { source ->
                    host.launchIntent(Intent(Intent.ACTION_SET_WALLPAPER), source)
                }
            )
        )
        if (mode != Prefs.BACKGROUND_WALLPAPER) {
            items.add(
                XmbItem(
                    id = "th_wave_type",
                    label = s(R.string.th_wave_type),
                    sub = s(waveTypeName(prefs.waveType)),
                    glyph = Glyphs.WRENCH,
                    action = XmbAction.Options {
                        listOf(
                            optionItem("wave_ps3", R.string.wave_ps3, prefs.waveType == Prefs.WAVE_TYPE_PS3) {
                                prefs.waveType = Prefs.WAVE_TYPE_PS3
                                host.onDisplayPrefsChanged()
                            },
                            optionItem("wave_psp", R.string.wave_psp, prefs.waveType == Prefs.WAVE_TYPE_PSP) {
                                prefs.waveType = Prefs.WAVE_TYPE_PSP
                                host.onDisplayPrefsChanged()
                            }
                        )
                    }
                )
            )
        }
        if (mode != Prefs.BACKGROUND_WALLPAPER) items.add(colorItem())
        if (Prefs.hasGradient(mode)) items.add(dayNightItem())
        if (mode != Prefs.BACKGROUND_WALLPAPER) items.addAll(waveItems())
        if (Prefs.wallpaperBehind(mode)) items.addAll(wallpaperItems())
        return items
    }

    /** The three ways the background can be. */
    private fun backgroundTypeItems(): List<XmbItem> = listOf(
        backgroundModeItem(
            Prefs.BACKGROUND_WAVE, R.string.background_wave, R.string.background_wave_sub
        ),
        backgroundModeItem(
            Prefs.BACKGROUND_WAVE_ON_WALLPAPER, R.string.background_wave_on_wallpaper,
            R.string.background_wave_on_wallpaper_sub
        ),
        backgroundModeItem(
            Prefs.BACKGROUND_WALLPAPER, R.string.background_wallpaper,
            R.string.background_wallpaper_sub
        )
    )

    /** The gradient with the wave on its own, the ribbons over the wallpaper. */
    private fun colorItem(): XmbItem = XmbItem(
        id = "th_color",
        label = s(R.string.th_color),
        sub = s(XmbThemes.byId(prefs.themeId, prefs.customColor, prefs.materialYouColor()).nameRes),
        glyph = Glyphs.WRENCH,
        action = XmbAction.Submenu { colorItems() }
    )

    /** Which half of the gradient is used; over the wallpaper there is no gradient. */
    private fun dayNightItem(): XmbItem = XmbItem(
        id = "th_daynight",
        label = s(R.string.th_daynight),
        sub = s(dayNightName(prefs.dayNight)),
        glyph = Glyphs.WRENCH,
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

    /**
     * Only good for the wave, so only listed while the wave is drawn. The
     * sparkles belong to the console's wave alone: the handheld's background
     * has none, so where that is the one in use the row is left out rather than
     * offering a switch that would change nothing.
     */
    private fun waveItems(): List<XmbItem> {
        val items = ArrayList<XmbItem>(waveMotionItems())
        if (prefs.waveType != Prefs.WAVE_TYPE_PSP) {
            items.add(
                toggle("th_particles", R.string.th_particles, Glyphs.WRENCH, prefs.particles) {
                    prefs.particles = it
                }
            )
        }
        return items
    }

    private fun waveMotionItems(): List<XmbItem> = listOf(
        XmbItem(
            id = "th_speed",
            label = s(R.string.th_wave_speed),
            sub = s(waveSpeedName(prefs.waveSpeed)),
            glyph = Glyphs.WRENCH,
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
            glyph = Glyphs.WRENCH,
            action = XmbAction.Options {
                (0..2).map { mode ->
                    optionItem("amount_$mode", waveAmountName(mode), prefs.waveAmount == mode) {
                        prefs.waveAmount = mode
                        host.onDisplayPrefsChanged()
                    }
                }
            }
        )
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
            glyph = Glyphs.WRENCH,
            action = XmbAction.Submenu { controlItems() }
        ),
        XmbItem(
            id = "th_category_labels",
            label = s(R.string.th_category_labels),
            sub = s(categoryLabelsName(prefs.categoryLabels)),
            glyph = Glyphs.WRENCH,
            action = XmbAction.Submenu { categoryLabelItems() }
        ),
        indexBarItem(),
        XmbItem(
            id = "th_clock",
            label = s(R.string.th_clock),
            sub = s(clockModeName(prefs.clockMode)),
            glyph = Glyphs.WRENCH,
            action = XmbAction.Options {
                (Prefs.CLOCK_OFF..Prefs.CLOCK_PSP).map { mode ->
                    optionItem("clock_$mode", clockModeName(mode), prefs.clockMode == mode) {
                        prefs.clockMode = mode
                        host.onDisplayPrefsChanged()
                    }
                }
            }
        ),
        toggle("th_fullscreen", R.string.th_fullscreen, Glyphs.WRENCH, prefs.fullscreen) {
            prefs.fullscreen = it
        },
        toggle("th_landscape", R.string.th_landscape, Glyphs.WRENCH, prefs.forceLandscape) {
            prefs.forceLandscape = it
        },
        slider("th_text_size", R.string.th_text_size, Glyphs.WRENCH, 70, 140, { prefs.textSize }) {
            prefs.textSize = it
        },
        slider("th_icon_size", R.string.th_icon_size, Glyphs.WRENCH, 70, 140, { prefs.iconSize }) {
            prefs.iconSize = it
        },
        XmbItem(
            id = "th_app_icon",
            label = s(R.string.th_app_icon),
            sub = s(appIconModeName(prefs.appIconMode)),
            glyph = Glyphs.WRENCH,
            action = XmbAction.Submenu { appIconItems() }
        ),
        slider("th_category_position", R.string.th_category_position, Glyphs.WRENCH, -120, 120, { prefs.categoryVerticalOffset }) {
            prefs.categoryVerticalOffset = it
        },
        slider("th_item_position", R.string.th_item_position, Glyphs.WRENCH, -120, 120, { prefs.itemHorizontalOffset }) {
            prefs.itemHorizontalOffset = it
        },
        toggle("th_sound", R.string.th_sound, Glyphs.WRENCH, prefs.sounds) {
            prefs.sounds = it
        }
    )

    /**
     * The alphabet strip belongs to tap control: in swipe mode swiping is the
     * cursor, so the strip on the edge has nothing to do and is not shown.
     * The row still tells what it would be, but it cannot be changed there.
     */
    private fun indexBarItem(): XmbItem {
        val value = s(if (prefs.indexBar) R.string.value_on else R.string.value_off)
        if (prefs.controlMode == Prefs.CONTROL_SWIPE) {
            return XmbItem(
                id = "th_index_bar",
                label = s(R.string.th_index_bar),
                sub = context.getString(R.string.th_index_bar_unavailable, value),
                glyph = Glyphs.WRENCH
            )
        }
        return toggle("th_index_bar", R.string.th_index_bar, Glyphs.WRENCH, prefs.indexBar) {
            prefs.indexBar = it
        }
    }

    private fun clockModeName(mode: Int): Int = when (mode) {
        Prefs.CLOCK_OFF -> R.string.value_off
        Prefs.CLOCK_MODERN -> R.string.clock_modern
        Prefs.CLOCK_PSP -> R.string.clock_psp
        else -> R.string.clock_original
    }

    /**
     * The twelve gradients of the console, "Original", the colour Android took
     * from the wallpaper, and the one mixed by hand.
     */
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
        return items + materialYouItems() + XmbItem(
            id = "color_" + XmbThemes.CUSTOM,
            label = s(R.string.color_custom),
            sub = if (mixed) s(R.string.value_selected) else s(R.string.color_custom_sub),
            current = mixed,
            swatchOf = { XmbThemes.custom(prefs.customColor).swatch(prefs.night()) },
            action = XmbAction.Submenu { customColorItems() }
        )
    }

    /**
     * The colour of the wallpaper, as Android itself reads it — one row, and
     * nothing to set inside it: the wallpaper is where the colour is chosen.
     *
     * The row is only there where the system has such a colour to give, which
     * is Android 8.1 and up; below that there is nothing behind it, and a row
     * that cannot do anything is better not offered than offered and refusing.
     */
    private fun materialYouItems(): List<XmbItem> {
        val color = prefs.materialYouColor() ?: return emptyList()
        val selected = prefs.themeId == XmbThemes.MATERIAL_YOU
        return listOf(
            XmbItem(
                id = "color_" + XmbThemes.MATERIAL_YOU,
                label = s(R.string.color_material_you),
                sub = if (selected) s(R.string.value_selected) else s(R.string.color_material_you_sub),
                current = selected,
                // Read again on every frame, not fixed here: changing the
                // wallpaper changes it, and the launcher is what is on screen
                // when the user comes back from having done that.
                swatchOf = {
                    XmbThemes.materialYou(prefs.materialYouColor() ?: color).swatch(prefs.night())
                },
                action = XmbAction.Command {
                    prefs.themeId = XmbThemes.MATERIAL_YOU
                    host.onThemeChanged()
                }
            )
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
            "bg_dim", R.string.th_wallpaper_dim, Glyphs.WRENCH, 0, 90,
            { prefs.wallpaperDim }, percent(prefs.wallpaperDim)
        ) { prefs.wallpaperDim = it },
        slider(
            "bg_blur", R.string.th_wallpaper_blur, Glyphs.WRENCH, 0, 100,
            { prefs.wallpaperBlur }, blurValue()
        ) { prefs.wallpaperBlur = it }
    )

    private fun backgroundModeItem(mode: Int, labelRes: Int, subRes: Int): XmbItem =
        XmbItem(
            id = "background_$mode",
            label = s(labelRes),
            sub = if (prefs.backgroundMode == mode) s(R.string.value_selected) else s(subRes),
            current = prefs.backgroundMode == mode,
            glyph = Glyphs.WRENCH,
            action = XmbAction.Command {
                prefs.backgroundMode = mode
                host.onDisplayPrefsChanged()
            }
        )

    private fun backgroundModeName(mode: Int): Int = when (mode) {
        Prefs.BACKGROUND_WALLPAPER -> R.string.background_wallpaper
        Prefs.BACKGROUND_WAVE_ON_WALLPAPER -> R.string.background_wave_on_wallpaper
        else -> if (prefs.waveType == Prefs.WAVE_TYPE_PSP) R.string.background_psp
                else R.string.background_wave
    }

    private fun waveTypeName(type: Int): Int = when (type) {
        Prefs.WAVE_TYPE_PSP -> R.string.wave_psp
        else -> R.string.wave_ps3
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

    /**
     * The two ways of driving the cross, and under the swipes what belongs to
     * them alone: whether a sideways swipe may cross more than one column.
     */
    private fun controlItems(): List<XmbItem> {
        val items = arrayListOf(
            controlItem(Prefs.CONTROL_SWIPE, R.string.control_swipe, R.string.control_swipe_sub, Glyphs.SWIPE),
            controlItem(Prefs.CONTROL_TAP, R.string.control_tap, R.string.control_tap_sub, Glyphs.TOUCH)
        )
        if (prefs.controlMode == Prefs.CONTROL_SWIPE) {
            items.add(
                toggle(
                    "th_single_column", R.string.th_single_column, Glyphs.WRENCH,
                    prefs.singleColumnSwipe
                ) { prefs.singleColumnSwipe = it }
            )
        }
        return items
    }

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

    /** How the applications are shown, and the categories they are shown in. */
    private fun categoryItems(): List<XmbItem> {
        val mode = prefs.appListMode
        val items = ArrayList<XmbItem>()
        items.add(
            XmbItem(
                id = "th_app_list",
                label = s(R.string.th_app_list),
                sub = s(appListModeName(mode)),
                glyph = Glyphs.WRENCH,
                action = XmbAction.Submenu { appListModeItems() }
            )
        )
        items.add(favoriteCategoryItem())
        // The search has a column of its own only where the bar has no All
        // applications to reach it through.
        if (mode == Prefs.APP_LIST_CATEGORIES) {
            items.add(
                toggle(
                    "th_search_category", R.string.th_search_category, Glyphs.WRENCH,
                    prefs.searchCategory, applied = { host.onCustomCategoriesChanged() }
                ) { prefs.searchCategory = it }
            )
        }
        if (Prefs.hasCategories(mode)) {
            items.add(
                XmbItem(
                    id = "cc_my_categories",
                    label = s(R.string.category_custom),
                    sub = s(R.string.cc_my_categories_sub),
                    glyph = Glyphs.WRENCH,
                    action = XmbAction.Submenu { myCategoriesItems() }
                )
            )
        }
        return items
    }

    /** The three ways the application list can be shown. */
    private fun appListModeItems(): List<XmbItem> = listOf(
        appListModeItem(Prefs.APP_LIST_ALL, R.string.app_list_all, R.string.app_list_all_sub),
        appListModeItem(
            Prefs.APP_LIST_CATEGORIES, R.string.app_list_categories, R.string.app_list_categories_sub
        ),
        appListModeItem(
            Prefs.APP_LIST_CATEGORIES_AND_ALL, R.string.app_list_categories_and_all,
            R.string.app_list_categories_and_all_sub
        )
    )

    /**
     * The plus button, the order of the columns, and every column in the bar.
     * The order is a list of its own, put in order by dragging, rather than
     * buttons on every column moving it one step at a time.
     */
    private fun myCategoriesItems(): List<XmbItem> {
        val items = ArrayList<XmbItem>()
        items.add(
            XmbItem(
                id = "cc_new",
                label = s(R.string.cc_new),
                sub = s(R.string.cc_new_sub),
                glyph = Glyphs.PLUS,
                action = XmbAction.Command { host.createCustomCategory() }
            )
        )
        val categories = prefs.customCategories
        if (categories.size > 1) {
            items.add(
                XmbItem(
                    id = "cc_categories_order",
                    label = s(R.string.cc_categories_order),
                    sub = s(R.string.cc_drag_sub),
                    glyph = Glyphs.UP,
                    action = XmbAction.Reorder(
                        provider = {
                            prefs.customCategories.map { category ->
                                XmbItem(
                                    id = category.id,
                                    label = category.name.ifBlank { s(R.string.cc_untitled) },
                                    sub = context.getString(R.string.apps_count, category.packages.size),
                                    glyph = category.glyph
                                )
                            }
                        },
                        commit = { ids ->
                            prefs.reorderCustomCategories(ids)
                        }
                    )
                )
            )
        }
        for (category in categories) {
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

    private fun appListModeItem(mode: Int, labelRes: Int, subRes: Int): XmbItem =
        XmbItem(
            id = "app_list_$mode",
            label = s(labelRes),
            sub = if (prefs.appListMode == mode) s(R.string.value_selected) else s(subRes),
            current = prefs.appListMode == mode,
            glyph = Glyphs.WRENCH,
            action = XmbAction.Command {
                prefs.appListMode = mode
                host.onCustomCategoriesChanged()
            }
        )

    /**
     * Everything that can be done to one column. The column is looked up again
     * on every rebuild so renaming it, or deleting it, is reflected at once.
     * Where it stands on the bar is set in the order of the categories, one
     * level up, by dragging.
     */
    private fun customCategoryItems(id: String): List<XmbItem> {
        val category = prefs.customCategory(id) ?: return emptyList()
        val items = ArrayList<XmbItem>()
        items.add(
            XmbItem(
                id = "cc_apps_$id",
                label = s(R.string.cc_apps),
                sub = context.getString(R.string.apps_count, category.packages.size),
                glyph = Glyphs.APPS,
                action = XmbAction.Submenu { customCategoryApps(id) }
            )
        )
        if (assigned(category).distinctBy { it.packageName }.size > 1) {
            items.add(
                XmbItem(
                    id = "cc_order_$id",
                    label = s(R.string.cc_order),
                    sub = s(R.string.cc_drag_sub),
                    glyph = Glyphs.UP,
                    action = XmbAction.Reorder(
                        provider = { customCategoryOrder(id) },
                        commit = { packages ->
                            prefs.reorderCustomCategoryApps(id, packages)
                        }
                    )
                )
            )
        }
        items.add(
            XmbItem(
                id = "cc_rename_$id",
                label = s(R.string.cc_rename),
                sub = category.name.ifBlank { s(R.string.cc_untitled) },
                glyph = Glyphs.INFO,
                action = XmbAction.Command { host.renameCustomCategory(id, category.name) }
            )
        )
        items.add(
            XmbItem(
                id = "cc_icon_$id",
                label = s(R.string.cc_icon),
                glyph = category.glyph,
                action = XmbAction.Submenu { customCategoryGlyphs(id) }
            )
        )
        items.add(
            XmbItem(
                id = "cc_delete_$id",
                label = s(R.string.cc_delete),
                glyph = Glyphs.BACK,
                action = XmbAction.Command {
                    host.deleteCustomCategory(id, category.name.ifBlank { s(R.string.cc_untitled) })
                }
            )
        )
        return items
    }

    /**
     * The applications of one column in their order, as rows to be dragged:
     * the id of each row is the package it stands for.
     */
    private fun customCategoryOrder(id: String): List<XmbItem> {
        val category = prefs.customCategory(id) ?: return emptyList()
        return assigned(category).distinctBy { it.packageName }.map { entry ->
            XmbItem(
                id = entry.packageName,
                label = entry.label,
                iconKey = entry.iconKey,
                iconLoader = entry.loadIcon,
                bannerLoader = entry.loadBanner
            )
        }
    }

    /**
     * Every application installed, the way Niagara Launcher edits a category:
     * the whole list stays in front of the user, and what is not in the column
     * is faded rather than taken away, so adding or taking out an application is
     * one touch on it wherever it is.
     */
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
                dimmed = !assigned,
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

    private fun appListModeName(mode: Int): Int = when (mode) {
        Prefs.APP_LIST_ALL -> R.string.app_list_all
        Prefs.APP_LIST_CATEGORIES -> R.string.app_list_categories
        else -> R.string.app_list_categories_and_all
    }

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
        appIconItem(Prefs.APP_ICON_MATERIAL_YOU, R.string.app_icon_material_you),
        appIconItem(Prefs.APP_ICON_GLASS, R.string.app_icon_glass, R.string.app_icon_glass_sub)
    )

    private fun appIconItem(mode: Int, labelRes: Int, subRes: Int = 0): XmbItem = XmbItem(
        id = "app_icon_$mode",
        label = s(labelRes),
        sub = when {
            prefs.appIconMode == mode -> s(R.string.value_selected)
            subRes != 0 -> s(subRes)
            else -> null
        },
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
        Prefs.APP_ICON_GLASS -> R.string.app_icon_glass
        else -> R.string.app_icon_square
    }

    /**
     * The information page: what this is, who wrote it, and where the two
     * backgrounds it draws come from.
     *
     * The credits are not decoration. Neither wave is a picture of the console's
     * — the PS3 one is rebuilt from a disassembly of the firmware module, the
     * PSP one is ported from a shader written for Wallpaper Engine — and both
     * are somebody else's work read and carried over, so the page names them.
     */
    private fun aboutRows(): List<XmbInfoRow> = listOf(
        XmbInfoRow(s(R.string.about_version), versionName()),
        XmbInfoRow(s(R.string.about_author), s(R.string.about_author_value)),
        XmbInfoRow(
            s(R.string.about_source),
            s(R.string.about_source_value),
            url = "https://github.com/hydall/XHS"
        ),
        XmbInfoRow(
            s(R.string.about_wave_ps3),
            s(R.string.about_wave_ps3_value),
            url = "https://github.com/linkev/PlayStation-3-XMB"
        ),
        XmbInfoRow(
            s(R.string.about_wave_psp),
            s(R.string.about_wave_psp_value),
            url = "https://steamcommunity.com/sharedfiles/filedetails/?id=3019859948"
        ),
        XmbInfoRow(
            s(R.string.about_support),
            s(R.string.about_support_value),
            url = "https://buymeacoffee.com/hydall"
        )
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

        /** Id of All applications, the last column wherever it is on the bar. */
        const val ALL_APPS = "apps"
    }

    private fun s(res: Int): String = context.getString(res)

    private fun versionName(): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0"
    } catch (t: Throwable) {
        "1.0"
    }
}
