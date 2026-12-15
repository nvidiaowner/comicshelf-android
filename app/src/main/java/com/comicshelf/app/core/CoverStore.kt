package com.comicshelf.app.core

import android.graphics.Bitmap
import android.util.LruCache
import java.nio.ByteBuffer

/**
 * Cover bitmaps on the UI side. The heavy lifting (generation, disk JPEG
 * cache, RGBA memory LRU) stays native; this only converts ready RGBA
 * payloads into Bitmaps once per book and keeps a bounded reference so
 * recomposition is free.
 */
object CoverStore {
    private val cache = object : LruCache<Long, Bitmap>(192) {
        override fun sizeOf(key: Long, value: Bitmap): Int = 1
    }

    fun get(bookId: Long): Bitmap? = synchronized(cache) { cache.get(bookId) }

    fun put(bookId: Long, bmp: Bitmap) {
        synchronized(cache) { cache.put(bookId, bmp) }
    }

    /** 清空 UI 侧封面位图缓存（配合"释放全部翻译与封面"）。 */
    fun clear() = synchronized(cache) { cache.evictAll() }

    fun rgbaToBitmap(dims: IntArray, px: ByteArray): Bitmap? {
        if (dims.size < 2) return null
        val w = dims[0]; val h = dims[1]
        val needed = w.toLong() * h.toLong() * 4L
        if (w <= 0 || h <= 0 || needed > px.size.toLong()) return null
        return try {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            // Android ARGB_8888 in copyPixelsFromBuffer natively expects RGBA byte order;
            // avoids allocating an intermediate IntArray and per-pixel Kotlin loop.
            bmp.copyPixelsFromBuffer(ByteBuffer.wrap(px, 0, needed.toInt()))
            bmp
        } catch (t: Throwable) {
            null
        }
    }
}
