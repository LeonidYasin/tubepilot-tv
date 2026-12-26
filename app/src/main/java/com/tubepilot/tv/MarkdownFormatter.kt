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
import android.text.style.URLSpan
import android.view.View

/**
 * Lightweight zero-dependency Markdown formatter for TubePilot TV reader panels.
 * Highlights headings, numbered & nested lists, blockquotes, Markdown tables,
 * bold/italic text, code snippets, hyperlinks, and clickable `[MM:SS]` timestamps.
 */
object MarkdownFormatter {

    data class ChapterItem(
        val timestamp: String,
        val seconds: Int,
        val label: String
    )

    private val timestampBracketOrPlainRe = Regex("(?:\\[)?\\b((?:\\d{1,2}:)?[0-5]?\\d:[0-5]\\d)\\b(?:\\])?")
    private val completeThinkRe = Regex("<think>[\\s\\S]*?</think>\\s*", RegexOption.IGNORE_CASE)
    private val openThinkTailRe = Regex("<think>[\\s\\S]*$", RegexOption.IGNORE_CASE)
    private val tableRowRe = Regex("^\\|.*\\|\\s*$")
    private val tableSepRe = Regex("^\\|\\s*:?-{2,}:?(?:\\s*\\|\\s*:?-{2,}:?)*\\s*\\|\\s*$")
    private val dividerRe = Regex("^[-*_]{3,}$")
    private val numberedItemRe = Regex("^(\\s*)(\\d+\\.)\\s+(.+)$")
    private val bulletItemRe = Regex("^(\\s*)[-*•]\\s+(.+)$")

    fun cleanAiDisplayText(raw: String): String {
        var text = raw.replace("\r\n", "\n")
        text = completeThinkRe.replace(text, "")
        if (openThinkTailRe.containsMatchIn(text)) {
            text = openThinkTailRe.replace(text, "\n💭 Модель формирует ответ...")
        }
        return text.trim()
    }

    /**
     * Converts a Markdown pipe table block (header + separator + data rows)
     * into readable structured plain lines for TV/mobile screens.
     */
    fun simplifyTableLines(tableLines: List<String>): Pair<List<String>, List<List<String>>> {
        if (tableLines.isEmpty()) return emptyList<String>() to emptyList()
        fun parseCells(line: String): List<String> = line.trim()
            .removePrefix("|")
            .removeSuffix("|")
            .split("|")
            .map { it.trim() }

        val nonSep = tableLines.filterNot { tableSepRe.matches(it.trim()) }
        if (nonSep.isEmpty()) return emptyList<String>() to emptyList()
        val headers = parseCells(nonSep.first())
        val rows = nonSep.drop(1).map { parseCells(it) }
        return headers to rows
    }

    fun extractChapters(markdown: String, maxItems: Int = 24): List<ChapterItem> {
        val seenSec = HashSet<Int>()
        val result = ArrayList<ChapterItem>()
        cleanAiDisplayText(markdown).lines().forEach { line ->
            val m = timestampBracketOrPlainRe.find(line) ?: return@forEach
            val ts = m.groupValues[1]
            val sec = parseTimestampSeconds(ts) ?: return@forEach
            if (!seenSec.add(sec)) return@forEach
            var desc = line
                .replace(m.value, "")
                .replace(Regex("^\\s*[-*•#>0-9.)]+\\s*"), "")
                .replace("**", "")
                .replace("__", "")
                .replace("`", "")
                .trim(' ', '-', '—', ':', '|', '•')
            if (desc.isBlank()) desc = "Фрагмент $ts"
            if (desc.length > 34) desc = desc.take(33).trimEnd() + "…"
            result += ChapterItem(timestamp = ts, seconds = sec, label = desc)
            if (result.size >= maxItems) return result
        }
        return result
    }

    fun parseTimestampSeconds(ts: String): Int? {
        val parts = ts.trim().split(":")
        return when (parts.size) {
            2 -> {
                val m = parts[0].toIntOrNull() ?: return null
                val s = parts[1].toIntOrNull() ?: return null
                if (m in 0..59 && s in 0..59) m * 60 + s else null
            }
            3 -> {
                val h = parts[0].toIntOrNull() ?: return null
                val m = parts[1].toIntOrNull() ?: return null
                val s = parts[2].toIntOrNull() ?: return null
                if (h in 0..24 && m in 0..59 && s in 0..59) h * 3600 + m * 60 + s else null
            }
            else -> null
        }
    }

