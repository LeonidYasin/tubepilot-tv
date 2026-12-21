package com.tubepilot.tv

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import kotlin.math.min

/**
 * Chunked OkHttp DataSource for YouTube googlevideo.com streams.
 * Requests bounded byte ranges (<= 4 MiB) via HTTP `Range: bytes=start-end` so YouTube CDN
 * serves HTTP 206 Partial Content instead of rejecting open-ended requests with HTTP 403.
 */
@OptIn(UnstableApi::class)
class YouTubeChunkedDataSource(
    private val client: OkHttpClient,
    private val userAgent: String,
    private val chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES
) : BaseDataSource(/* isNetwork = */ true) {

    class Factory(
        private val client: OkHttpClient,
        private val userAgent: String,
        private val chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            YouTubeChunkedDataSource(client, userAgent, chunkSizeBytes)
    }

    private var activeDataSpec: DataSpec? = null
    private var currentUri: Uri? = null
    private var currentResponse: Response? = null
    private var currentStream: InputStream? = null
    private var responseHeadersMap: Map<String, List<String>> = emptyMap()

    private var logicalPosition: Long = 0L
    private var logicalRemaining: Long = C.LENGTH_UNSET.toLong()
    private var totalContentLength: Long = C.LENGTH_UNSET.toLong()
    private var chunkBytesRemaining: Long = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        activeDataSpec = dataSpec
        currentUri = dataSpec.uri
        logicalPosition = dataSpec.position
        totalContentLength = extractClenFromUri(dataSpec.uri)
        logicalRemaining = dataSpec.length

        if (totalContentLength > 0L && logicalPosition >= totalContentLength) {
            transferInitializing(dataSpec)
            opened = true
            transferStarted(dataSpec)
            logicalRemaining = 0L
            chunkBytesRemaining = 0L
            return 0L
        }

        transferInitializing(dataSpec)
        val useChunkedRanges = isGoogleVideoPlaybackUri(dataSpec.uri)
        openNextHttpStream(dataSpec, useChunkedRanges)
        opened = true
        transferStarted(dataSpec)

        if (logicalRemaining != C.LENGTH_UNSET.toLong()) {
            return logicalRemaining
        }
        return if (totalContentLength > 0L) {
            (totalContentLength - logicalPosition).coerceAtLeast(0L)
        } else {
            C.LENGTH_UNSET.toLong()
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (logicalRemaining == 0L) return C.RESULT_END_OF_INPUT
        if (totalContentLength > 0L && logicalPosition >= totalContentLength) {
            return C.RESULT_END_OF_INPUT
        }

        if (chunkBytesRemaining == 0L) {
            val uri = currentUri ?: return C.RESULT_END_OF_INPUT
            val spec = activeDataSpec ?: return C.RESULT_END_OF_INPUT
            if (!isGoogleVideoPlaybackUri(uri)) {
                return C.RESULT_END_OF_INPUT
            }
            if (totalContentLength > 0L && logicalPosition >= totalContentLength) {
                return C.RESULT_END_OF_INPUT
            }
            closeCurrentHttpStream()
            openNextHttpStream(spec, useChunkedRanges = true)
            if (chunkBytesRemaining == 0L) {
                return C.RESULT_END_OF_INPUT
            }
        }

        val toRead = buildReadCap(length)
        val stream = currentStream ?: return C.RESULT_END_OF_INPUT
        val read = stream.read(buffer, offset, toRead)
        if (read == -1) {
            if (chunkBytesRemaining > 0L && isGoogleVideoPlaybackUri(currentUri)) {
                throw EOFException("Unexpected end of HTTP chunk at position=$logicalPosition")
            }
            chunkBytesRemaining = 0L
            return C.RESULT_END_OF_INPUT
        }

        logicalPosition += read
        if (logicalRemaining != C.LENGTH_UNSET.toLong()) {
            logicalRemaining = (logicalRemaining - read).coerceAtLeast(0L)
        }
        chunkBytesRemaining = (chunkBytesRemaining - read).coerceAtLeast(0L)
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = currentUri

    override fun getResponseHeaders(): Map<String, List<String>> = responseHeadersMap

    override fun close() {
        currentUri = null
        activeDataSpec = null
        closeCurrentHttpStream()
        if (opened) {
            opened = false
            transferEnded()
        }
    }

    private fun buildReadCap(requestedLength: Int): Int {
        var cap = requestedLength.toLong()
        if (chunkBytesRemaining > 0L) {
            cap = min(cap, chunkBytesRemaining)
        }
        if (logicalRemaining != C.LENGTH_UNSET.toLong()) {
            cap = min(cap, logicalRemaining)
        }
        return cap.toInt().coerceAtLeast(1)
    }

    private fun openNextHttpStream(baseSpec: DataSpec, useChunkedRanges: Boolean) {
        val url = baseSpec.uri.toString()
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)

        baseSpec.httpRequestHeaders.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true) && !k.equals("User-Agent", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }

        var expectedChunkLen = C.LENGTH_UNSET.toLong()
        if (useChunkedRanges) {
            val knownTotal = totalContentLength.takeIf { it > 0L }
            val chunkEnd = computeChunkEnd(
                startPos = logicalPosition,
                requestedLength = logicalRemaining,
                totalContentLength = knownTotal,
                chunkSizeBytes = chunkSizeBytes
            )
            reqBuilder.header("Range", "bytes=$logicalPosition-$chunkEnd")
            expectedChunkLen = (chunkEnd - logicalPosition + 1L).coerceAtLeast(0L)
        } else if (logicalPosition > 0L || logicalRemaining != C.LENGTH_UNSET.toLong()) {
            val endSuffix = if (logicalRemaining != C.LENGTH_UNSET.toLong()) {
                (logicalPosition + logicalRemaining - 1L).toString()
            } else {
                ""
            }
            reqBuilder.header("Range", "bytes=$logicalPosition-$endSuffix")
        }

        val resp = try {
            client.newCall(reqBuilder.build()).execute()
        } catch (ioe: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                ioe,
                baseSpec,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN
            )
        }

        val code = resp.code
        val headersMap = resp.headers.toMultimap()
        responseHeadersMap = headersMap

        if (!resp.isSuccessful) {
            val errBody = runCatching { resp.body?.bytes() }.getOrNull() ?: ByteArray(0)
            resp.close()
            if (code == 416 && totalContentLength > 0L && logicalPosition >= totalContentLength) {
                chunkBytesRemaining = 0L
                logicalRemaining = 0L
                return
            }
            throw HttpDataSource.InvalidResponseCodeException(
                code,
                resp.message,
                null,
                headersMap,
                baseSpec,
                errBody
            )
        }

        val parsedTotal = parseTotalLengthFromContentRange(resp.header("Content-Range"))
        if (parsedTotal > 0L) {
            totalContentLength = parsedTotal
        }
        val body = resp.body
        if (body == null) {
            resp.close()
            throw HttpDataSource.HttpDataSourceException(
                "Empty HTTP response body",
                baseSpec,
                PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                HttpDataSource.HttpDataSourceException.TYPE_OPEN
            )
        }

        val respLen = body.contentLength()
        chunkBytesRemaining = when {
            respLen > 0L -> respLen
            expectedChunkLen > 0L -> expectedChunkLen
            else -> C.LENGTH_UNSET.toLong()
        }
        currentResponse = resp
        currentStream = body.byteStream()
    }

    private fun closeCurrentHttpStream() {
        runCatching { currentStream?.close() }
        runCatching { currentResponse?.close() }
        currentStream = null
        currentResponse = null
        chunkBytesRemaining = 0L
    }

    companion object {
        const val DEFAULT_CHUNK_SIZE_BYTES = 4L * 1024L * 1024L

        fun isGoogleVideoPlaybackUri(uri: Uri?): Boolean {
            if (uri == null) return false
            val host = uri.host.orEmpty()
            val path = uri.path.orEmpty()
            return host.contains("googlevideo.com", ignoreCase = true) &&
                path.contains("videoplayback", ignoreCase = true) &&
                uri.getQueryParameter("clen")?.toLongOrNull() != null &&
                uri.getQueryParameter("range").isNullOrBlank()
        }

        fun extractClenFromUri(uri: Uri?): Long {
            val raw = runCatching { uri?.getQueryParameter("clen") }.getOrNull().orEmpty()
            return raw.toLongOrNull()?.takeIf { it > 0L } ?: C.LENGTH_UNSET.toLong()
        }

        fun parseTotalLengthFromContentRange(header: String?): Long {
            if (header.isNullOrBlank()) return C.LENGTH_UNSET.toLong()
            val slashIdx = header.lastIndexOf('/')
            if (slashIdx < 0 || slashIdx + 1 >= header.length) return C.LENGTH_UNSET.toLong()
            val tail = header.substring(slashIdx + 1).trim()
            if (tail == "*") return C.LENGTH_UNSET.toLong()
            return tail.toLongOrNull()?.takeIf { it > 0L } ?: C.LENGTH_UNSET.toLong()
        }

        fun computeChunkEnd(
            startPos: Long,
            requestedLength: Long,
            totalContentLength: Long?,
            chunkSizeBytes: Long = DEFAULT_CHUNK_SIZE_BYTES
        ): Long {
            var len = chunkSizeBytes.coerceAtLeast(1L)
            if (requestedLength > 0L) {
                len = min(len, requestedLength)
            }
            if (totalContentLength != null && totalContentLength > startPos) {
                len = min(len, totalContentLength - startPos)
            }
            return startPos + len - 1L
        }
    }
}
