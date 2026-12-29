package com.tubepilot.tv

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.DataSpec
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.Executors

/**
 * Shared Media3 LRU disk cache (`cacheDir/media3_video_cache`, 200 MiB cap) plus parallel Range
 * prefetch factory for multi-threaded 1080p streaming and idle feed video-start warmups.
 */
@OptIn(UnstableApi::class)
object VideoCacheManager {

    private const val MAX_CACHE_BYTES = 200L * 1024L * 1024L

    @Volatile
    private var cacheInstance: SimpleCache? = null
    private val cacheLock = Any()

    val prefetchExecutor = Executors.newFixedThreadPool(3)

    fun getCache(context: Context): SimpleCache {
        cacheInstance?.let { return it }
        synchronized(cacheLock) {
            cacheInstance?.let { return it }
            val dir = File(context.applicationContext.cacheDir, "media3_video_cache")
            if (!dir.exists()) dir.mkdirs()
            val dbProvider = StandaloneDatabaseProvider(context.applicationContext)
            val created = SimpleCache(dir, LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES), dbProvider)
            cacheInstance = created
            return created
        }
    }

    fun getCacheSizeBytes(context: Context): Long {
        val dir = File(context.applicationContext.cacheDir, "media3_video_cache")
        if (!dir.exists()) return 0L
        return runCatching {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    fun clearCache(context: Context) {
        synchronized(cacheLock) {
            runCatching {
                cacheInstance?.keys?.toList()?.forEach { k ->
                    cacheInstance?.removeResource(k)
                }
            }
            if (cacheInstance == null) {
                val dir = File(context.applicationContext.cacheDir, "media3_video_cache")
                if (dir.exists()) runCatching { dir.deleteRecursively() }
            }
        }
    }

    fun buildDataSourceFactory(
        context: Context,
        httpClient: OkHttpClient,
        userAgent: String,
        multiThread: Boolean
    ): DataSource.Factory {
        val cache = getCache(context)
        val chunked = YouTubeChunkedDataSource.Factory(
            client = httpClient,
            userAgent = userAgent,
            chunkSizeBytes = 1024L * 1024L
        )
        val cacheReadWriteFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(chunked)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        return if (multiThread) {
            YouTubeParallelDataSource.Factory(
                cache = cache,
                upstreamFactory = chunked,
                delegateFactory = cacheReadWriteFactory
            )
        } else {
            cacheReadWriteFactory
        }
    }

    /**
     * Warms up only the opening range of a video+audio pair inside [SimpleCache]
     * (stays cleanly within YouTube anonymous 206 Partial Content bounds).
     */
    fun prefetchHeadBytes(
        context: Context,
        httpClient: OkHttpClient,
        uriStr: String,
        maxBytes: Long,
        userAgent: String = YouTubeStreamResolver.IOS_USER_AGENT
    ) {
        if (uriStr.isBlank() || maxBytes <= 0L) return
        val cache = getCache(context)
        val upstream = YouTubeChunkedDataSource.Factory(
            client = httpClient,
            userAgent = userAgent,
            chunkSizeBytes = minOf(maxBytes, 1024L * 1024L)
        )
        val writeDs = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .createDataSource()
        val spec = DataSpec.Builder()
            .setUri(uriStr)
            .setPosition(0L)
            .setLength(maxBytes)
            .build()
        runCatching {
            CacheWriter(writeDs, spec, ByteArray(32 * 1024), null).cache()
        }
    }
}
