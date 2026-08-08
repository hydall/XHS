package com.xhl.xmb.wave

/**
 * Tuning constants for the wave, straight from `ps3xmbwave/spline-settings.js`
 * and `ps3xmbwave/particles-settings.js` of linkev/PlayStation-3-XMB (MIT).
 *
 * The names are kept identical to the reference so the two can be compared side
 * by side; the values are the ones that project settled on after fitting the
 * output of the console's own `spline.elf` SPU module.
 */
object SplineSettings {

    // ------------------------------------------------------------ wave motion

    const val FLOW_SPEED = 0.18f
    const val TENSION = 0.12f
    const val DAMPING = 0.0001f
    const val LENGTH = 0.306001f
    const val SPACING = 407.658f
    const val TIME_STEP = 1.0f

    const val BAND_AMPLITUDE = 0.200f
    const val BAND_SECONDARY_FREQ = 7.0f
    const val BAND_SECONDARY_AMP = 0.025f

    const val TRAVEL_SPEED_1 = 0.25f
    const val TRAVEL_AMP_1 = 0.014f
    const val TRAVEL_SPEED_2 = 0.15f
    const val TRAVEL_AMP_2 = 0.008f

    const val PERTURBATION = 0.0998587f
    const val PERTURBATION_SCALE = 0.07f
    const val WAVE_COS_AMP = 0.09f
    const val WAVE_BIAS = -0.1f
    const val WAVE_HEIGHT_SCALE = 0.5f
    const val WAVE_SOFT_CLIP = 0.22f

    // ------------------------------------------- reverse engineered pipeline

    const val RE_PIPELINE_BLEND = 0.45f
    const val RE_DESCRIPTOR_STRENGTH = 0.7f
    const val RE_SYNTHETIC_DESCRIPTOR_SEED = 1337
    const val RE_SYNTHETIC_DESCRIPTOR_MOTION = 0.65f
    const val RE_KERNEL_GAIN = 0.04f
    const val RE_NORMALIZE_GAIN = 0.08f
    const val RE_KERNEL_PHASE_STEP = 0.45f
    const val RE_INDEX_JITTER = 0.006f
    const val RE_TEMPORAL_SMOOTH = 0.84f

    // ------------------------------------------------------------- shading

    const val FRESNEL_POWER = 4.0f
    const val FRESNEL_SCALE = 0.5f
    const val OPACITY = 0.7f
    const val BRIGHTNESS = 0.98f
    const val Z_DETAIL_SCALE = 0.08f

    // free form deformation applied in the vertex shader
    const val FFD_SCALE_1_X = 5.67726f
    const val FFD_SCALE_1_Y = 1.00077f
    const val FFD_SCALE_1_Z = 1.0f
    const val FFD_SCALE_2_X = 2.82755f
    const val FFD_SCALE_2_Y = 1.27579f
    const val FFD_SCALE_2_Z = 2.88782f
    const val FFD_OFFSET_X = 0.0f
    const val FFD_OFFSET_Y = -0.469999f
    const val FFD_OFFSET_Z = 0.0f
    const val FFD_Y_AMP = 0.05f
    const val FFD_Z_AMP = 0.06f

    // ------------------------------------------------------------ particles

    const val PARTICLE_COUNT = 2000
    const val PARTICLE_OPACITY = 0.75f
    const val PARTICLE_SIZE_BASE = 2.6f
    const val PARTICLE_SIZE_VAR = 1.5f
    const val PARTICLE_FLOW_SPEED = 0.18f

    // --------------------------------------------------------------- meshes

    /** Vertices per side of the wave mesh. */
    const val GRID_RESOLUTION = 100

    /** Size of the displacement texture the pipeline writes each frame. */
    const val SPLINE_TEX_WIDTH = 256
    const val SPLINE_TEX_HEIGHT = 64

    /** B-spline control points used to build one row of that texture. */
    const val CONTROL_POINTS = 28
}
