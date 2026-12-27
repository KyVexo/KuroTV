package com.kurotv.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import com.kurotv.app.data.HttpClient
import com.kurotv.app.data.Prefs
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Tiny zero-dependency image loader engineered for low-RAM Android TV boxes:
 * - Bounded memory LruCache (4–8 MB depending on lowRamMode)
 * - Disk cache pruned to user-selected 15 / 25 / 50 MB limit
 * - Downsampling via inSampleSize + optional RGB_565 (50% less RAM per bitmap!)
 */
class ImageLoader(context: Context, private val prefs: Prefs) {

    private val cacheDir = File(context.cacheDir, "img_cache").apply { mkdirs() }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(3)
    private val placeholder = ColorDrawable(Color.parseColor("#171726"))

    private val memCache = object : LruCache<String, Bitmap>(
        ((Runtime.getRuntime().maxMemory() / 1024L).toInt() / 12).coerceIn(4 * 1024, 12 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun load(url: String?, target: ImageView, reqWidth: Int = 240, reqHeight: Int = 340) {
        target.tag = url
        if (url.isNullOrBlank()) {
            target.setImageDrawable(placeholder)
            return
        }
        val key = "${url}_${reqWidth}x${reqHeight}_${if (prefs.lowRamMode) "565" else "8888"}"
        memCache.get(key)?.let {
            target.setImageBitmap(it)
            return
        }
        target.setImageDrawable(placeholder)

        executor.execute {
            val bitmap = try {
                val diskFile = File(cacheDir, md5(url))
                val bytes = if (diskFile.exists() && diskFile.length() > 0L) {
                    diskFile.setLastModified(System.currentTimeMillis())
                    diskFile.readBytes()
                } else {
                    val (status, downloaded) = HttpClient.getBytes(url, timeoutMs = 10_000)
                    if (status in 200..299 && downloaded.isNotEmpty()) {
                        diskFile.writeBytes(downloaded)
                        trimDiskCacheIfNeeded()
                        downloaded
                    } else null
                }
                bytes?.let { decodeSampled(it, reqWidth, reqHeight) }
            } catch (_: Exception) {
                null
            }

            if (bitmap != null) {
                memCache.put(key, bitmap)
                mainHandler.post {
                    if (target.tag == url) {
                        target.setImageBitmap(bitmap)
                    }
                }
            }
        }
    }

    fun clearMemory() {
        memCache.evictAll()
    }

    fun diskCacheBytes(): Long {
        val files = cacheDir.listFiles() ?: return 0L
        return files.sumOf { it.length() }
    }

    fun clearAllCache() {
        memCache.evictAll()
        cacheDir.listFiles()?.forEach { it.delete() }
    }

    fun trimDiskCacheIfNeeded() {
        val maxBytes = prefs.cacheMb.toLong() * 1024L * 1024L
        val files = cacheDir.listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        files.sortBy { it.lastModified() }
        for (f in files) {
            if (total <= maxBytes * 8 / 10) break
            val len = f.length()
            if (f.delete()) total -= len
        }
    }

    private fun decodeSampled(data: ByteArray, reqW: Int, reqH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        val targetW = if (prefs.lowRamMode) (reqW * 3 / 4).coerceAtLeast(100) else reqW
        val targetH = if (prefs.lowRamMode) (reqH * 3 / 4).coerceAtLeast(100) else reqH
        while (bounds.outWidth / (sample * 2) >= targetW && bounds.outHeight / (sample * 2) >= targetH) {
            sample *= 2
        }

        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = if (prefs.lowRamMode) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(data, 0, data.size, opts)
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        return md.digest(input.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
