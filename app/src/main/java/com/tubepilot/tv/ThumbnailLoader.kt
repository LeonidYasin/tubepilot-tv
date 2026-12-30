package com.tubepilot.tv

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.Executors

/**
 * Lightweight OkHttp + LruCache thumbnail loader for native YouTube grids on low-RAM TV boxes.
 * Downsamples thumbnails to ~360x202 to keep heap footprint small while scrolling long History/Playlist feeds.
 */
class ThumbnailLoader(private val httpClient: OkHttpClient) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(3)

    private val cache: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun load(imageView: ImageView, url: String) {
        val clean = url.trim()
        imageView.tag = clean
        if (clean.isBlank()) {
            imageView.setImageDrawable(null)
            return
        }
        cache.get(clean)?.let { cached ->
            if (!cached.isRecycled) {
                imageView.setImageBitmap(cached)
                return
            }
        }
        imageView.setImageDrawable(null)
        pool.execute {
            val bmp = fetchAndDecode(clean) ?: return@execute
            cache.put(clean, bmp)
            mainHandler.post {
                if (imageView.tag == clean) {
                    imageView.setImageBitmap(bmp)
                }
            }
        }
    }

    private fun fetchAndDecode(url: String): Bitmap? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", YouTubeInnerTubeClient.WEB_UA)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val bytes = resp.body?.bytes() ?: return@use null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                val reqW = 720
                val reqH = 405
                var sample = 1
                while (bounds.outWidth / sample > reqW * 2 && bounds.outHeight / sample > reqH * 2) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            }
        }.getOrNull()
    }

    fun clear() {
        cache.evictAll()
    }
}