    fun format(
        markdown: String,
        onTimestampClick: ((Int) -> Unit)? = null,
        onUrlClick: ((String) -> Unit)? = null
    ): SpannableStringBuilder {
        val sb = SpannableStringBuilder()
        val lines = cleanAiDisplayText(markdown).lines()
        var inCodeBlock = false
        var lastWasBlank = false
        var idx = 0

        while (idx < lines.size) {
            val rawLine = lines[idx]
            val trimmed = rawLine.trim()

            if (trimmed.startsWith("```")) {
                inCodeBlock = !inCodeBlock
                idx++
                continue
            }

            if (inCodeBlock) {
                if (sb.isNotEmpty()) sb.append('\n')
                val start = sb.length
                sb.append("  ").append(rawLine)
                sb.setSpan(TypefaceSpan("monospace"), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(ForegroundColorSpan(Color.parseColor("#CBD5E1")), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                lastWasBlank = false
                idx++
                continue
            }

            if (trimmed.isEmpty()) {
                if (sb.isNotEmpty() && !lastWasBlank) {
                    sb.append('\n')
                    lastWasBlank = true
                }
                idx++
                continue
            }

            // Collect contiguous Markdown pipe tables
            if (tableRowRe.matches(trimmed)) {
                val block = ArrayList<String>()
                while (idx < lines.size && tableRowRe.matches(lines[idx].trim())) {
                    block += lines[idx]
                    idx++
                }
                appendFormattedTable(sb, block, onTimestampClick, onUrlClick)
                lastWasBlank = false
                continue
            }

            if (sb.isNotEmpty() && !lastWasBlank) {
                sb.append('\n')
            } else if (sb.isNotEmpty() && lastWasBlank) {
                sb.append('\n')
            }
            lastWasBlank = false

            if (dividerRe.matches(trimmed)) {
                val start = sb.length
                sb.append("────────────────────────")
                sb.setSpan(ForegroundColorSpan(Color.parseColor("#475569")), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                idx++
                continue
            }

            val headingMatch = Regex("^(#{1,6})\\s+(.+)$").matchEntire(trimmed)
            if (headingMatch != null) {
                val headingLevel = headingMatch.groupValues[1].length
                val content = headingMatch.groupValues[2].trim()
                val start = sb.length
                appendInline(sb, content, onTimestampClick, onUrlClick)
                val end = sb.length
                val scale = when (headingLevel) {
                    1 -> 1.22f
                    2 -> 1.13f
                    3 -> 1.06f
                    else -> 1.02f
                }
                val color = when {
                    headingLevel <= 2 -> Color.parseColor("#FACC15")
                    headingLevel == 3 -> Color.parseColor("#93C5FD")
                    else -> Color.parseColor("#CBD5E1")
                }
                sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(RelativeSizeSpan(scale), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                idx++
                continue
            }

            if (trimmed.startsWith(">")) {
                val quoteText = trimmed.removePrefix(">").trimStart()
                val barStart = sb.length
                sb.append("▎ ")
                sb.setSpan(ForegroundColorSpan(Color.parseColor("#38BDF8")), barStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val textStart = sb.length
                appendInline(sb, quoteText, onTimestampClick, onUrlClick)
                sb.setSpan(StyleSpan(Typeface.ITALIC), textStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(ForegroundColorSpan(Color.parseColor("#CBD5E1")), textStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                idx++
                continue
            }

            val numMatch = numberedItemRe.matchEntire(rawLine)
            if (numMatch != null) {
                val indent = if (numMatch.groupValues[1].length >= 2) "  " else ""
                val numLabel = "${indent}${numMatch.groupValues[2]} "
                val numStart = sb.length
                sb.append(numLabel)
                sb.setSpan(ForegroundColorSpan(Color.parseColor("#60A5FA")), numStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(StyleSpan(Typeface.BOLD), numStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                appendInline(sb, numMatch.groupValues[3], onTimestampClick, onUrlClick)
                idx++
                continue
            }

            val bulletMatch = bulletItemRe.matchEntire(rawLine)
            if (bulletMatch != null) {
                val nested = bulletMatch.groupValues[1].length >= 2
                val prefix = if (nested) "   ◦ " else "• "
                val dotStart = sb.length
                sb.append(prefix)
                sb.setSpan(
                    ForegroundColorSpan(Color.parseColor(if (nested) "#93C5FD" else "#60A5FA")),
                    dotStart,
                    sb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                appendInline(sb, bulletMatch.groupValues[2], onTimestampClick, onUrlClick)
                idx++
                continue
            }

            appendInline(sb, trimmed, onTimestampClick, onUrlClick)
            idx++
        }
        return sb
    }

    private fun appendFormattedTable(
        sb: SpannableStringBuilder,
        tableLines: List<String>,
        onTimestampClick: ((Int) -> Unit)?,
        onUrlClick: ((String) -> Unit)?
    ) {
        val (headers, rows) = simplifyTableLines(tableLines)
        if (headers.isEmpty()) return

        if (sb.isNotEmpty()) sb.append("\n\n")
        val hdrStart = sb.length
        appendInline(sb, headers.joinToString("  ·  "), onTimestampClick, onUrlClick)
        sb.setSpan(StyleSpan(Typeface.BOLD), hdrStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(ForegroundColorSpan(Color.parseColor("#93C5FD")), hdrStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

        rows.forEach { cells ->
            sb.append('\n')
            val barStart = sb.length
            sb.append("▎ ")
            sb.setSpan(ForegroundColorSpan(Color.parseColor("#475569")), barStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            cells.forEachIndexed { colIdx, cell ->
                if (colIdx > 0) {
                    val sepStart = sb.length
                    sb.append("  •  ")
                    sb.setSpan(ForegroundColorSpan(Color.parseColor("#64748B")), sepStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                val hLabel = headers.getOrNull(colIdx)?.takeIf { it.isNotBlank() }
                if (hLabel != null && headers.size in 2..4 && colIdx > 0) {
                    val lblStart = sb.length
                    sb.append("$hLabel: ")
                    sb.setSpan(ForegroundColorSpan(Color.parseColor("#94A3B8")), lblStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                val valStart = sb.length
                appendInline(sb, cell, onTimestampClick, onUrlClick)
                if (colIdx == 0) {
                    sb.setSpan(StyleSpan(Typeface.BOLD), valStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
    }

    private fun appendInline(
        sb: SpannableStringBuilder,
        text: String,
        onTimestampClick: ((Int) -> Unit)?,
        onUrlClick: ((String) -> Unit)?
    ) {
        val tokenRe = Regex(
            "(\\*\\*[^*\\n]+\\*\\*" +
                "|(?<!\\*)\\*(?!\\*)[^*\\n]+\\*(?!\\*)" +
                "|`[^`\\n]+`" +
                "|\\[([^\\]]+)\\]\\(([^)]+)\\)" +
                "|(?:\\[)?\\b(?:\\d{1,2}:)?[0-5]?\\d:[0-5]\\d\\b(?:\\])?)"
        )
        var pos = 0
        for (match in tokenRe.findAll(text)) {
            if (match.range.first > pos) {
                sb.append(text.substring(pos, match.range.first))
            }
            val token = match.value
            val start = sb.length
            when {
                token.startsWith("**") && token.endsWith("**") && token.length > 4 -> {
                    val inner = token.substring(2, token.length - 2)
                    sb.append(inner)
                    sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(Color.parseColor("#FFFFFF")), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                token.startsWith("*") && token.endsWith("*") && token.length > 2 -> {
                    val inner = token.substring(1, token.length - 1)
                    sb.append(inner)
                    sb.setSpan(StyleSpan(Typeface.ITALIC), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(Color.parseColor("#E2E8F0")), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                token.startsWith("`") && token.endsWith("`") && token.length > 2 -> {
                    val inner = token.substring(1, token.length - 1)
                    sb.append(" $inner ")
                    sb.setSpan(TypefaceSpan("monospace"), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(BackgroundColorSpan(Color.parseColor("#1E293B")), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(Color.parseColor("#E2E8F0")), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                token.startsWith("[") && token.contains("](") -> {
                    val label = match.groupValues[2]
                    val target = match.groupValues[3]
                    val tsSec = parseTimestampSeconds(label)
                    sb.append(label)
                    if (tsSec != null) {
                        appendTimestampSpan(sb, start, sb.length, tsSec, onTimestampClick)
                    } else if (target.startsWith("http://") || target.startsWith("https://")) {
                        if (onUrlClick != null) {
                            sb.setSpan(object : ClickableSpan() {
                                override fun onClick(widget: View) {
                                    onUrlClick(target)
                                }

                                override fun updateDrawState(ds: TextPaint) {
                                    ds.color = Color.parseColor("#60A5FA")
                                    ds.isUnderlineText = true
                                }
                            }, start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        } else {
                            sb.setSpan(URLSpan(target), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            sb.setSpan(ForegroundColorSpan(Color.parseColor("#60A5FA")), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    } else {
                        sb.setSpan(ForegroundColorSpan(Color.parseColor("#60A5FA")), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                }
                else -> {
                    val rawTs = token.trim('[', ']')
                    val sec = parseTimestampSeconds(rawTs)
                    sb.append("[$rawTs]")
                    if (sec != null) {
                        appendTimestampSpan(sb, start, sb.length, sec, onTimestampClick)
                    }
                }
            }
            pos = match.range.last + 1
        }
        if (pos < text.length) {
            sb.append(text.substring(pos))
        }
    }

    private fun appendTimestampSpan(
        sb: SpannableStringBuilder,
        start: Int,
        end: Int,
        sec: Int,
        onTimestampClick: ((Int) -> Unit)?
    ) {
        sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(ForegroundColorSpan(Color.parseColor("#FACC15")), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (onTimestampClick != null) {
            sb.setSpan(object : ClickableSpan() {
                override fun onClick(widget: View) {
                    onTimestampClick(sec)
                }

                override fun updateDrawState(ds: TextPaint) {
                    ds.color = Color.parseColor("#FACC15")
                    ds.isUnderlineText = false
                }
            }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}
