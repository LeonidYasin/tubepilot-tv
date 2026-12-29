package com.tubepilot.tv

/**
 * Normalizes and matches timed YouTube subtitle cues cleanly against live playback timestamps
 * for automatic Russian Text-To-Speech dubbing.
 */
object SubtitleCueMatcher {
    private val HTML_TAG_RE = Regex("<[^>]+>")
    private val NOISE_TAG_RE = Regex("\\[(?:музыка|аплодисменты|смех|music|applause|laughter)[^\\]]*\\]", RegexOption.IGNORE_CASE)
    private val WHITESPACE_RE = Regex("\\s+")

    private val NO_BREAK_TRAILING_WORDS = setOf(
        "в", "во", "на", "и", "а", "но", "или", "с", "со", "к", "ко", "по", "о", "об", "от",
        "до", "из", "у", "за", "над", "под", "при", "про", "без", "для", "не", "ни", "ли", "бы",
        "что", "как", "где", "когда", "если", "чтобы", "the", "a", "an", "in", "on", "to", "of", "and"
    )
    private val SENTENCE_BOUNDARY_RE = Regex("(?<=[.!?])\\s+(?=[A-ZА-ЯЁ0-9\"«(])")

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

    private fun splitBySentenceBoundaries(cue: CueSegment): List<CueSegment> {
        val parts = cue.text.split(SENTENCE_BOUNDARY_RE).map { it.trim() }.filter { it.isNotBlank() }
        if (parts.size <= 1) return listOf(cue)
        val totalChars = parts.sumOf { it.length }.coerceAtLeast(1)
        val totalDur = (cue.endMs - cue.startMs).coerceAtLeast(parts.size * 600L)
        var cursorMs = cue.startMs
        return parts.mapIndexed { idx, part ->
            val sliceDur = if (idx == parts.lastIndex) {
                (cue.endMs - cursorMs).coerceAtLeast(600L)
            } else {
                ((totalDur * part.length) / totalChars).coerceAtLeast(600L)
            }
            val start = cursorMs
            val end = if (idx == parts.lastIndex) maxOf(start + 600L, cue.endMs) else (start + sliceDur)
            cursorMs = end
            CueSegment(start, end, part)
        }
    }

