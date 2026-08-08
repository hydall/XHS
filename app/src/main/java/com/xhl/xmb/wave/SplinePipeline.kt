package com.xhl.xmb.wave

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tanh

/**
 * The XMB wave displacement, generated the way linkev/PlayStation-3-XMB does it
 * in `ps3xmbwave/spline-reverse.js` (MIT).
 *
 * That project traced the console's `spline.elf` SPU module in Ghidra and found
 * the shape of the real pipeline: two DMA blocks come in, `b300` (sixteen
 * scalars) and `b380` (a descriptor stream), `b380` is decoded into a 361 entry
 * table of four floats, `b300` blends into every entry, the entries are
 * normalised, and an eight iteration kernel walks the table and writes eight
 * vectors per iteration. The runtime contents of `b380` are still missing, so
 * they are synthesised here, exactly as the reference does.
 *
 * The result is a [SplineSettings.SPLINE_TEX_WIDTH] x
 * [SplineSettings.SPLINE_TEX_HEIGHT] height field that the vertex shader samples
 * to displace the wave mesh.
 */
class SplinePipeline {

    private companion object {
        const val TABLE_ENTRY_COUNT = 0x169   // 0x1690 / 0x10, the traced table size
        const val LOOP_ITERS = 8              // ceqi r121,r105,0x8
        const val B380_SIZE = 0x2200          // bytes pulled in by LAB_00003580
        const val DESCRIPTOR_STRIDE = 0x130

        /** Constants at 0x991c and 0x9940, used by the normaliser FUN_00003c68. */
        val NORM_A = floatArrayOf(0.39584f, -0.0052389996f, -0.58664495f, 0.189007f)
        val NORM_B = floatArrayOf(-0.003751f, -0.57536095f, 0.161975f, 0.417137f)

        /** The four words r37 is built from in FUN_00005fd8. */
        val R37_WORDS = intArrayOf(0x00, 0x11, 0x22, 0x33)

        /** Vectors the kernel stores per iteration: r12, r13, r14, r15, r9, r4, r87, r89. */
        const val STORES_PER_ITER = 8
        const val KERNEL_VECS = LOOP_ITERS * STORES_PER_ITER

        fun hash01(x: Double): Double = (sin(x) * 43758.5453123).let { it - floor(it) }
    }

    // ------------------------------------------------------------ static data

    /**
     * The descriptor derived part of every table coefficient. `b380` is
     * synthesised from a fixed seed and the artistic constants, so neither it nor
     * the bytes each coefficient reads out of it ever change; only the harmonic
     * added on top moves with time.
     */
    private val coeffStatic = FloatArray(TABLE_ENTRY_COUNT * 16)

    /** sin and cos of the fixed part of that harmonic's angle. */
    private val harmonicSin = FloatArray(TABLE_ENTRY_COUNT * 16)
    private val harmonicCos = FloatArray(TABLE_ENTRY_COUNT * 16)

    /** b300: the sixteen runtime scalars. Only the first four reach the table. */
    private val b300 = floatArrayOf(
        SplineSettings.DAMPING,
        SplineSettings.LENGTH,
        SplineSettings.TENSION,
        SplineSettings.SPACING * 0.001f,
        SplineSettings.WAVE_COS_AMP,
        SplineSettings.WAVE_BIAS,
        SplineSettings.TIME_STEP,
        SplineSettings.PERTURBATION,
        SplineSettings.PERTURBATION_SCALE,
        SplineSettings.FLOW_SPEED,
        SplineSettings.FFD_SCALE_1_X,
        SplineSettings.FFD_SCALE_2_X,
        SplineSettings.FFD_OFFSET_Y,
        SplineSettings.FRESNEL_SCALE,
        SplineSettings.WAVE_HEIGHT_SCALE,
        1.0f
    )

    // --------------------------------------------------------- per frame state

    private val table = FloatArray(TABLE_ENTRY_COUNT * 4)
    private val kernel = FloatArray(KERNEL_VECS * 4)
    private val kernelPrev = FloatArray(KERNEL_VECS * 4)
    private val controlPoints = FloatArray(SplineSettings.CONTROL_POINTS)

    /**
     * Which segment of the cubic B-spline each texel of a row falls in, and the
     * four basis weights there. Every row is sampled at the same evenly spaced
     * positions, so this is the same for all of them and only has to be worked
     * out once; filling a texel is then four multiply adds.
     */
    private val splineSeg = IntArray(SplineSettings.SPLINE_TEX_WIDTH)
    private val splineWeights = FloatArray(SplineSettings.SPLINE_TEX_WIDTH * 4)

