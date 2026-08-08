package com.xhl.xmb.theme

import android.graphics.Color
import com.xhl.xmb.R
import java.util.Calendar

/**
 * An XMB background: a two colour linear gradient at a fixed angle, in a day and
 * a night variant, exactly how the console stores it.
 *
 * The twelve gradients below are the real PS3 ones. Sony ships them as `.dds`
 * textures; the colour/angle values used here come from the gradient extraction
 * done by the linkev/PlayStation-3-XMB reverse engineering project (MIT).
 */
class XmbTheme(
    val id: String,
    val nameRes: Int,
    val subRes: Int,
    private val dayStart: Int,
    private val dayEnd: Int,
    private val dayAngle: Float,
    private val nightStart: Int,
    private val nightEnd: Int,
    private val nightAngle: Float
) {
    fun start(night: Boolean): Int = if (night) nightStart else dayStart
    fun end(night: Boolean): Int = if (night) nightEnd else dayEnd
    fun angle(night: Boolean): Float = if (night) nightAngle else dayAngle

    /** Colour of the selection halo and of the wave strands. */
    fun accent(night: Boolean): Int {
        val base = if (night) nightStart else dayEnd
        val hsv = FloatArray(3)
        Color.colorToHSV(base, hsv)
        hsv[1] = (hsv[1] * 0.45f).coerceIn(0f, 1f)
        hsv[2] = (hsv[2] * 1.35f).coerceIn(0.35f, 1f)
        return Color.HSVToColor(hsv)
    }

    /** Disc shown next to the colour name in the picker. */
    fun swatch(night: Boolean): Int = end(night).let { e ->
        if (Color.red(e) + Color.green(e) + Color.blue(e) < 90) start(night) else e
    }
}

object XmbThemes {

    const val AUTO = "auto"

    /** Every gradient the console has, in month order. */
    private val MONTHS: List<XmbTheme> = listOf(
        XmbTheme(
            "m01", R.string.color_silver, 0,
            rgb(197, 197, 197), rgb(201, 201, 201), 90.25f,
            rgb(181, 181, 181), rgb(0, 0, 0), 89.75f
        ),
        XmbTheme(
            "m02", R.string.color_yellow, 0,
            rgb(203, 158, 13), rgb(219, 214, 41), 67f,
            rgb(198, 188, 128), rgb(0, 0, 0), 93.75f
        ),
        XmbTheme(
            "m03", R.string.color_lime, 0,
            rgb(142, 190, 40), rgb(104, 168, 22), 106f,
            rgb(152, 170, 113), rgb(0, 0, 0), 90.25f
        ),
        XmbTheme(
            "m04", R.string.color_pink, 0,
            rgb(216, 182, 182), rgb(231, 66, 117), 136.75f,
            rgb(212, 174, 182), rgb(10, 8, 8), 90.25f
        ),
        XmbTheme(
            "m05", R.string.color_green, 0,
            rgb(19, 108, 19), rgb(24, 156, 24), 1.5f,
            rgb(48, 118, 48), rgb(11, 3, 11), 116f
        ),
        XmbTheme(
            "m06", R.string.color_purple, 0,
            rgb(198, 120, 238), rgb(103, 77, 161), 148.75f,
            rgb(209, 163, 225), rgb(0, 0, 0), 91f
        ),
        XmbTheme(
            "m07", R.string.color_aqua, 0,
            rgb(0, 167, 146), rgb(10, 240, 239), 26.5f,
            rgb(16, 129, 124), rgb(17, 0, 0), 109.75f
        ),
        XmbTheme(
            "m08", R.string.color_blue, 0,
            rgb(0, 0, 95), rgb(33, 217, 255), 62.5f,
            rgb(20, 159, 176), rgb(0, 0, 31), 69.5f
        ),
        XmbTheme(
            "m09", R.string.color_magenta, 0,
            rgb(146, 44, 155), rgb(217, 98, 236), 148.5f,
            rgb(116, 0, 153), rgb(12, 0, 11), 51f
        ),
        XmbTheme(
            "m10", R.string.color_orange, 0,
            rgb(227, 151, 15), rgb(224, 187, 2), 128.5f,
            rgb(216, 142, 0), rgb(0, 0, 0), 89.75f
        ),
        XmbTheme(
            "m11", R.string.color_brown, 0,
            rgb(115, 68, 20), rgb(154, 118, 47), 90f,
            rgb(131, 86, 32), rgb(18, 20, 17), 90f
        ),
        XmbTheme(
            "m12", R.string.color_red, 0,
            rgb(236, 68, 45), rgb(214, 63, 43), 170.5f,
            rgb(157, 59, 44), rgb(0, 0, 3), 118.25f
        )
    )

    /** "Original" first, then the twelve gradients by colour name. */
    val presets: List<XmbTheme> = ArrayList<XmbTheme>(13).apply {
        add(
            XmbTheme(
                AUTO, R.string.color_auto, R.string.color_auto_sub,
                rgb(0, 0, 95), rgb(33, 217, 255), 62.5f,
                rgb(20, 159, 176), rgb(0, 0, 31), 69.5f
            )
        )
        addAll(MONTHS)
    }

    fun byId(id: String): XmbTheme = presets.firstOrNull { it.id == id } ?: presets[0]

    /** "Original" resolves to the gradient of the current month, like the console. */
    fun resolve(id: String): XmbTheme {
        if (id != AUTO) return byId(id)
        val month = Calendar.getInstance().get(Calendar.MONTH).coerceIn(0, 11)
        return MONTHS[month]
    }

    /** dayNight: 0 = follow the clock, 1 = always day, 2 = always night. */
    fun isNight(dayNight: Int): Boolean = when (dayNight) {
        1 -> false
        2 -> true
        else -> {
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            hour < 6 || hour >= 18
        }
    }

    private fun rgb(r: Int, g: Int, b: Int): Int = Color.rgb(r, g, b)
}