    /**
     * Merges tiny fragmented YouTube auto-captions into whole natural sentences bounded
     * by sentence punctuation, keeping sentences intact without breaking early mid-thought.
     */
    fun mergeSegments(rawCues: List<CueSegment>, alreadyCleaned: Boolean = false): List<CueSegment> {
        if (rawCues.isEmpty()) return emptyList()
        val sorted = rawCues
            .mapNotNull { cue ->
                val txt = if (alreadyCleaned) cue.text.trim() else cleanCueText(cue.text)
                if (txt.isBlank()) null else CueSegment(cue.startMs.coerceAtLeast(0L), cue.endMs.coerceAtLeast(cue.startMs + 600L), txt)
            }
            .flatMap { splitBySentenceBoundaries(it) }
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
            val shouldJoin = !endsSentence && gapMs <= 950L && combinedLen <= 128 && curDur < 6500L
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

    /**
     * Formats cues specifically for crisp TV screen reading:
     * - keeps whole logical sentences together up to [maxBlockChars]
     * - splits extra-long run-on segments cleanly on clauses/commas without dangling prepositions
     * - wraps multi-word phrases into 2 balanced static lines and holds slightly longer in pauses
     */
    fun buildDisplayCues(cues: List<CueSegment>, maxBlockChars: Int = 112): List<CueSegment> {
        if (cues.isEmpty()) return emptyList()
        val normalized = mergeSegments(cues, alreadyCleaned = false)
        val expanded = mutableListOf<CueSegment>()
        for (cue in normalized) {
            if (cue.text.length <= maxBlockChars) {
                expanded += cue
            } else {
                expanded += splitLongClauseBalanced(cue, maxBlockChars)
            }
        }
        val result = ArrayList<CueSegment>(expanded.size)
        for (i in expanded.indices) {
            val cue = expanded[i]
            val wrapped = wrapBalancedTwoLines(cue.text, maxLineChars = (maxBlockChars / 2).coerceAtLeast(44))
            val minHoldEnd = cue.startMs + 1900L
            val nextStart = expanded.getOrNull(i + 1)?.startMs
            val targetEnd = maxOf(cue.endMs, minHoldEnd)
            val finalEnd = if (nextStart != null) minOf(targetEnd, maxOf(cue.endMs, nextStart - 40L)) else targetEnd
            result += CueSegment(cue.startMs, maxOf(cue.startMs + 600L, finalEnd), wrapped)
        }
        return result
    }

    private fun splitLongClauseBalanced(cue: CueSegment, maxBlockChars: Int): List<CueSegment> {
        val text = cue.text.trim()
        if (text.length <= maxBlockChars) return listOf(cue)
        val words = text.split(WHITESPACE_RE).filter { it.isNotBlank() }
        if (words.size <= 3) return listOf(cue)
        val splitWordIdx = pickBalancedSplitWordIndex(words)
        if (splitWordIdx <= 0 || splitWordIdx >= words.size) return listOf(cue)
        val firstPart = words.subList(0, splitWordIdx).joinToString(" ")
        val secondPart = words.subList(splitWordIdx, words.size).joinToString(" ")
        val totalLen = (firstPart.length + secondPart.length).coerceAtLeast(1)
        val dur = (cue.endMs - cue.startMs).coerceAtLeast(1200L)
        val midMs = cue.startMs + (dur * firstPart.length) / totalLen
        val out = mutableListOf<CueSegment>()
        out += splitLongClauseBalanced(CueSegment(cue.startMs, maxOf(cue.startMs + 600L, midMs), firstPart), maxBlockChars)
        out += splitLongClauseBalanced(CueSegment(midMs, maxOf(midMs + 600L, cue.endMs), secondPart), maxBlockChars)
        return out
    }

    private fun pickBalancedSplitWordIndex(words: List<String>): Int {
        val totalChars = words.sumOf { it.length + 1 }
        val midChars = totalChars / 2
        var acc = 0
        var bestIdx = words.size / 2
        var bestScore = Int.MAX_VALUE
        for (i in 1 until words.size) {
            acc += words[i - 1].length + 1
            val ratio = acc.toFloat() / totalChars.toFloat()
            if (ratio < 0.28f || ratio > 0.74f) continue
            var penalty = kotlin.math.abs(acc - midChars)
            val prevWord = words[i - 1]
            val prevClean = prevWord.lowercase().trimEnd(',', '.', '!', '?', ';', ':', '—', '-')
            if (prevWord.endsWith(",") || prevWord.endsWith(";") || prevWord.endsWith("—") || prevWord.endsWith(":")) {
                penalty -= 26
            }
            if (prevClean in NO_BREAK_TRAILING_WORDS) {
                penalty += 45
            }
            if (penalty < bestScore) {
                bestScore = penalty
                bestIdx = i
            }
        }
        return bestIdx.coerceIn(1, words.lastIndex)
    }

    fun wrapBalancedTwoLines(text: String, maxLineChars: Int = 54): String {
        val clean = text.replace('\n', ' ').replace(WHITESPACE_RE, " ").trim()
        if (clean.length <= maxLineChars) return clean
        val words = clean.split(' ').filter { it.isNotBlank() }
        if (words.size < 3) return clean
        val splitIdx = pickBalancedSplitWordIndex(words)
        val l1 = words.subList(0, splitIdx).joinToString(" ")
        val l2 = words.subList(splitIdx, words.size).joinToString(" ")
        return if (l1.isBlank() || l2.isBlank()) clean else "$l1\n$l2"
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
        // Hold each complete sentence slightly longer in natural speech pauses so readers finish it comfortably
        if (pos > cue.endMs + 2600L) return -1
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
