package com.xhl.xmb.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.util.Collections
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Rasterises application icons off the main thread.
 *
 * [get] never blocks: the first call schedules the load and returns null, the
 * view paints a placeholder and is invalidated once the bitmap is ready.
 */
class IconCache(private val sizePx: Int, private val onLoaded: () -> Unit) {

    private val main = Handler(Looper.getMainLooper())
    private val exec: ExecutorService = Executors.newFixedThreadPool(2)
    private val pending = Collections.synchronizedSet(HashSet<String>())

    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun get(key: String, loader: () -> Drawable?): Bitmap? {
        cache.get(key)?.let { return it }
        if (!pending.add(key)) return null
        try {
            exec.execute {
                val bmp = try {
                    rasterise(loader())
                } catch (t: Throwable) {
                    null
                }
                main.post {
                    pending.remove(key)
                    if (bmp != null) {
                        cache.put(key, bmp)
                        onLoaded()
                    }
                }
            }
        } catch (t: Throwable) {
            pending.remove(key)
        }
        return null
    }

    fun clear() {
        cache.evictAll()
        pending.clear()
    }

    fun shutdown() {
        exec.shutdownNow()
    }

    private fun rasterise(drawable: Drawable?): Bitmap? {
        if (drawable == null) return null
        if (drawable is BitmapDrawable) {
            val src = drawable.bitmap
            if (src != null && !src.isRecycled && src.width == sizePx && src.height == sizePx) {
                return src.copy(Bitmap.Config.ARGB_8888, false) ?: src
            }
        }
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
        return bmp
    }
}
