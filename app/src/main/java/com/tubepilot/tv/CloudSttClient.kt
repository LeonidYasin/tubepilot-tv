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
        val m4aFile = File(cacheDir, "stt_${videoId}_${gap.startMs / 1000L}.m4a")
        val wavFile = File(cacheDir, "stt_${videoId}_${gap.startMs / 1000L}.wav")
        try {
            val cleanBase = sttBaseUrl.trim().trimEnd('/')
            require(cleanBase.startsWith("http://") || cleanBase.startsWith("https://")) {
                "Укажите корректный STT Base URL в Настройках."
            }
            val cleanKey = AppPrefs.normalizeBearerToken(sttApiKey)
            val isLocal = DirectApiClient.isLocalOrPrivateUrl(cleanBase)
            if (!isLocal) {
                require(cleanKey.isNotBlank()) {
                    "Не задан API-ключ облачного STT (Groq Whisper, OpenAI или OpenRouter)."
                }
            }
            val isOpenRouter = cleanBase.contains("openrouter.ai", ignoreCase = true)

            onStatus("🎵 Получаю аудиопоток (${formatTimeMs(gap.startMs)}–${formatTimeMs(gap.endMs)})...")
            val resolved = YouTubeStreamResolver.fetchFromInnertube(http, videoId).getOrElse {
                error("Не удалось получить аудиопоток YouTube для $videoId: ${it.message}")
            }
            val audioUrl = resolved.audio?.url?.takeIf { it.startsWith("http") }
                ?: resolved.progressiveUrl?.takeIf { it.startsWith("http") }
                ?: error("Прямая аудиодорожка (m4a) недоступна.")

            onStatus("✂ Извлекаю фрагмент речи ${formatTimeMs(gap.startMs)}–${formatTimeMs(gap.endMs)}...")
            extractM4aSlice(audioUrl, gap.startMs, gap.endMs, m4aFile)
            require(m4aFile.exists() && m4aFile.length() > 512L) {
                "Фрагмент аудио получился пустым."
            }

            val uploadFile: File
            val audioExt: String
            if (isOpenRouter) {
                onStatus("🔄 Декодирую аудио в WAV (16 кГц) для облачного STT...")
                val decoded = runCatching { decodeAudioFileTo16kMonoWav(m4aFile, wavFile) }.getOrDefault(false)
                if (decoded && wavFile.exists() && wavFile.length() > 1024L) {
                    uploadFile = wavFile
                    audioExt = "wav"
                } else {
                    uploadFile = m4aFile
                    audioExt = "mp3"
                }
            } else {
                uploadFile = m4aFile
                audioExt = "m4a"
            }

            val sttHttp = http.newBuilder()
                .connectTimeout(25, TimeUnit.SECONDS)
                .readTimeout(90, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .build()

            val sizeKb = uploadFile.length() / 1024L
            val effModel = sttModel.trim().ifBlank {
                when {
                    isOpenRouter -> "google/gemini-2.5-flash"
                    cleanBase.contains("groq.com", ignoreCase = true) -> "whisper-large-v3-turbo"
                    else -> "whisper-1"
                }
            }
            onStatus("☁ Распознаю речь ($effModel, ${sizeKb} КБ)...")

            val cues = if (isOpenRouter) {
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
            Result.success(cues)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { m4aFile.delete() }
            runCatching { wavFile.delete() }
        }
    }

    private fun extractM4aSlice(audioUrl: String, startMs: Long, endMs: Long, outFile: File) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            val headers = mapOf("User-Agent" to YouTubeStreamResolver.IOS_USER_AGENT)
            extractor.setDataSource(audioUrl, headers)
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
            require(trackIdx >= 0 && trackFmt != null) { "Аудиотрек в потоке не найден." }
            extractor.selectTrack(trackIdx)

            val startUs = (startMs * 1000L).coerceAtLeast(0L)
            val endUs = (endMs * 1000L).coerceAtLeast(startUs + 2_000_000L)
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            if (outFile.exists()) outFile.delete()
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val dstTrack = muxer.addTrack(trackFmt)
            muxer.start()

            val maxInput = runCatching { trackFmt.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrNull() ?: 65_536
            val buf = ByteBuffer.allocate(maxOf(maxInput, 65_536))
            val info = MediaCodec.BufferInfo()
            var basePtsUs = -1L

            while (true) {
                val sampleSize = extractor.readSampleData(buf, 0)
                if (sampleSize < 0) break
                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs > endUs) break
                if (sampleTimeUs >= startUs - 500_000L) {
                    if (basePtsUs < 0L) basePtsUs = sampleTimeUs
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = (sampleTimeUs - basePtsUs).coerceAtLeast(0L)
                    info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else 0
                    muxer.writeSampleData(dstTrack, buf, info)
                }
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
