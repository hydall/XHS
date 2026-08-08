package com.xhl.xmb.theme

import android.graphics.Color
import com.xhl.xmb.R
import java.util.Calendar

/**
 * A background colour. The whole palette (gradient, wave, crest) is derived from
 * a single base colour, which is what makes "any colour you want" possible while
 * still looking like the original XMB.
 */
class XmbTheme(
    val id: String,
    val nameRes: Int,
    val subRes: Int,
    val base: Int
) {
    val bgTop: Int get() = shade(base, 1.00f, 0.34f)
    val bgBottom: Int get() = shade(base, 0.92f, 0.09f)
    val wave: Int get() = shade(base, 0.60f, 1.20f)
    val accent: Int get() = shade(base, 0.30f, 1.25f)

    companion object {
        fun shade(color: Int, satMul: Float, valMul: Float): Int {
            val hsv = FloatArray(3)
            Color.colorToHSV(color, hsv)
            hsv[1] = (hsv[1] * satMul).coerceIn(0f, 1f)
            hsv[2] = (hsv[2] * valMul).coerceIn(0f, 1f)
            return Color.HSVToColor(hsv)
        }
    }
}

object XmbThemes {

    const val AUTO = "auto"

    /**
     * The twelve seasonal colours the PS3 cycles through when the theme is left
     * on "original". January is icy blue, April is cherry blossom, August is the
     * deep summer blue, December is midnight blue...
     */
    private val MONTH_BASE = intArrayOf(
        0xFF8FB6DE.toInt(), // January   - ice blue
        0xFFE0567F.toInt(), // February  - deep pink
        0xFF7FC24A.toInt(), // March     - spring green
        0xFFF09AC4.toInt(), // April     - cherry blossom
        0xFF4FBF74.toInt(), // May       - fresh green
        0xFF7A7ED8.toInt(), // June      - rain blue/violet
        0xFF3FC7DE.toInt(), // July      - aqua
        0xFF2A6FD0.toInt(), // August    - deep blue
        0xFFE0A03C.toInt(), // September - amber
        0xFFD2662E.toInt(), // October   - autumn orange
        0xFF9B5FC0.toInt(), // November  - purple
        0xFF3B5FA8.toInt()  // December  - midnight blue
    )

    val presets: List<XmbTheme> = listOf(
        XmbTheme(AUTO, R.string.color_auto, R.string.color_auto_sub, 0xFF2E6FD8.toInt()),
        XmbTheme("blue", R.string.color_blue, 0, 0xFF2E6FD8.toInt()),
        XmbTheme("aqua", R.string.color_aqua, 0, 0xFF20B7C8.toInt()),
        XmbTheme("green", R.string.color_green, 0, 0xFF3FAF5F.toInt()),
        XmbTheme("lime", R.string.color_lime, 0, 0xFF9ACD32.toInt()),
        XmbTheme("yellow", R.string.color_yellow, 0, 0xFFE8C33A.toInt()),
        XmbTheme("orange", R.string.color_orange, 0, 0xFFE8862A.toInt()),
        XmbTheme("red", R.string.color_red, 0, 0xFFD8402E.toInt()),
        XmbTheme("pink", R.string.color_pink, 0, 0xFFE86AA8.toInt()),
        XmbTheme("purple", R.string.color_purple, 0, 0xFF8B5FCF.toInt()),
        XmbTheme("indigo", R.string.color_indigo, 0, 0xFF5A5FD0.toInt()),
        XmbTheme("silver", R.string.color_silver, 0, 0xFF9FB0BE.toInt()),
        XmbTheme("graphite", R.string.color_graphite, 0, 0xFF5A6470.toInt())
    )

    fun byId(id: String): XmbTheme = presets.firstOrNull { it.id == id } ?: presets[0]

    /** Swatch shown in the colour list (auto shows the colour of the current month). */
    fun swatchOf(theme: XmbTheme): Int =
        if (theme.id == AUTO) monthBase() else theme.base

    /** The theme actually used for painting: "auto" resolves to the month colour. */
    fun resolve(id: String): XmbTheme {
        val t = byId(id)
        return if (t.id == AUTO) XmbTheme(AUTO, t.nameRes, t.subRes, monthBase()) else t
    }

    private fun monthBase(): Int {
        val month = Calendar.getInstance().get(Calendar.MONTH).coerceIn(0, 11)
        return MONTH_BASE[month]
    }
}
