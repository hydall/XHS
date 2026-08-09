package com.xhl.xmb.data

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import com.xhl.xmb.R
import com.xhl.xmb.model.XmbAction
import com.xhl.xmb.model.XmbCategory
import com.xhl.xmb.model.XmbItem
import com.xhl.xmb.theme.XmbThemes
import com.xhl.xmb.ui.Glyphs

/**
 * Builds the XMB tree: the nine columns of the horizontal bar in the order the
 * PS3 uses, plus the Settings sub menus.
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
    }

    @Volatile
    private var apps: List<AppRepository.Entry> = emptyList()

    /** Rebuilds the tree from the applications loaded last, after a setting changed. */
    fun rebuild(): List<XmbCategory> = build(apps)

    fun build(installed: List<AppRepository.Entry>): List<XmbCategory> {
        apps = installed
        return listOf(
            XmbCategory("users", s(R.string.cat_users), Glyphs.USERS, usersItems()),
            XmbCategory("settings", s(R.string.cat_settings), Glyphs.SETTINGS, settingsItems()),
            XmbCategory("photo", s(R.string.cat_photo), Glyphs.PHOTO, group(AppRepository.Group.PHOTO)),
            XmbCategory("music", s(R.string.cat_music), Glyphs.MUSIC, group(AppRepository.Group.MUSIC)),
            XmbCategory("video", s(R.string.cat_video), Glyphs.VIDEO, group(AppRepository.Group.VIDEO)),
            XmbCategory("game", s(R.string.cat_game), Glyphs.GAME, group(AppRepository.Group.GAME)),
            XmbCategory("apps", s(R.string.cat_apps), Glyphs.APPS, allApps()),
            XmbCategory("network", s(R.string.cat_network), Glyphs.NETWORK, group(AppRepository.Group.NETWORK)),
            XmbCategory("friends", s(R.string.cat_friends), Glyphs.FRIENDS, group(AppRepository.Group.FRIENDS))
        )
    }

    // -------------------------------------------------------------- columns

    private fun group(g: AppRepository.Group): List<XmbItem> {
        val items = apps.filter { it.group == g }.map { appItem(it) }
        return items.ifEmpty { listOf(emptyItem()) }
    }

    private fun allApps(): List<XmbItem> {
        val items = apps.map { appItem(it) }
        return items.ifEmpty { listOf(emptyItem()) }
    }

    private fun appItem(entry: AppRepository.Entry): XmbItem = XmbItem(
        id = entry.key,
        label = entry.label,
        iconKey = entry.key,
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

    private fun usersItems(): List<XmbItem> = listOf(
        XmbItem(
            id = "user_self",
            label = userName(),
            sub = s(R.string.users_owner_sub),
            glyph = Glyphs.USER,
            action = XmbAction.Launch { source ->
                host.launchIntent(Intent(Settings.ACTION_SETTINGS), source)
            }
        ),
        intentItem(
            "user_accounts", R.string.users_accounts, Glyphs.FOLDER,
            Settings.ACTION_SYNC_SETTINGS, R.string.users_accounts_sub
        ),
        intentItem(
            "user_security", R.string.users_security, Glyphs.LOCK,
            Settings.ACTION_SECURITY_SETTINGS, R.string.users_security_sub
        ),
        intentItem(
            "user_home", R.string.users_home_app, Glyphs.SCREEN_FULL,
            Settings.ACTION_HOME_SETTINGS, R.string.users_home_app_sub
        )
    )

    private fun settingsItems(): List<XmbItem> = listOf(
        XmbItem(
            id = "st_theme",
            label = s(R.string.st_theme),
            sub = s(R.string.st_theme_sub),
            glyph = Glyphs.PALETTE,
            action = XmbAction.Submenu { xhsItems() }
        ),
        intentItem("st_display", R.string.st_display, Glyphs.DISPLAY, Settings.ACTION_DISPLAY_SETTINGS),
        intentItem("st_sound", R.string.st_sound, Glyphs.SOUND, Settings.ACTION_SOUND_SETTINGS),
        intentItem("st_network", R.string.st_network, Glyphs.WIFI, Settings.ACTION_WIFI_SETTINGS),
        intentItem("st_bluetooth", R.string.st_bluetooth, Glyphs.BLUETOOTH, Settings.ACTION_BLUETOOTH_SETTINGS),
        intentItem("st_apps", R.string.st_apps, Glyphs.APPS, Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS),
        intentItem("st_storage", R.string.st_storage, Glyphs.STORAGE, Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
        intentItem("st_datetime", R.string.st_datetime, Glyphs.CLOCK, Settings.ACTION_DATE_SETTINGS),
        intentItem("st_language", R.string.st_language, Glyphs.NETWORK, Settings.ACTION_LOCALE_SETTINGS),
        intentItem("st_home", R.string.users_home_app, Glyphs.SCREEN_FULL, Settings.ACTION_HOME_SETTINGS),
        intentItem("st_system", R.string.st_system, Glyphs.GEAR, Settings.ACTION_SETTINGS),
        XmbItem(
            id = "st_about",
            label = s(R.string.st_about),
            glyph = Glyphs.INFO,
            action = XmbAction.Submenu { aboutItems() }
        )
    )

    // ----------------------------------------------------------- XHS settings

    private fun xhsItems(): List<XmbItem> = listOf(
        XmbItem(
            id = "th_control",
            label = s(R.string.th_control),
            sub = s(controlModeName(prefs.controlMode)),
            glyph = if (prefs.controlMode == Prefs.CONTROL_TAP) Glyphs.TOUCH else Glyphs.SWIPE,
            action = XmbAction.Submenu { controlItems() }
        ),
        XmbItem(
            id = "th_color",
            label = s(R.string.th_color),
            sub = s(XmbThemes.byId(prefs.themeId).nameRes),
            glyph = Glyphs.PALETTE,
            action = XmbAction.Submenu { colorItems() }
        ),
        XmbItem(
            id = "th_daynight",
            label = s(R.string.th_daynight),
            sub = s(
                when (prefs.dayNight) {
                    1 -> R.string.daynight_day
                    2 -> R.string.daynight_night
                    else -> R.string.daynight_auto
                }
            ),
            glyph = Glyphs.POWER,
            action = XmbAction.Command {
                prefs.dayNight = (prefs.dayNight + 1) % 3
                host.onThemeChanged()
            }
        ),
        XmbItem(
            id = "th_speed",
            label = s(R.string.th_wave_speed),
            sub = s(
                when (prefs.waveSpeed) {
                    0 -> R.string.speed_slow
                    2 -> R.string.speed_fast
                    else -> R.string.speed_normal
                }
            ),
            glyph = Glyphs.SPEED,
            action = XmbAction.Command {
                prefs.waveSpeed = (prefs.waveSpeed + 1) % 3
                host.onDisplayPrefsChanged()
            }
        ),
        XmbItem(
            id = "th_amount",
            label = s(R.string.th_wave_amount),
            sub = s(
                when (prefs.waveAmount) {
                    0 -> R.string.amount_low
                    2 -> R.string.amount_high
                    else -> R.string.amount_normal
                }
            ),
            glyph = Glyphs.SPARKLE,
            action = XmbAction.Command {
                prefs.waveAmount = (prefs.waveAmount + 1) % 3
                host.onDisplayPrefsChanged()
            }
        ),
        toggle("th_particles", R.string.th_particles, Glyphs.SPARKLE, prefs.particles) {
            prefs.particles = it
        },
        toggle("th_sound", R.string.th_sound, Glyphs.SOUND, prefs.sounds) {
            prefs.sounds = it
        },
        toggle("th_fullscreen", R.string.th_fullscreen, Glyphs.SCREEN_FULL, prefs.fullscreen) {
            prefs.fullscreen = it
        },
        toggle("th_landscape", R.string.th_landscape, Glyphs.DISPLAY, prefs.forceLandscape) {
            prefs.forceLandscape = it
        },
        toggle("th_clock", R.string.th_clock, Glyphs.CLOCK, prefs.showClock) {
            prefs.showClock = it
        },
        toggle("th_clock_style", R.string.th_clock_style, Glyphs.CLOCK, prefs.originalClockStyle) {
            prefs.originalClockStyle = it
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
        },
        XmbItem(
            id = "th_reset",
            label = s(R.string.th_reset),
            glyph = Glyphs.BACK,
            action = XmbAction.Command {
                prefs.reset()
                host.onThemeChanged()
                host.onDisplayPrefsChanged()
                host.onAppIconModeChanged()
            }
        )
    )

    private fun colorItems(): List<XmbItem> {
        val night = XmbThemes.isNight(prefs.dayNight)
        return XmbThemes.presets.map { theme ->
            val selected = theme.id == prefs.themeId
            XmbItem(
                id = "color_" + theme.id,
                label = s(theme.nameRes),
                sub = when {
                    selected -> s(R.string.value_selected)
                    theme.subRes != 0 -> s(theme.subRes)
                    else -> null
                },
                swatch = theme.swatch(night),
                action = XmbAction.Command {
                    prefs.themeId = theme.id
                    host.onThemeChanged()
                }
            )
        }
    }

    private fun controlItems(): List<XmbItem> = listOf(
        controlItem(Prefs.CONTROL_SWIPE, R.string.control_swipe, R.string.control_swipe_sub, Glyphs.SWIPE),
        controlItem(Prefs.CONTROL_TAP, R.string.control_tap, R.string.control_tap_sub, Glyphs.TOUCH)
    )

    private fun controlItem(mode: Int, labelRes: Int, subRes: Int, glyph: String): XmbItem = XmbItem(
        id = "control_$mode",
        label = s(labelRes),
        sub = if (prefs.controlMode == mode) s(R.string.value_selected) else s(subRes),
        glyph = glyph,
        action = XmbAction.Command {
            prefs.controlMode = mode
            host.onDisplayPrefsChanged()
        }
    )

    private fun controlModeName(mode: Int): Int =
        if (mode == Prefs.CONTROL_TAP) R.string.control_tap else R.string.control_swipe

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

    private fun toggle(
        id: String,
        labelRes: Int,
        glyph: String,
        value: Boolean,
        apply: (Boolean) -> Unit
    ): XmbItem = XmbItem(
        id = id,
        label = s(labelRes),
        sub = s(if (value) R.string.value_on else R.string.value_off),
        glyph = glyph,
        action = XmbAction.Command {
            apply(!value)
            host.onDisplayPrefsChanged()
        }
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
        apply: (Int) -> Unit
    ): XmbItem = XmbItem(
        id = id,
        label = s(labelRes),
        glyph = glyph,
        action = XmbAction.Slider(minimum, maximum, value) { newValue ->
            apply(newValue)
            host.onDisplayPrefsChanged()
        }
    )

    private fun s(res: Int): String = context.getString(res)

    private fun userName(): String {
        val manager = context.getSystemService(Context.USER_SERVICE) as? UserManager
        val name = try {
            manager?.userName
        } catch (t: Throwable) {
            null
        }
        if (!name.isNullOrBlank()) return name
        val device = try {
            Settings.Global.getString(context.contentResolver, "device_name")
        } catch (t: Throwable) {
            null
        }
        if (!device.isNullOrBlank()) return device
        return s(R.string.users_player)
    }

    private fun versionName(): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0"
    } catch (t: Throwable) {
        "1.0"
    }
}