    private val v0 = FloatArray(4)
    private val v1 = FloatArray(4)
    private val v2 = FloatArray(4)
    private val v3 = FloatArray(4)
    private val idxFloat = FloatArray(4)

    /**
     * The five waves every control point is built from. Each one is a sine of
     * "something that only depends on the control point" plus "something that
     * only depends on the row", so the per point half is tabulated once here and
     * only the per row half is evaluated while filling the texture.
     */
    private val band = AngleTable { x -> x * 6.2f }
    private val bandSecondary = AngleTable { x -> x * 4.8f }
    private val travel1 = AngleTable { x -> x * Math.PI.toFloat() * 1.3f }
    private val travel2 = AngleTable { x -> x * Math.PI.toFloat() * 2.8f }
    private val ripple = AngleTable { x ->
        x * (4.0f + SplineSettings.LENGTH * 2.0f) * SplineSettings.SPACING * 0.01f
    }

    init {
        buildSplineBasis()

        val b380 = buildB380()
        for (entry in 0 until TABLE_ENTRY_COUNT) {
            val entryBase = entry * 16
            val descBase = (entry * DESCRIPTOR_STRIDE) % B380_SIZE
            for (blk in 0 until 4) {
                for (lane in 0 until 4) {
                    val byteIdx = (descBase + blk * 0x10 + lane * 4 + entry % 7) % B380_SIZE
                    val centered = b380[byteIdx] / 255f * 2f - 1f
                    val angle = entry * 0.07f + blk * 0.91f + lane * 1.37f
                    val i = entryBase + blk * 4 + lane
                    coeffStatic[i] = centered * 0.75f
                    harmonicSin[i] = sin(angle) * 0.25f
                    harmonicCos[i] = cos(angle) * 0.25f
                }
            }
        }
    }

    /**
     * Stand in for the descriptor stream the SPU receives over DMA. Nobody has
     * dumped the real bytes yet, so the reference fills the block with a fixed
     * mix of harmonics and hash noise, and so do we.
     */
    private fun buildB380(): IntArray {
        val seed = SplineSettings.RE_SYNTHETIC_DESCRIPTOR_SEED.toDouble()
        val out = IntArray(B380_SIZE)
        for (i in 0 until B380_SIZE) {
            val f = i.toDouble() / B380_SIZE
            val wave =
                sin(f * 97.0 * (0.3 + SplineSettings.LENGTH)) * 0.5 +
                    sin(f * 211.0 * (0.15 + SplineSettings.TENSION * 3.0)) * 0.3 +
                    sin(f * 17.0 * (0.2 + SplineSettings.PERTURBATION_SCALE * 2.0)) * 0.2
            val noise = hash01(i * 13.37 + seed * 0.01) * 2.0 - 1.0
            val v = ((wave * SplineSettings.RE_DESCRIPTOR_STRENGTH + noise * 0.35 + 1.0) * 0.5)
                .coerceIn(0.0, 1.0)
            out[i] = (v * 255).toInt()
        }
        return out
    }

    // ------------------------------------------------------------------ table

    /**
     * `LAB_00003bf0` followed by `FUN_00003c68`: every entry is four dot products
     * of its coefficient block with the first four scalars of `b300`, then
     * normalised against the constants at 0x991c and 0x9940.
     */
    private fun buildTable(timeSec: Float) {
        val phase = timeSec * SplineSettings.FLOW_SPEED * SplineSettings.TIME_STEP *
            SplineSettings.RE_SYNTHETIC_DESCRIPTOR_MOTION * 0.23f
        val ps = sin(phase)
        val pc = cos(phase)

        for (entry in 0 until TABLE_ENTRY_COUNT) {
            val cBase = entry * 16
            val tBase = entry * 4
            for (lane in 0 until 4) {
                var raw = 0f
                for (blk in 0 until 4) {
                    val i = cBase + blk * 4 + lane
                    // sin(angle + phase) expanded, so the angles can stay precomputed
                    val coeff = coeffStatic[i] + harmonicSin[i] * pc + harmonicCos[i] * ps
                    raw += coeff * b300[blk]
                }
                val denomAbs = max(abs(NORM_B[lane]), 0.05f)
                val denom = if (NORM_B[lane] < 0f) -denomAbs else denomAbs
                val norm = (raw - NORM_A[lane]) / denom * SplineSettings.RE_NORMALIZE_GAIN
                table[tBase + lane] = tanh(norm)
            }
        }
    }

