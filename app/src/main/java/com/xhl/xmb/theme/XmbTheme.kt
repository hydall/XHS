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

    /**
     * Colour of the ribbons where the gradient is not drawn — the wave over the
     * Android wallpaper. On the console the wave is all but white because the
     * gradient behind it carries the colour; with a wallpaper back there instead
     * there is nothing else of the theme left on screen, so the wave has to be
     * the colour itself. Keeps the saturation the halo throws away, and is
     * lifted to where a ribbon still reads as light rather than as a dark smear.
     */
    fun waveColor(night: Boolean): Int {
        val base = if (night) nightStart else dayEnd
        val hsv = FloatArray(3)
        Color.colorToHSV(base, hsv)
        hsv[1] = (hsv[1] * 0.9f).coerceIn(0f, 1f)
        hsv[2] = hsv[2].coerceIn(0.8f, 1f)
        return Color.HSVToColor(hsv)
    }

    /**
     * One of the two sheets of the PSP background, the second a little deeper
     * than the first.
     *
     * The handheld paints them in dimmed versions of the bright half of its
     * gradient — its own blue runs the background at `0, 0.66, 1` and the two
     * sheets at `0, 0.24, 0.38` and `0, 0.19, 0.31`, which is where the two
     * fractions below come from. The shader draws a seventh of the colour and
     * adds its glow in the same hue, so what carries is the tone and the step
     * between the two, not how strong either is on its own.
     *
     * Built on [waveColor] rather than on one end of the gradient, for the same
     * reason the ribbons are: by night the bright half is the start and by day
     * the end, and a sheet mixed from the dark one would not be there at all.
     */
    fun pspSheetColor(night: Boolean, second: Boolean): Int {
        val base = waveColor(night)
        val level = if (second) PSP_SHEET_2 else PSP_SHEET_1
        return Color.rgb(
            (Color.red(base) * level).toInt().coerceIn(0, 255),
            (Color.green(base) * level).toInt().coerceIn(0, 255),
            (Color.blue(base) * level).toInt().coerceIn(0, 255)
        )
    }

    /**
     * The colour the ribbons come out as on screen, which is not the same thing
     * in the two backgrounds: over its own gradient the wave is all but white,
     * the way the console draws it, and over the wallpaper it is the theme
     * colour itself. Both lifts are the ones the wave shader applies, kept here
     * so that whatever else wants the colour of the wave — the glass the icons
     * are cut from — asks for it in one place instead of guessing.
     */
    fun ribbonColor(night: Boolean, overWallpaper: Boolean): Int =
        if (overWallpaper) lift(waveColor(night), 0.15f) else lift(accent(night), 0.8f)

    /** Mixes [color] into white: an empty channel comes out at [floor], a full one full. */
    private fun lift(color: Int, floor: Float): Int = Color.rgb(
        (255f * (floor + (1f - floor) * (Color.red(color) / 255f))).toInt().coerceIn(0, 255),
        (255f * (floor + (1f - floor) * (Color.green(color) / 255f))).toInt().coerceIn(0, 255),
        (255f * (floor + (1f - floor) * (Color.blue(color) / 255f))).toInt().coerceIn(0, 255)
    )

    /** Disc shown next to the colour name in the picker. */
    fun swatch(night: Boolean): Int = end(night).let { e ->
        if (Color.red(e) + Color.green(e) + Color.blue(e) < 90) start(night) else e
    }

    private companion object {
        /** See [pspSheetColor]: the handheld's two sheets against its background. */
        const val PSP_SHEET_1 = 0.36f
        const val PSP_SHEET_2 = 0.30f
    }
}

object XmbThemes {

    const val AUTO = "auto"

    /** The gradient mixed in the RGB picker, out of the colour Prefs keeps. */
    const val CUSTOM = "custom"

    /** The gradient mixed out of the colour Android took from the wallpaper. */
    const val MATERIAL_YOU = "material_you"

    /** What the picker starts on: the blue of the console's own August. */
    val DEFAULT_CUSTOM: Int = Color.rgb(33, 217, 255)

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

    /**
     * The gradient an id stands for. [materialYouColor] is what the system
     * answered when asked for the colour of the wallpaper, see [MaterialYou];
     * a system with none to give has nothing to build that gradient out of, so
     * the id falls back to "Original" the way an unknown one does.
     */
    fun byId(id: String, customColor: Int, materialYouColor: Int? = null): XmbTheme = when (id) {
        CUSTOM -> custom(customColor)
        MATERIAL_YOU -> materialYouColor?.let { materialYou(it) } ?: presets[0]
        else -> presets.firstOrNull { it.id == id } ?: presets[0]
    }

    /** "Original" resolves to the gradient of the current month, like the console. */
    fun resolve(id: String, customColor: Int, materialYouColor: Int? = null): XmbTheme {
        if (id == MATERIAL_YOU) return materialYouColor?.let { materialYou(it) } ?: month()
        if (id != AUTO) return byId(id, customColor, materialYouColor)
        return month()
    }

    /** The gradient the console would be showing today. */
    private fun month(): XmbTheme =
        MONTHS[Calendar.getInstance().get(Calendar.MONTH).coerceIn(0, 11)]

    /** The gradient mixed out of the colour dialled in on the RGB picker. */
    fun custom(color: Int): XmbTheme =
        mixed(CUSTOM, R.string.color_custom, R.string.color_custom_sub, color)

    /**
     * The same gradient, mixed out of the colour Android took from the
     * wallpaper instead of out of one dialled in by hand — see [MaterialYou].
     * Everything the theme carries follows from it, the wave and the glass the
     * icons are cut from among it, so the cross comes out in the colour the
     * rest of the phone is wearing.
     */
    fun materialYou(color: Int): XmbTheme =
        mixed(MATERIAL_YOU, R.string.color_material_you, R.string.color_material_you_sub, color)

    /**
     * A gradient built out of one colour, the way the console's own are built
     * rather than as a flat fill: by day the colour runs from a deep version of
     * itself to the colour as it was picked, and by night the same hue is taken
     * down to all but black, which is what every night gradient of the PS3 does.
     * The angles are the ones of the August blue, the gradient the picker starts
     * on. Everything else — the wave's tint, the selection halo, the swatch —
     * follows from these four colours as it does for a preset.
     */
    private fun mixed(id: String, nameRes: Int, subRes: Int, color: Int): XmbTheme {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        val h = hsv[0]
        val s = hsv[1]
        val v = hsv[2]
        return XmbTheme(
            id, nameRes, subRes,
            hsv(h, s * 1.15f, v * 0.3f), hsv(h, s, v), 62.5f,
            hsv(h, s * 0.85f, v * 0.5f), hsv(h, s, v * 0.06f), 69.5f
        )
    }

    private fun hsv(hue: Float, saturation: Float, value: Float): Int = Color.HSVToColor(
        floatArrayOf(hue, saturation.coerceIn(0f, 1f), value.coerceIn(0f, 1f))
    )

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
