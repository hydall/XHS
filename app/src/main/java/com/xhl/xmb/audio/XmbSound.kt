package com.xhl.xmb.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * The little menu blips. There is no way to ship the console samples, so the
 * three sounds are synthesised: a short glassy tick when the cursor moves and
 * two chirps for entering and leaving a column.
 */
class XmbSound {

    companion object {
        const val MOVE = 0
        const val ENTER = 1
        const val BACK = 2
        private const val RATE = 44100
    }

    @Volatile
    var enabled: Boolean = true

    private val tracks = HashMap<Int, AudioTrack>()

    /** Builds the PCM buffers. Call it off the main thread. */
    fun prepare() {
        if (tracks.isNotEmpty()) return
        try {
            tracks[MOVE] = build(tick(0.055f, 1180f))
            tracks[ENTER] = build(chirp(0.11f, 760f, 1560f))
            tracks[BACK] = build(chirp(0.11f, 1420f, 700f))
        } catch (t: Throwable) {
            release()
        }
    }

    fun play(kind: Int) {
        if (!enabled) return
        val track = tracks[kind] ?: return
        try {
            track.stop()
        } catch (t: Throwable) {
            // not playing yet, nothing to stop
        }
        try {
            track.reloadStaticData()
            track.play()
        } catch (t: Throwable) {
            // audio is optional, never let it break navigation
        }
    }

    fun release() {
        for (track in tracks.values) {
            try {
                track.release()
            } catch (t: Throwable) {
                // ignored
            }
        }
        tracks.clear()
    }

    private fun build(samples: ShortArray): AudioTrack {
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(samples.size * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(samples, 0, samples.size)
        track.setVolume(0.22f)
        return track
    }

    private fun tick(seconds: Float, frequency: Float): ShortArray {
        val count = (RATE * seconds).toInt()
        val out = ShortArray(count)
        for (i in 0 until count) {
            val t = i.toFloat() / RATE
            val env = exp(-t * 46f) * (1f - exp(-t * 900f))
            val w = 2.0 * PI * frequency * t
            val value = (sin(w) * 0.78 + sin(w * 2.0) * 0.22).toFloat() * env
            out[i] = (value * 26000f).toInt().toShort()
        }
        return out
    }

    private fun chirp(seconds: Float, from: Float, to: Float): ShortArray {
        val count = (RATE * seconds).toInt()
        val out = ShortArray(count)
        var phase = 0.0
        for (i in 0 until count) {
            val t = i.toFloat() / RATE
            val frequency = from + (to - from) * (t / seconds)
            phase += 2.0 * PI * frequency / RATE
            val env = exp(-t * 20f) * (1f - exp(-t * 700f))
            out[i] = (sin(phase).toFloat() * env * 24000f).toInt().toShort()
        }
        return out
    }
}
