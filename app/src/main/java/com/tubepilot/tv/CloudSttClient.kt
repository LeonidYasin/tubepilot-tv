package com.tubepilot.tv

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/**
 * Cloud Speech-to-Text helper for recovering speech in video segments that have no YouTube server captions
 * (or whole videos with subtitles disabled).
 *
 * Extracts only the missing `[startMs, endMs]` audio slice via Android `MediaExtractor` + `MediaMuxer`
 * (optionally decoding to 16 kHz mono WAV for universal OpenRouter/Whisper compatibility) and sends
 * to either OpenAI/Groq-compatible `/audio/transcriptions` or OpenRouter multimodal `input_audio`.
 */
object CloudSttClient {

    data class TimeGap(
        val startMs: Long,
        val endMs: Long
    ) {
        val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
    }

    private val LINE_TS_RE = Pattern.compile("^\\[?(\\d{1,2}:\\d{2}(?::\\d{2})?)\\]?\\s*(.+)$")

    fun findUncaptionedGaps(
        cues: List<SubtitleCueMatcher.CueSegment>,
        durationMs: Long,
        minGapMs: Long = 12_000L,
        maxSliceMs: Long = 90_000L
    ): List<TimeGap> {
        val rawGaps = mutableListOf<TimeGap>()
        if (cues.isEmpty()) {
            val total = if (durationMs > 0L) minOf(durationMs, 360_000L) else 180_000L
            if (total >= 3_000L) rawGaps += TimeGap(0L, total)
        } else {
            val sorted = cues.sortedBy { it.startMs }
            val firstStart = sorted.first().startMs.coerceAtLeast(0L)
            if (firstStart >= minGapMs) {
                rawGaps += TimeGap(0L, firstStart)
            }
            var prevEnd = sorted.first().endMs.coerceAtLeast(firstStart + 500L)
            for (i in 1 until sorted.size) {
                val c = sorted[i]
                if (c.startMs - prevEnd >= minGapMs) {
                    rawGaps += TimeGap(prevEnd, c.startMs)
                }
                if (c.endMs > prevEnd) prevEnd = c.endMs
            }
            if (durationMs > 0L && durationMs - prevEnd >= minGapMs) {
                rawGaps += TimeGap(prevEnd, durationMs)
            }
        }
        val sliceLim = maxSliceMs.coerceAtLeast(15_000L)
        val split = mutableListOf<TimeGap>()
        for (g in rawGaps) {
            var cur = g.startMs
            while (cur < g.endMs) {
                val nxt = minOf(cur + sliceLim, g.endMs)
                if (nxt - cur >= 3_000L) {
                    split += TimeGap(cur, nxt)
                }
                cur = nxt
            }
        }
        return split
    }

    fun pickGapForPosition(gaps: List<TimeGap>, posMs: Long): TimeGap? {
        if (gaps.isEmpty()) return null
        return gaps.firstOrNull { posMs in it.startMs..it.endMs }
            ?: gaps.minByOrNull { g ->
                when {
                    posMs < g.startMs -> g.startMs - posMs
                    posMs > g.endMs -> posMs - g.endMs
                    else -> 0L
                }
            }
    }

    fun mergeRecoveredCues(
        existing: List<SubtitleCueMatcher.CueSegment>,
        recovered: List<SubtitleCueMatcher.CueSegment>
    ): List<SubtitleCueMatcher.CueSegment> {
        if (recovered.isEmpty()) return existing
        if (existing.isEmpty()) return SubtitleCueMatcher.mergeSegments(recovered)
        val combined = (existing + recovered).sortedBy { it.startMs }
        return SubtitleCueMatcher.mergeSegments(combined, alreadyCleaned = false)
    }

