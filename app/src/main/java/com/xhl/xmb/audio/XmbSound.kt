package com.xhl.xmb.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.xhl.xmb.R

/**
 * The little menu blips, played from the `.ogg` samples shipped in res/raw.
 * The pool is built off the main thread, sound is optional and must never
 * break navigation.
 */
class XmbSound(private val context: Context) {

    companion object {
        const val MOVE = 0
        const val ENTER = 1
        const val BACK = 2
        const val MOVE_DOWN = 3
        const val LAUNCH = 4
        const val NOTICE = 5
        const val NOTICE_BACK = 6
        const val UNLOCK = 7

        private const val BGM_VOLUME = 0.35f
    }

    @Volatile
    var enabled: Boolean = true

    @Volatile
    private var ready = false

    private val pool = SoundPool.Builder()
        .setMaxStreams(8)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val ids = HashMap<Int, Int>()
    private var bgmId = 0
    private var bgmStream = 0
    private var bgmPlaying = false

    /** Loads every sample into the pool. Call it off the main thread. */
    fun prepare() {
        if (ready) return
        try {
            ids[MOVE] = load(R.raw.up)
            ids[MOVE_DOWN] = load(R.raw.down)
            ids[ENTER] = load(R.raw.ok)
            ids[BACK] = load(R.raw.cancel)
            ids[LAUNCH] = load(R.raw.launch)
            ids[NOTICE] = load(R.raw.notice)
            ids[NOTICE_BACK] = load(R.raw.notice_back)
            ids[UNLOCK] = load(R.raw.unlock)
            bgmId = load(R.raw.bgm)
            ready = true
        } catch (t: Throwable) {
            release()
        }
    }

    fun play(kind: Int) {
        if (!enabled) return
        val id = ids[kind] ?: return
        try {
            pool.play(id, 1f, 1f, 1, 0, 1f)
        } catch (t: Throwable) {
            // audio is optional, never let it break navigation
        }
    }

    /** Looping background music for the launcher itself. */
    fun startBgm() {
        if (!enabled || bgmPlaying || bgmId == 0) return
        try {
            bgmStream = pool.play(bgmId, BGM_VOLUME, BGM_VOLUME, 1, -1, 1f)
            bgmPlaying = true
        } catch (t: Throwable) {
            // audio is optional
        }
    }

    fun stopBgm() {
        if (!bgmPlaying) return
        try {
            pool.stop(bgmStream)
        } catch (t: Throwable) {
            // ignored
        }
        bgmPlaying = false
    }

    fun release() {
        try {
            pool.release()
        } catch (t: Throwable) {
            // ignored
        }
        ready = false
        bgmPlaying = false
        ids.clear()
    }

    private fun load(rawRes: Int): Int = pool.load(context, rawRes, 1)
}
