package com.xhl.xmb.data

import android.content.Context
import android.content.SharedPreferences
import com.xhl.xmb.theme.XmbThemes

class Prefs(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("xmb", Context.MODE_PRIVATE)

    var themeId: String
        get() = sp.getString(K_THEME, XmbThemes.AUTO) ?: XmbThemes.AUTO
        set(v) = sp.edit().putString(K_THEME, v).apply()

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

    var sounds: Boolean
        get() = sp.getBoolean(K_SOUNDS, true)
        set(v) = sp.edit().putBoolean(K_SOUNDS, v).apply()

    var fullscreen: Boolean
        get() = sp.getBoolean(K_FULLSCREEN, true)
        set(v) = sp.edit().putBoolean(K_FULLSCREEN, v).apply()

    var forceLandscape: Boolean
        get() = sp.getBoolean(K_LANDSCAPE, false)
        set(v) = sp.edit().putBoolean(K_LANDSCAPE, v).apply()

    var showClock: Boolean
        get() = sp.getBoolean(K_CLOCK, true)
        set(v) = sp.edit().putBoolean(K_CLOCK, v).apply()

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

    private companion object {
        const val K_THEME = "theme"
        const val K_SPEED = "wave_speed"
        const val K_AMOUNT = "wave_amount"
        const val K_DAY_NIGHT = "day_night"
        const val K_PARTICLES = "particles"
        const val K_SOUNDS = "sounds"
        const val K_FULLSCREEN = "fullscreen"
        const val K_LANDSCAPE = "landscape"
        const val K_CLOCK = "clock"
    }
}