    fun parseWhisperVerboseJson(
        rawJson: String,
        offsetMs: Long,
        fallbackEndMs: Long
    ): List<SubtitleCueMatcher.CueSegment> {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val segments = obj.optJSONArray("segments")
        val out = mutableListOf<SubtitleCueMatcher.CueSegment>()
        if (segments != null && segments.length() > 0) {
            for (i in 0 until segments.length()) {
                val s = segments.optJSONObject(i) ?: continue
                val clean = SubtitleCueMatcher.cleanCueText(s.optString("text", ""))
                if (clean.isBlank()) continue
                val st = offsetMs + (s.optDouble("start", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                val en = offsetMs + (s.optDouble("end", 0.0) * 1000.0).toLong().coerceAtLeast(1000L)
                out += SubtitleCueMatcher.CueSegment(st, maxOf(st + 800L, en), clean)
            }
        }
        if (out.isEmpty()) {
            val fullText = SubtitleCueMatcher.cleanCueText(obj.optString("text", ""))
            if (fullText.isNotBlank()) {
                out += SubtitleCueMatcher.CueSegment(offsetMs, maxOf(offsetMs + 2000L, fallbackEndMs), fullText)
            }
        }
        return out
    }

    fun parseTimestampedSttReply(
        reply: String,
        offsetMs: Long,
        gapDurationMs: Long
    ): List<SubtitleCueMatcher.CueSegment> {
        val lines = reply.lines().map { it.trim() }.filter { it.isNotBlank() }
        val rawCues = mutableListOf<Pair<Long, String>>()
        for (line in lines) {
            val m = LINE_TS_RE.matcher(line)
            if (m.matches()) {
                val ts = parseTsToMs(m.group(1) ?: "0:00")
                val body = SubtitleCueMatcher.cleanCueText(m.group(2) ?: "")
                if (body.isNotBlank()) rawCues += ts to body
            }
        }
        if (rawCues.isEmpty()) {
            val single = SubtitleCueMatcher.cleanCueText(reply)
            if (single.isBlank() || single.equals("[тишина]", true) || single.equals("silence", true)) {
                return emptyList()
            }
            return listOf(SubtitleCueMatcher.CueSegment(offsetMs, offsetMs + gapDurationMs.coerceAtLeast(2500L), single))
        }
        val out = mutableListOf<SubtitleCueMatcher.CueSegment>()
        for (i in rawCues.indices) {
            val relStart = rawCues[i].first.coerceIn(0L, gapDurationMs.coerceAtLeast(5000L))
            val relEnd = if (i + 1 < rawCues.size) {
                rawCues[i + 1].first.coerceAtLeast(relStart + 1000L)
            } else {
                maxOf(relStart + 2500L, gapDurationMs)
            }
            out += SubtitleCueMatcher.CueSegment(offsetMs + relStart, offsetMs + relEnd, rawCues[i].second)
        }
        return out
    }

    private fun parseTsToMs(ts: String): Long {
        val parts = ts.split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60L + parts[1]) * 1000L
            3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]) * 1000L
            else -> 0L
        }
    }

    fun formatTimeMs(ms: Long): String {
        val total = (ms / 1000L).coerceAtLeast(0L)
        val h = total / 3600L
        val m = (total % 3600L) / 60L
        val s = total % 60L
        return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    private fun buildSttHttp(http: OkHttpClient): OkHttpClient = http.newBuilder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun validateSttCredentials(
        sttBaseUrl: String,
        sttApiKey: String
    ): Pair<String, String> {
        val cleanBase = sttBaseUrl.trim().trimEnd('/')
        require(cleanBase.startsWith("http://") || cleanBase.startsWith("https://")) {
            "Укажите корректный STT Base URL в Настройках."
        }
        val cleanKey = AppPrefs.normalizeApiKey(sttApiKey)
        val isLocal = DirectApiClient.isLocalOrPrivateUrl(cleanBase)
        if (!isLocal) {
            require(cleanKey.isNotBlank()) {
                "Не задан API-ключ облачного STT (Groq Whisper, OpenAI или OpenRouter)."
            }
        }
        return cleanBase to cleanKey
    }

    private fun transcribePreparedM4aFile(
        sttHttp: OkHttpClient,
        preparedM4a: File,
        wavFile: File,
        gap: TimeGap,
        cleanBase: String,
        cleanKey: String,
        sttModel: String,
        langHint: String,
        onStatus: (String) -> Unit
    ): List<SubtitleCueMatcher.CueSegment> {
        val isOpenRouter = cleanBase.contains("openrouter.ai", ignoreCase = true)
        val uploadFile: File
        val audioExt: String
        if (isOpenRouter) {
            onStatus("🔄 Декодирую аудио в WAV (16 кГц) для облачного STT...")
            val decoded = runCatching { decodeAudioFileTo16kMonoWav(preparedM4a, wavFile) }.getOrDefault(false)
            if (decoded && wavFile.exists() && wavFile.length() > 1024L) {
                uploadFile = wavFile
                audioExt = "wav"
            } else {
                uploadFile = preparedM4a
                audioExt = "mp3"
            }
        } else {
            uploadFile = preparedM4a
            audioExt = "m4a"
        }

        val sizeKb = uploadFile.length() / 1024L
        val effModel = sttModel.trim().ifBlank {
            when {
                isOpenRouter -> "google/gemini-2.5-flash"
                cleanBase.contains("groq.com", ignoreCase = true) -> "whisper-large-v3-turbo"
                else -> "whisper-1"
            }
        }
        onStatus("☁ Распознаю речь ($effModel, ${sizeKb} КБ)...")

        return if (isOpenRouter) {
            callOpenRouterAudioStt(
                http = sttHttp,
                baseUrl = cleanBase,
                apiKey = cleanKey,
                model = effModel,
                audioFile = uploadFile,
                format = audioExt,
                gap = gap,
                langHint = langHint
            )
        } else {
            callWhisperTranscriptions(
                http = sttHttp,
                baseUrl = cleanBase,
                apiKey = cleanKey,
                model = effModel,
                audioFile = uploadFile,
                gap = gap,
                langHint = langHint
            )
        }
    }

    suspend fun transcribeLocalAudioFile(
        http: OkHttpClient,
        cacheDir: File,
        audioFile: File,
        gap: TimeGap,
        sttBaseUrl: String,
        sttApiKey: String,
        sttModel: String,
        langHint: String = "ru",
        onStatus: (String) -> Unit = {}
    ): Result<List<SubtitleCueMatcher.CueSegment>> = withContext(Dispatchers.IO) {
        val m4aFile = File(cacheDir, "stt_mse_trim_${System.currentTimeMillis()}_${gap.startMs / 1000L}.m4a")
        val wavFile = File(cacheDir, "stt_mse_${System.currentTimeMillis()}_${gap.startMs / 1000L}.wav")
        try {
            val (cleanBase, cleanKey) = validateSttCredentials(sttBaseUrl, sttApiKey)
            require(audioFile.exists() && audioFile.length() > 1024L) {
                "Локальный аудиофайл MSE пуст или не найден."
            }
            val sttHttp = buildSttHttp(http)
            onStatus("🎞 Готовлю MSE-аудиофрагмент (${audioFile.length() / 1024L} КБ)...")
            extractM4aSliceFromLocalFile(audioFile, false, gap.startMs, gap.endMs, m4aFile)
            val preparedM4a = if (m4aFile.exists() && m4aFile.length() > 512L) m4aFile else audioFile
            val cues = transcribePreparedM4aFile(
                sttHttp = sttHttp,
                preparedM4a = preparedM4a,
                wavFile = wavFile,
                gap = gap,
                cleanBase = cleanBase,
                cleanKey = cleanKey,
                sttModel = sttModel,
                langHint = langHint,
                onStatus = onStatus
            )
            Result.success(cues)
        } catch (t: Throwable) {
            onStatus("Ошибка STT: ${t.message ?: t.javaClass.simpleName}")
            Result.failure(t)
        } finally {
            runCatching { m4aFile.delete() }
            runCatching { wavFile.delete() }
        }
    }

    suspend fun transcribeGap(
        http: OkHttpClient,
        cacheDir: File,
        videoId: String,
        gap: TimeGap,
        sttBaseUrl: String,
        sttApiKey: String,
        sttModel: String,
        langHint: String = "ru",
        onStatus: (String) -> Unit = {}
    ): Result<List<SubtitleCueMatcher.CueSegment>> = withContext(Dispatchers.IO) {
        val rawSrcFile = File(cacheDir, "stt_raw_${videoId}_${gap.startMs / 1000L}.m4a")
        val m4aFile = File(cacheDir, "stt_${videoId}_${gap.startMs / 1000L}.m4a")
        val wavFile = File(cacheDir, "stt_${videoId}_${gap.startMs / 1000L}.wav")
        try {
            val (cleanBase, cleanKey) = validateSttCredentials(sttBaseUrl, sttApiKey)
            val sttHttp = buildSttHttp(http)

            onStatus("🎵 Получаю аудиопоток (${formatTimeMs(gap.startMs)}–${formatTimeMs(gap.endMs)})...")
            val resolved = YouTubeStreamResolver.fetchFromInnertube(sttHttp, videoId).getOrElse {
                error("Не удалось получить аудиопоток YouTube для $videoId: ${it.message}")
            }
            val audioUrl = resolved.audio?.url?.takeIf { it.startsWith("http") }
                ?: resolved.progressiveUrl?.takeIf { it.startsWith("http") }
                ?: error("Прямая аудиодорожка (m4a) недоступна.")

            onStatus("✂ Скачиваю фрагмент речи ${formatTimeMs(gap.startMs)}–${formatTimeMs(gap.endMs)}...")
            val isSidxClip = downloadAudioClipToLocalFile(sttHttp, audioUrl, gap.startMs, gap.endMs, rawSrcFile)
            require(rawSrcFile.exists() && rawSrcFile.length() > 1024L) {
                "Не удалось скачать фрагмент аудио с сервера YouTube."
            }

            onStatus("🎞 Готовлю аудиофайл (${rawSrcFile.length() / 1024L} КБ)...")
            extractM4aSliceFromLocalFile(rawSrcFile, isSidxClip, gap.startMs, gap.endMs, m4aFile)
            val preparedM4a = if (m4aFile.exists() && m4aFile.length() > 512L) m4aFile else rawSrcFile

            val cues = transcribePreparedM4aFile(
                sttHttp = sttHttp,
                preparedM4a = preparedM4a,
                wavFile = wavFile,
                gap = gap,
                cleanBase = cleanBase,
                cleanKey = cleanKey,
                sttModel = sttModel,
                langHint = langHint,
                onStatus = onStatus
            )
            Result.success(cues)
        } catch (t: Throwable) {
            onStatus("Ошибка STT: ${t.message ?: t.javaClass.simpleName}")
            Result.failure(t)
        } finally {
            runCatching { rawSrcFile.delete() }
            runCatching { m4aFile.delete() }
            runCatching { wavFile.delete() }
        }
    }

    data class SidxSlice(
        val moovEnd: Int,
        val rangeStart: Long,
        val rangeEnd: Long
    )

    private fun readUInt16BE(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    private fun readUInt32BE(b: ByteArray, off: Int): Long =
        ((b[off].toLong() and 0xFFL) shl 24) or
            ((b[off + 1].toLong() and 0xFFL) shl 16) or
            ((b[off + 2].toLong() and 0xFFL) shl 8) or
            (b[off + 3].toLong() and 0xFFL)

    private fun readUInt64BE(b: ByteArray, off: Int): Long =
        (readUInt32BE(b, off) shl 32) or readUInt32BE(b, off + 4)

    fun parseSidxByteRange(headerBytes: ByteArray, startMs: Long, endMs: Long): SidxSlice? {
        var sidxTypeIdx = -1
        for (i in 4..(headerBytes.size - 32)) {
            if (headerBytes[i] == 's'.code.toByte() &&
                headerBytes[i + 1] == 'i'.code.toByte() &&
                headerBytes[i + 2] == 'd'.code.toByte() &&
                headerBytes[i + 3] == 'x'.code.toByte()
            ) {
                sidxTypeIdx = i
                break
            }
        }
        if (sidxTypeIdx < 4) return null
        val boxStart = sidxTypeIdx - 4
        val boxSize = readUInt32BE(headerBytes, boxStart)
        val version = headerBytes[sidxTypeIdx + 4].toInt() and 0xFF
        val timescale = readUInt32BE(headerBytes, sidxTypeIdx + 12)
        if (timescale <= 0L) return null

        var t: Long
        val firstOffset: Long
        val refCount: Int
        var cur: Int
        if (version == 0) {
            if (sidxTypeIdx + 28 > headerBytes.size) return null
            t = readUInt32BE(headerBytes, sidxTypeIdx + 16)
            firstOffset = readUInt32BE(headerBytes, sidxTypeIdx + 20)
            refCount = readUInt16BE(headerBytes, sidxTypeIdx + 26)
            cur = sidxTypeIdx + 28
        } else {
            if (sidxTypeIdx + 36 > headerBytes.size) return null
            t = readUInt64BE(headerBytes, sidxTypeIdx + 16)
            firstOffset = readUInt64BE(headerBytes, sidxTypeIdx + 24)
            refCount = readUInt16BE(headerBytes, sidxTypeIdx + 34)
            cur = sidxTypeIdx + 36
        }

        var byteCursor = boxStart.toLong() + boxSize + firstOffset
        var minByte = Long.MAX_VALUE
        var maxByte = -1L
        val winStartMs = (startMs - 1_500L).coerceAtLeast(0L)
        val winEndMs = (endMs + 1_500L).coerceAtLeast(winStartMs + 5_000L)

        for (k in 0 until refCount) {
            if (cur + 12 > headerBytes.size) break
            val w0 = readUInt32BE(headerBytes, cur)
            val refSize = w0 and 0x7FFF_FFFFL
            val dur = readUInt32BE(headerBytes, cur + 4)
            val segStartMs = (t * 1000L) / timescale
            val segEndMs = ((t + dur) * 1000L) / timescale
            if (segEndMs >= winStartMs && segStartMs <= winEndMs) {
                if (byteCursor < minByte) minByte = byteCursor
                val segEndByte = byteCursor + refSize - 1L
                if (segEndByte > maxByte) maxByte = segEndByte
            }
            t += dur
            byteCursor += refSize
            cur += 12
        }
        if (minByte == Long.MAX_VALUE || maxByte < minByte) return null
        return SidxSlice(moovEnd = boxStart, rangeStart = minByte, rangeEnd = maxByte)
    }

    private fun downloadAudioClipToLocalFile(
        http: OkHttpClient,
        audioUrl: String,
        startMs: Long,
        endMs: Long,
        outFile: File
    ): Boolean {
        val hdrReq = Request.Builder()
            .url(audioUrl)
            .header("User-Agent", YouTubeStreamResolver.IOS_USER_AGENT)
            .header("Range", "bytes=0-65535")
            .build()
        val headerBytes = http.newCall(hdrReq).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 206) error("HTTP ${resp.code} при загрузке заголовка аудио")
            resp.body?.bytes() ?: ByteArray(0)
        }
        val slice = parseSidxByteRange(headerBytes, startMs, endMs)
        if (slice != null) {
            val segReq = Request.Builder()
                .url(audioUrl)
                .header("User-Agent", YouTubeStreamResolver.IOS_USER_AGENT)
                .header("Range", "bytes=${slice.rangeStart}-${slice.rangeEnd}")
                .build()
            http.newCall(segReq).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) error("HTTP ${resp.code} при загрузке фрагмента аудио")
                val body = resp.body ?: error("Пустой ответ при загрузке фрагмента")
                FileOutputStream(outFile).use { fos ->
                    fos.write(headerBytes, 0, slice.moovEnd)
                    body.byteStream().use { ins -> ins.copyTo(fos) }
                }
            }
            return true
        }

        // Fallback if stream has no sidx: download stream (up to 28 MB) locally so MediaExtractor reads a local file.
        val fullReq = Request.Builder()
            .url(audioUrl)
            .header("User-Agent", YouTubeStreamResolver.IOS_USER_AGENT)
            .build()
        http.newCall(fullReq).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code} при загрузке аудиопотока")
            val body = resp.body ?: error("Пустой ответ аудиопотока")
            FileOutputStream(outFile).use { fos ->
                val buf = ByteArray(16 * 1024)
                var total = 0L
                val maxBytes = 28L * 1024L * 1024L
                body.byteStream().use { ins ->
                    while (total < maxBytes) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        fos.write(buf, 0, n)
                        total += n
                    }
                }
            }
        }
        return false
    }

    private fun extractM4aSliceFromLocalFile(
        localSrc: File,
        isSidxClip: Boolean,
        startMs: Long,
        endMs: Long,
        outFile: File
    ) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(localSrc.absolutePath)
            var trackIdx = -1
            var trackFmt: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIdx = i
                    trackFmt = fmt
                    break
                }
            }
            require(trackIdx >= 0 && trackFmt != null) { "Аудиотрек в файле не найден." }
            extractor.selectTrack(trackIdx)

            val startUs = (startMs * 1000L).coerceAtLeast(0L)
            val endUs = (endMs * 1000L).coerceAtLeast(startUs + 2_000_000L)
            if (!isSidxClip) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            if (outFile.exists()) outFile.delete()
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val dstTrack = muxer.addTrack(trackFmt)
            muxer.start()

            val maxInput = runCatching { trackFmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrNull() ?: 65_536
            val buf = ByteBuffer.allocate(maxOf(maxInput, 65_536))
            val info = MediaCodec.BufferInfo()
            var basePtsUs = -1L
            val clipSpanUs = ((endMs - startMs) * 1000L + 5_000_000L).coerceAtLeast(10_000_000L)

            while (true) {
                val sampleSize = extractor.readSampleData(buf, 0)
                if (sampleSize < 0) break
                val sampleTimeUs = extractor.sampleTime
                if (!isSidxClip) {
                    if (sampleTimeUs > endUs) break
                    if (sampleTimeUs < startUs - 500_000L) {
                        extractor.advance()
                        continue
                    }
                }
                if (basePtsUs < 0L) basePtsUs = sampleTimeUs
                val relPts = (sampleTimeUs - basePtsUs).coerceAtLeast(0L)
                if (isSidxClip && relPts > clipSpanUs) break
                info.offset = 0
                info.size = sampleSize
                info.presentationTimeUs = relPts
                info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else 0
                muxer.writeSampleData(dstTrack, buf, info)
                extractor.advance()
            }
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun decodeAudioFileTo16kMonoWav(srcFile: File, wavOut: File): Boolean {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(srcFile.absolutePath)
            var trackIdx = -1
            var fmt: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIdx = i
                    fmt = f
                    break
                }
            }
            if (trackIdx < 0 || fmt == null) return false
            extractor.selectTrack(trackIdx)
            val mime = fmt.getString(MediaFormat.KEY_MIME) ?: return false
            var inRate = runCatching { fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(44100)
            var inChannels = runCatching { fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(2)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            val pcmOut = ByteArrayOutputStream(256 * 1024)
            var sawEos = false
            var outputDone = false
            val targetRate = 16000
            var phase = 0.0

            while (!outputDone) {
                if (!sawEos) {
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val sz = extractor.readSampleData(inBuf, 0)
                            if (sz < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawEos = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sz, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = codec.outputFormat
                    inRate = runCatching { of.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(inRate)
                    inChannels = runCatching { of.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(inChannels)
                } else if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        outBuf.order(ByteOrder.LITTLE_ENDIAN)
                        val shortCount = info.size / 2
                        val ch = inChannels.coerceAtLeast(1)
                        val frameCount = shortCount / ch
                        val step = inRate.toDouble() / targetRate.toDouble()
                        var fIdx = 0
                        while (fIdx < frameCount) {
                            var sum = 0
                            for (c in 0 until ch) {
                                sum += outBuf.getShort((fIdx * ch + c) * 2).toInt()
                            }
                            val mono = (sum / ch).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                            if (phase < 1.0) {
                                pcmOut.write(mono and 0xFF)
                                pcmOut.write((mono ushr 8) and 0xFF)
                                phase += step
                            }
                            val adv = phase.toInt()
                            if (adv >= 1) {
                                phase -= adv
                                fIdx += adv
                            } else {
                                fIdx++
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                }
            }

            val pcmBytes = pcmOut.toByteArray()
            if (pcmBytes.size < 3200) return false
            writeWavHeaderAndData(wavOut, pcmBytes, targetRate, 1, 16)
            return true
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun writeWavHeaderAndData(outFile: File, pcm: ByteArray, sampleRate: Int, channels: Int, bits: Int) {
        val byteRate = sampleRate * channels * bits / 8
        val blockAlign = (channels * bits / 8).toShort()
        val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + pcm.size)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(bits.toShort())
            put("data".toByteArray())
            putInt(pcm.size)
        }.array()
        FileOutputStream(outFile).use { fos ->
            fos.write(hdr)
            fos.write(pcm)
        }
    }

    private fun callWhisperTranscriptions(
        http: OkHttpClient,
        baseUrl: String,
        apiKey: String,
        model: String,
        audioFile: File,
        gap: TimeGap,
        langHint: String
    ): List<SubtitleCueMatcher.CueSegment> {
        val endpoint = "$baseUrl/audio/transcriptions"
        val mediaType = if (audioFile.name.endsWith(".wav")) "audio/wav".toMediaType() else "audio/mp4".toMediaType()
        val bodyBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", audioFile.name, audioFile.asRequestBody(mediaType))
            .addFormDataPart("model", model)
            .addFormDataPart("response_format", "verbose_json")
            .addFormDataPart("timestamp_granularities[]", "segment")
        val cleanLang = langHint.trim().lowercase().substringBefore('-')
        if (cleanLang.length in 2..3 && cleanLang != "auto") {
            bodyBuilder.addFormDataPart("language", cleanLang)
        }
        val req = Request.Builder()
            .url(endpoint)
            .post(bodyBuilder.build())
            .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
            .build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error("STT HTTP ${resp.code}: ${raw.take(220)}")
            }
            return parseWhisperVerboseJson(raw, gap.startMs, gap.endMs)
        }
    }

    private fun callOpenRouterAudioStt(
        http: OkHttpClient,
        baseUrl: String,
        apiKey: String,
        model: String,
        audioFile: File,
        format: String,
        gap: TimeGap,
        langHint: String
    ): List<SubtitleCueMatcher.CueSegment> {
        val b64 = Base64.encodeToString(audioFile.readBytes(), Base64.NO_WRAP)
        val prompt = buildString {
            appendLine("Сделай точную дословную расшифровку (транскрибацию) речи из этого аудиофрагмента.")
            appendLine("Верни строки строго в формате `[MM:SS] точный текст фразы` (где `00:00` — начало фрагмента), без комментариев от себя.")
            if (langHint.isNotBlank()) appendLine("Предпочтительный язык/перевод: $langHint.")
            append("Если в аудио только музыка/тишина, верни `[тишина]`.")
        }
        val contentArr = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(
                JSONObject()
                    .put("type", "input_audio")
                    .put("input_audio", JSONObject().put("data", b64).put("format", format))
            )
        val reqBody = JSONObject()
            .put("model", model)
            .put("temperature", 0.0)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", contentArr)))
        val req = Request.Builder()
            .url("$baseUrl/chat/completions")
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer $apiKey")
            .header("HTTP-Referer", "https://github.com/LeonidYasin/tubepilot-tv")
            .header("X-Title", "TubePilot TV")
            .post(reqBody.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                error("OpenRouter Audio HTTP ${resp.code}: ${raw.take(220)}")
            }
            val parsed = JSONObject(raw)
            val txt = parsed.optJSONArray("choices")?.optJSONObject(0)
                ?.optJSONObject("message")?.optString("content").orEmpty()
            return parseTimestampedSttReply(txt, gap.startMs, gap.durationMs)
        }
    }
}
