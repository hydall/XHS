package com.xhl.xmb.wave

/**
 * Tuning constants for the PSP background, taken from the fragment shader of
 * "PSP XMB Original Theme Wave Animation" (Steam Workshop item 3019859948),
 * which fits the two sheets the handheld draws with a pair of travelling sines
 * instead of the spline the console runs on an SPU.
 *
 * The names say what each number does rather than repeating the one letter
 * locals of the source; the values are the ones the scene ships with.
 */
object PspSettings {

    // ---------------------------------------------------------------- clock

    /** The scene runs its clock at three halves of real time. */
    const val TIME_SCALE = 1.5f

    /** Seconds to a breath of each sheet, and how far the breath swells it. */
    const val BREATHE_PERIOD_1 = 10f
    const val BREATHE_PERIOD_2 = 13f
    const val BREATHE_AMOUNT = 0.15f

    // --------------------------------------------------------------- crests

    /** Grid units to a wavelength: ten across the screen make barely one crest. */
    const val WAVE_LENGTH = 1.7f

    /** Divides the clock — the larger it is, the slower the crest travels. */
    const val WAVE_PERIOD = 12f
    const val WAVE_AMPLITUDE = 0.5f

    /** How far the second sheet's own clock is dragged back and forth. */
    const val WAVE_WOBBLE = 2f

    /** The short ripple laid over both crests, one wavelength to the unit. */
    const val RIPPLE_PERIOD = 5f
    const val RIPPLE_AMP_1 = 0.04f
    const val RIPPLE_AMP_2 = 0.08f

    /** Where the sheets rest, as a fraction of the screen down from the top. */
    const val BASELINE = 2f / 3f

    // --------------------------------------------------------------- layout

    /** Grid units across the screen, and how tall a unit is against the width. */
    const val UNITS_ACROSS = 10f
    const val UNIT_HEIGHT = 0.1f

    /** Wider than this and the scene lays the sheets out by height instead. */
    const val WIDE_ASPECT = 2f
    const val WIDE_UNITS_PER_ASPECT = 5f
    const val WIDE_UNIT_HEIGHT = 1f / 3f

    /**
     * The shape the numbers above were fitted on — the handheld's own 16:9, and
     * the field the sheets are laid out on however the screen is held. Measured
     * against its own width a phone held upright would flatten the sheets into
     * lines; the screen is a window on the middle of this field instead, so the
     * crest keeps the length that goes with its height.
     */
    const val REFERENCE_ASPECT = 16f / 9f

    // -------------------------------------------------------------- shading

    /** A sheet is filled with a seventh of its colour; the rest is the glow. */
    const val SHEET_DIVISOR = 7f

    /** The bright lip along the crest, and the depth at which it has faded. */
    const val EDGE_GLOW = 0.05f
    const val EDGE_DEPTH = 40f

    /** The slow lift deep under the crest, and the depth it comes full at. */
    const val DEPTH_GLOW = 0.2f
    const val DEPTH_DEPTH = 400f

    /** The screen height the two depths above are counted in pixels of. */
    const val REFERENCE_HEIGHT = 1080f

    /** Half the range of the noise mixed in, against banding on 8 bit panels. */
    const val DITHER = 0.0026f
}
