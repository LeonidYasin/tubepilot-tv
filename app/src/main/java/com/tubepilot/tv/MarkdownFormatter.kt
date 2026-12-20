package com.tubepilot.tv

import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.View

/**
 * Converts AI Markdown responses into clean styled Android Spannables with clickable
 * `[MM:SS]` / `[HH:MM:SS]` timestamps that seek the live YouTube video directly.
 */
object MarkdownFormatter {

    data class TimestampChapter(
        val seconds: Int,
        val timestamp: String,
        val label: String
    )

    private val TIMESTAMP_REGEX = Regex("\\b(?:(\\d{1,2}):)?([0-5]?\\d):([0-5]\\d)\\b")

    fun formatSeconds(totalSeconds: Int): String {
        val safe = totalSeconds.coerceAtLeast(0)
        val h = safe / 3600
        val m = (safe % 3600) / 60
        val s = safe % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    fun extractChapters(rawText: String, maxItems: Int = 20): List<TimestampChapter> {
        val cleaned = rawText
            .replace(Regex("(?is)<think>.*?</think>"), "")
            .replace("\r\n", "\n")
        val seenSec = HashSet<Int>()
        val result = mutableListOf<TimestampChapter>()
        for (rawLine in cleaned.split('\n')) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val m = TIMESTAMP_REGEX.find(line) ?: continue
            val sec = parseTimestampSeconds(m.value) ?: continue
            if (!seenSec.add(sec)) continue

            val withoutTs = line
                .removeRange(m.range)
                .replace(Regex("[\\[\\]()*#`•>|]"), " ")
                .replace(Regex("^[-–—:\\s]+"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
            val label = when {
                withoutTs.length > 34 -> withoutTs.substring(0, 33).trimEnd() + "…"
                withoutTs.isNotEmpty() -> withoutTs
                else -> "Момент ${formatSeconds(sec)}"
            }
            result.add(TimestampChapter(sec, formatSeconds(sec), label))
            if (result.size >= maxItems) break
        }
        return result
    }

    fun parseTimestampSeconds(token: String): Int? {
        val m = TIMESTAMP_REGEX.matchEntire(token.trim()) ?: return null
        val h = m.groupValues[1].toIntOrNull() ?: 0
        val min = m.groupValues[2].toIntOrNull() ?: return null
        val sec = m.groupValues[3].toIntOrNull() ?: return null
        return h * 3600 + min * 60 + sec
    }

    fun format(
        rawMarkdown: String,
        onTimestampClick: ((Int) -> Unit)? = null
    ): CharSequence {
        val cleaned = rawMarkdown
            .replace(Regex("(?is)<think>.*?</think>"), "")
            .replace("\r\n", "\n")
            .trim()
        if (cleaned.isEmpty()) return ""

        val sb = SpannableStringBuilder()
        val lines = cleaned.split('\n')
        var inCodeBlock = false

        lines.forEachIndexed { idx, rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("```")) {
                inCodeBlock = !inCodeBlock
                return@forEachIndexed
            }

            if (idx > 0 && sb.isNotEmpty() && sb[sb.length - 1] != '\n') {
                sb.append('\n')
            }

            if (inCodeBlock) {
                val start = sb.length
                sb.append(rawLine)
                sb.setSpan(TypefaceSpan("monospace"), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(BackgroundColorSpan(Color.parseColor("#1E293B")), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                return@forEachIndexed
            }

            if (trimmed == "---" || trimmed == "***") {
                val start = sb.length
                sb.append("────────────────────────")
                sb.setSpan(ForegroundColorSpan(Color.parseColor("#334155")), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                return@forEachIndexed
            }

            val headingMatch = Regex("^(#{1,4})\\s+(.+)$").matchEntire(trimmed)
            if (headingMatch != null) {
                val level = headingMatch.groupValues[1].length
                val text = headingMatch.groupValues[2]
                val start = sb.length
                appendInline(sb, text, onTimestampClick)
                val size = when (level) {
                    1 -> 1.12f
                    2 -> 1.07f
                    else -> 1.03f
                }
                val color = if (level <= 2) Color.parseColor("#FACC15") else Color.parseColor("#60A5FA")
                sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(RelativeSizeSpan(size), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(ForegroundColorSpan(color), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                return@forEachIndexed
            }

            val bulletMatch = Regex("^[-*]\\s+(.+)$").matchEntire(trimmed)
            if (bulletMatch != null) {
                val dotStart = sb.length
                sb.append("• ")
                sb.setSpan(ForegroundColorSpan(Color.parseColor("#60A5FA")), dotStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                appendInline(sb, bulletMatch.groupValues[1], onTimestampClick)
                return@forEachIndexed
            }

            if (trimmed.startsWith("> ")) {
                val quoteStart = sb.length
                sb.append("┃ ")
                sb.setSpan(ForegroundColorSpan(Color.parseColor("#3B82F6")), quoteStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                appendInline(sb, trimmed.removePrefix("> ").trim(), onTimestampClick)
                return@forEachIndexed
            }

            appendInline(sb, rawLine, onTimestampClick)
        }
        return sb
    }

    private fun appendInline(
        sb: SpannableStringBuilder,
        text: String,
        onTimestampClick: ((Int) -> Unit)?
    ) {
        val tokenRe = Regex("(\\*\\*[^*]+\\*\\*|`[^`]+`|\\[([^\\]]+)\\]\\([^)]+\\)|\\b(?:\\d{1,2}:)?[0-5]?\\d:[0-5]\\d\\b)")
        var cursor = 0
        for (m in tokenRe.findAll(text)) {
            if (m.range.first > cursor) {
                sb.append(text.substring(cursor, m.range.first))
            }
            val tok = m.value
            val start = sb.length
            when {
                tok.startsWith("**") && tok.endsWith("**") && tok.length > 4 -> {
                    val inner = tok.substring(2, tok.length - 2)
                    appendInline(sb, inner, onTimestampClick)
                    sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(Color.WHITE), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                tok.startsWith("`") && tok.endsWith("`") && tok.length > 2 -> {
                    sb.append(tok.substring(1, tok.length - 1))
                    sb.setSpan(TypefaceSpan("monospace"), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(BackgroundColorSpan(Color.parseColor("#1E293B")), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                tok.startsWith("[") -> {
                    sb.append(m.groupValues[2].ifBlank { tok })
                    sb.setSpan(ForegroundColorSpan(Color.parseColor("#60A5FA")), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                else -> {
                    val sec = parseTimestampSeconds(tok)
                    sb.append(tok)
                    if (sec != null && onTimestampClick != null) {
                        sb.setSpan(object : ClickableSpan() {
                            override fun onClick(widget: View) {
                                onTimestampClick(sec)
                            }

                            override fun updateDrawState(ds: TextPaint) {
                                ds.color = Color.parseColor("#38BDF8")
                                ds.isUnderlineText = true
                            }
                        }, start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
            }
            cursor = m.range.last + 1
        }
        if (cursor < text.length) {
            sb.append(text.substring(cursor))
        }
    }
}