    private fun sampleTable(idx: Float, out: FloatArray) {
        val i0 = floor(idx).toInt() % TABLE_ENTRY_COUNT
        val i1 = (i0 + 1) % TABLE_ENTRY_COUNT
        val t = idx - floor(idx)
        val b0 = i0 * 4
        val b1 = i1 * 4
        for (lane in 0 until 4) {
            out[lane] = table[b0 + lane] * (1f - t) + table[b1 + lane] * t
        }
    }

    // ----------------------------------------------------------------- kernel

    /**
     * `FUN_000045c0`: eight iterations, each picking four table entries and
     * writing eight vectors — four blends and four differences.
     */
    private fun runKernel(timeSec: Float) {
        for (iter in 0 until LOOP_ITERS) {
            val phase = timeSec * SplineSettings.RE_KERNEL_PHASE_STEP + iter * 0.37f

            for (lane in 0 until 4) {
                val word = (R37_WORDS[lane] + iter * 0x13) and 0xff
                // r28 = 19 * (r37 >> 4) + (r37 & 0xF)
                val baseIdx = (19 * ((word shr 4) and 0xff) + (word and 0xf)) % TABLE_ENTRY_COUNT
                val jitter = sin(phase + lane * 0.77f) *
                    SplineSettings.RE_INDEX_JITTER * TABLE_ENTRY_COUNT
                var wrapped = (baseIdx + jitter) % TABLE_ENTRY_COUNT
                if (wrapped < 0f) wrapped += TABLE_ENTRY_COUNT
                idxFloat[lane] = wrapped
            }

            sampleTable(idxFloat[0], v0)
            sampleTable(idxFloat[1], v1)
            sampleTable(idxFloat[2], v2)
            sampleTable(idxFloat[3], v3)

            val mixA = 0.5f + 0.5f * sin(phase * 0.7f)
            val mixB = 0.5f + 0.5f * cos(phase * 0.9f)
            val base = iter * STORES_PER_ITER * 4

            for (lane in 0 until 4) {
                kernel[base + lane] = v0[lane] * (1f - mixA) + v1[lane] * mixA          // r12
                kernel[base + 4 + lane] = v1[lane] * (1f - mixB) + v2[lane] * mixB      // r13
                kernel[base + 8 + lane] = v2[lane] * (1f - mixA) + v3[lane] * mixA      // r14
                kernel[base + 12 + lane] = v3[lane] * (1f - mixB) + v0[lane] * mixB     // r15
                kernel[base + 16 + lane] = v1[lane] - v0[lane]                          // r9
                kernel[base + 20 + lane] = v2[lane] - v1[lane]                          // r4
                kernel[base + 24 + lane] = v3[lane] - v2[lane]                          // r87
                kernel[base + 28 + lane] = v0[lane] - v3[lane]                          // r89
            }
        }

        val smooth = SplineSettings.RE_TEMPORAL_SMOOTH.coerceIn(0f, 0.999f)
        for (i in kernel.indices) {
            val v = kernelPrev[i] * smooth + kernel[i] * (1f - smooth)
            kernel[i] = v
            kernelPrev[i] = v
        }
    }

    // ------------------------------------------------------------ height field

    private fun buildSplineBasis() {
        val width = SplineSettings.SPLINE_TEX_WIDTH
        val n = SplineSettings.CONTROL_POINTS - 3
        for (xi in 0 until width) {
            val u = xi.toFloat() / (width - 1)
            val s = min(max(u * n, 0f), n - 1e-6f)
            val seg = s.toInt()
            val t = s - seg
            val t2 = t * t
            val t3 = t2 * t
            val w = xi * 4
            splineSeg[xi] = seg
            splineWeights[w] = (1f - 3f * t + 3f * t2 - t3) / 6f
            splineWeights[w + 1] = (4f - 6f * t2 + 3f * t3) / 6f
            splineWeights[w + 2] = (1f + 3f * t + 3f * t2 - 3f * t3) / 6f
            splineWeights[w + 3] = t3 / 6f
        }
    }

