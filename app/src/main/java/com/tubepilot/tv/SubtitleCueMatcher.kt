package com.tubepilot.tv

/**
 * Normalizes and matches timed YouTube subtitle cues cleanly against live playback timestamps
 * for automatic Russian Text-To-Speech dubbing.
 */
object SubtitleCueMatcher {
    data class CueSegment(
        val startMs: Long,
        val endMs: Long,
        val text: String
    )

    fun cleanCueText(raw: String): String {
        return raw
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\[(?:музыка|аплодисменты|смех|music|applause|laughter)[^\\]]*\\]", RegexOption.IGNORE_CASE), " ")
            .replace(">>", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Merges tiny fragmented YouTube auto-captions (often 1–3 words each) into smooth,
     * natural Russian spoken phrases bounded by sentence punctuation or ~120 chars.
     */
    fun mergeSegments(rawCues: List<CueSegment>): List<CueSegment> {
        if (rawCues.isEmpty()) return emptyList()
        val sorted = rawCues
            .mapNotNull { cue ->
                val txt = cleanCueText(cue.text)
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
            val shouldJoin = !endsSentence && gapMs <= 900L && combinedLen <= 125 && curDur < 5500L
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
}
