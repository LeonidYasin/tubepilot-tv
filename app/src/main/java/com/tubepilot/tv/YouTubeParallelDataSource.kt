package com.tubepilot.tv

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.SimpleCache
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Future

/**
 * Wraps [CacheDataSource] and schedules up to 2 parallel background Range lookahead workers
 * (3 total concurrent streams including the active playback reader) into [SimpleCache] for
 * large `video/mp4` (up to 1080p) streams so single-connection YouTube CDN throttling does not stall playback.
 */
@OptIn(UnstableApi::class)
class YouTubeParallelDataSource(
    private val cache: SimpleCache,
    private val upstreamFactory: DataSource.Factory,
    private val delegate: DataSource
) : DataSource {

    class Factory(
        private val cache: SimpleCache,
        private val upstreamFactory: DataSource.Factory,
        private val delegateFactory: DataSource.Factory
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            YouTubeParallelDataSource(cache, upstreamFactory, delegateFactory.createDataSource())
    }

    private var currentUri: Uri? = null
    private var totalClen: Long = C.LENGTH_UNSET.toLong()
    private var readCursor: Long = 0L
    private var lastScheduledEnd: Long = -1L
    private val activeJobs = ConcurrentHashMap<Long, Future<*>>()

    override fun addTransferListener(transferListener: TransferListener) {
        delegate.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        currentUri = dataSpec.uri
        readCursor = dataSpec.position
        totalClen = YouTubeChunkedDataSource.extractClenFromUri(dataSpec.uri)
        val res = delegate.open(dataSpec)
        maybeScheduleLookahead()
        return res
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val n = delegate.read(buffer, offset, length)
        if (n > 0) {
            readCursor += n
            maybeScheduleLookahead()
        }
        return n
    }

    override fun getUri(): Uri? = delegate.uri

    override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders

    override fun close() {
        activeJobs.values.forEach { it.cancel(true) }
        activeJobs.clear()
        currentUri = null
        lastScheduledEnd = -1L
        delegate.close()
    }

    private fun maybeScheduleLookahead() {
        val uri = currentUri ?: return
        if (!YouTubeChunkedDataSource.isGoogleVideoPlaybackUri(uri)) return
        // Only fan out parallel workers for video streams (> 4 MiB); keep audio lightweight.
        if (totalClen in 1L..4_194_304L) return
        val mime = uri.getQueryParameter("mime").orEmpty()
        if (mime.startsWith("audio/", ignoreCase = true)) return

        val alignedBlock = ((readCursor / BLOCK_BYTES) + 1L) * BLOCK_BYTES
        for (step in 0 until LOOKAHEAD_BLOCKS) {
            val start = alignedBlock + step * BLOCK_BYTES
            if (totalClen > 0L && start >= totalClen) break
            if (start <= lastScheduledEnd || activeJobs.containsKey(start)) continue
            val len = if (totalClen > 0L) minOf(BLOCK_BYTES, totalClen - start) else BLOCK_BYTES
            if (len <= 0L) break

            lastScheduledEnd = maxOf(lastScheduledEnd, start + len - 1L)
            val key = uri.toString()
            val f = VideoCacheManager.prefetchExecutor.submit {
                try {
                    val writerDs = CacheDataSource.Factory()
                        .setCache(cache)
                        .setUpstreamDataSourceFactory(upstreamFactory)
                        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                        .createDataSource()
                    val spec = DataSpec.Builder()
                        .setUri(key)
                        .setPosition(start)
                        .setLength(len)
                        .build()
                    CacheWriter(writerDs, spec, ByteArray(32 * 1024), null).cache()
                } catch (_: Throwable) {
                } finally {
                    activeJobs.remove(start)
                }
            }
            activeJobs[start] = f
        }
    }

    companion object {
        private const val BLOCK_BYTES = 1024L * 1024L
        private const val LOOKAHEAD_BLOCKS = 2
    }
}