    /**
     * `sin(a + b)` and `cos(a + b)` where `a` is one of a fixed set of angles,
     * one per control point, and `b` moves. Expanding with the angle addition
     * formula lets the sines and cosines of `a` be tabulated once, which turns
     * the five sines every control point needs into two per row.
     *
     * [angle] receives the control point position, 0 at the left edge, 1 at the
     * right.
     */
    private class AngleTable(angle: (Float) -> Float) {
        private val sinA = FloatArray(SplineSettings.CONTROL_POINTS)
        private val cosA = FloatArray(SplineSettings.CONTROL_POINTS)
        private var sinB = 0f
        private var cosB = 1f

        init {
            for (i in sinA.indices) {
                val a = angle(i.toFloat() / (SplineSettings.CONTROL_POINTS - 1))
                sinA[i] = sin(a)
                cosA[i] = cos(a)
            }
        }

        fun phase(b: Float) {
            sinB = sin(b)
            cosB = cos(b)
        }

        fun sinAt(i: Int): Float = sinA[i] * cosB + cosA[i] * sinB

        fun cosAt(i: Int): Float = cosA[i] * cosB - sinA[i] * sinB
    }

    /**
     * Runs the whole chain for one frame and fills [out], row major, with one
     * height per texel.
     */
    fun writeDisplacement(timeSec: Float, out: FloatArray) {
        buildTable(timeSec)
        runKernel(timeSec)

        val width = SplineSettings.SPLINE_TEX_WIDTH
        val height = SplineSettings.SPLINE_TEX_HEIGHT
        val cp = controlPoints
        val cpCount = cp.size
        val flow = timeSec * SplineSettings.FLOW_SPEED * SplineSettings.TIME_STEP

        for (row in 0 until height) {
            val z = row.toFloat() / (height - 1) * 2f - 1f
            val rowBase = row * width
            val rowPhase = flow * 0.25f + z * 1.7f

            band.phase(rowPhase)
            bandSecondary.phase(z * SplineSettings.BAND_SECONDARY_FREQ + flow * 0.09f)
            travel1.phase(z * 0.8f - flow * SplineSettings.TRAVEL_SPEED_1)
            travel2.phase(-z * 1.2f + flow * SplineSettings.TRAVEL_SPEED_2)
            ripple.phase((z * 4.0f - flow * 0.6f) * SplineSettings.SPACING * 0.01f)

            for (i in 0 until cpCount) {
                // walk the kernel output, interpolating between its vectors
                val kvf = row * 0.93f + i * 0.61f + flow * 0.35f
                var kv0 = floor(kvf).toInt() % KERNEL_VECS
                if (kv0 < 0) kv0 += KERNEL_VECS
                val kv1 = (kv0 + 1) % KERNEL_VECS
                val kt = kvf - floor(kvf)
                val k0 = kv0 * 4
                val k1 = kv1 * 4
                val kx = kernel[k0] * (1f - kt) + kernel[k1] * kt
                val ky = kernel[k0 + 1] * (1f - kt) + kernel[k1 + 1] * kt
                val kz = kernel[k0 + 2] * (1f - kt) + kernel[k1 + 2] * kt
                val kw = kernel[k0 + 3] * (1f - kt) + kernel[k1 + 3] * kt

                val reCore =
                    (kx * 0.45f + ky * 0.25f + kz * 0.2f + kw * 0.1f) * SplineSettings.RE_KERNEL_GAIN +
                        band.sinAt(i) * SplineSettings.BAND_AMPLITUDE +
                        bandSecondary.cosAt(i) * SplineSettings.BAND_SECONDARY_AMP

                val legacy =
                    travel1.sinAt(i) * SplineSettings.TRAVEL_AMP_1 * SplineSettings.TENSION +
                        travel2.sinAt(i) * SplineSettings.TRAVEL_AMP_2 +
                        SplineSettings.PERTURBATION * SplineSettings.PERTURBATION_SCALE *
                        ripple.sinAt(i)

                cp[i] = reCore * SplineSettings.RE_PIPELINE_BLEND +
                    legacy * (1f - SplineSettings.RE_PIPELINE_BLEND)
            }

            for (xi in 0 until width) {
                val seg = splineSeg[xi]
                val w = xi * 4
                out[rowBase + xi] =
                    splineWeights[w] * cp[seg] +
                    splineWeights[w + 1] * cp[seg + 1] +
                    splineWeights[w + 2] * cp[seg + 2] +
                    splineWeights[w + 3] * cp[seg + 3]
            }
        }
    }
}
