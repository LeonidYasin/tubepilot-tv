package com.tubepilot.tv

/**
 * Normalizes and matches timed YouTube subtitle cues cleanly against live playback timestamps
 * for automatic Russian Text-To-Speech dubbing.
 */
object SubtitleCueMatcher {
    private val HTML_TAG_RE = Regex("<[^>]+>")
    private val NOISE_TAG_RE = Regex("\\[(?:музыка|аплодисменты|смех|music|applause|laughter)[^\\]]*\\]", RegexOption.IGNORE_CASE)
    private val WHITESPACE_RE = Regex("\\s+")

    data class CueSegment(
        val startMs: Long,
        val endMs: Long,
        val text: String
    )

    fun cleanCueText(raw: String): String {
        return raw
            .replace(HTML_TAG_RE, " ")
            .replace(NOISE_TAG_RE, " ")
            .replace(">>", " ")
            .replace(WHITESPACE_RE, " ")
            .trim()
    }

    /**
     * Merges tiny fragmented YouTube auto-captions (often 1–3 words each) into smooth,
     * natural Russian spoken phrases bounded by sentence punctuation or ~120 chars.
     */
    fun mergeSegments(rawCues: List<CueSegment>, alreadyCleaned: Boolean = false): List<CueSegment> {
        if (rawCues.isEmpty()) return emptyList()
        val sorted = rawCues
            .mapNotNull { cue ->
                val txt = if (alreadyCleaned) cue.text.trim() else cleanCueText(cue.text)
                if (txt.isBlank()) null else CueSegment(cue.startMs.coerceAtLeast(0L), cue.endMs.coerceAtLeast(cue.startMs + 600L), txt)
            }
            .sortedBy { it.startMs }
        if (sorted.isEmpty()) return emptyList()

        val merged = mutableListOf<CueSegment>()
        var cur = sorted.first()
        for (i in 1 until sorted.size) {
            val next = sorted[i]
            val gapMs = next.startMs - cur.endMs
            val endsSentence = cur.text.endsWith(".") || cur.text.endsWith("!") || cur.text.endsWith("?")
            val combinedLen = cur.text.length + 1 + next.text.length
            val curDur = cur.endMs - cur.startMs
            val shouldJoin = !endsSentence && gapMs <= 750L && combinedLen <= 95 && curDur < 3800L
            cur = if (shouldJoin) {
                CueSegment(
                    startMs = cur.startMs,
                    endMs = maxOf(cur.endMs, next.endMs),
                    text = "${cur.text} ${next.text}".trim()
                )
            } else {
                merged += cur
                next
            }
        }
        merged += cur
        return merged
    }

    data class CueDispatchPlan(
        val flushFirst: Boolean,
        val cueIndicesToSpeak: List<Int>,
        val newLastIdx: Int
    )

    /**
     * Plans lossless sequential TTS enqueueing so faster foreign speech is accelerated
     * rather than cut off mid-sentence via QUEUE_FLUSH. Flushes only on seek/jump/runaway.
     */
    fun planSequentialDispatch(
        cues: List<CueSegment>,
        lastSpokenIdx: Int,
        positionMs: Long,
        lastPollPosMs: Long,
        pendingQueueSize: Int
    ): CueDispatchPlan {
        val idx = findActiveCueIndex(cues, positionMs)
        if (idx < 0) return CueDispatchPlan(flushFirst = false, cueIndicesToSpeak = emptyList(), newLastIdx = lastSpokenIdx)

        val jumped = lastPollPosMs >= 0L && kotlin.math.abs(positionMs - lastPollPosMs) > 3500L
        val steppedBack = idx < lastSpokenIdx
        val runawayQueue = pendingQueueSize >= 10
        if (jumped || steppedBack || runawayQueue) {
            return CueDispatchPlan(
                flushFirst = true,
                cueIndicesToSpeak = listOf(idx),
                newLastIdx = idx
            )
        }
        if (idx == lastSpokenIdx) {
            return CueDispatchPlan(flushFirst = false, cueIndicesToSpeak = emptyList(), newLastIdx = lastSpokenIdx)
        }
        val indices = if (lastSpokenIdx < 0) {
            listOf(idx)
        } else {
            val startIdx = maxOf(lastSpokenIdx + 1, idx - 5)
            (startIdx..idx).toList()
        }
        return CueDispatchPlan(
            flushFirst = false,
            cueIndicesToSpeak = indices,
            newLastIdx = idx
        )
    }

    fun computeCatchUpSpeechRate(
        baseSpeedPercent: Int,
        playbackRate: Float,
        pendingQueueSize: Int,
        cueTextLen: Int,
        cueDurationMs: Long
    ): Float {
        val base = (baseSpeedPercent / 100f) * playbackRate.coerceIn(0.5f, 2.5f)
        val catchUp = when {
            pendingQueueSize >= 3 -> 1.52f
            pendingQueueSize == 2 -> 1.34f
            pendingQueueSize == 1 -> 1.18f
            cueTextLen > 65 && cueDurationMs < 2800L -> 1.10f
            else -> 1.0f
        }
        return (base * catchUp).coerceIn(0.75f, 2.25f)
    }

    fun shouldEnqueueDomFallback(prevText: String, curText: String, pendingQueueSize: Int): Boolean {
        val cur = cleanCueText(curText)
        if (cur.length < 3) return false
        val prev = cleanCueText(prevText)
        if (cur == prev) return false
        if (pendingQueueSize == 0) return true
        if (prev.isNotEmpty() && cur.startsWith(prev) && (cur.length - prev.length) < 28) {
            return false
        }
        return pendingQueueSize < 4
    }

    fun findActiveCueIndex(cues: List<CueSegment>, positionMs: Long): Int {
        if (cues.isEmpty()) return -1
        val pos = (positionMs + 220L).coerceAtLeast(0L)
        var lo = 0
        var hi = cues.lastIndex
        var candidate = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].startMs <= pos) {
                candidate = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (candidate < 0) return -1
        val cue = cues[candidate]
        // Do not trigger stale past cues if playback jumped past end + grace
        if (pos > cue.endMs + 2000L) return -1
        return candidate
    }

    enum class VoiceGender { MALE, FEMALE, UNKNOWN }

    /**
     * Classifies common Android / Google TTS voice identifiers (e.g. ru-ru-x-rud/ruf male,
     * ru-ru-x-dfc/ruc/rue female) so the UI can surface clear male/female voice options.
     */
    fun classifyVoiceGender(voiceName: String, features: Set<String> = emptySet()): VoiceGender {
        val featStr = features.joinToString(" ").lowercase()
        if (featStr.contains("female")) return VoiceGender.FEMALE
        if (featStr.contains("male")) return VoiceGender.MALE

        val low = voiceName.lowercase()
        val maleTokens = listOf("-rud-", "-ruf-", "-iom-", "-iol-", "-iob-", "-tpd-", "-tpf-", "male", "baritone", "bajan", "yuriy", "pavel", "aleksandr")
        if (maleTokens.any { low.contains(it) }) return VoiceGender.MALE

        val femaleTokens = listOf("-dfc-", "-ruc-", "-rue-", "-tpc-", "-iog-", "-iof-", "female", "woman", "elena", "anna", "irina", "tatiana")
        if (femaleTokens.any { low.contains(it) }) return VoiceGender.FEMALE

        return VoiceGender.UNKNOWN
    }
}
