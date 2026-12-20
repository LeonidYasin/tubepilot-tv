package com.tubepilot.tv

/**
 * Pure Kotlin prompt formatting, Map-Reduce chunking, and TTS Markdown stripping
 * ported from webai-page-chat/src/prompt-builder.js.
 */
object PromptBuilder {

    const val DEFAULT_SUMMARY_TASK: String =
        "Отвечай сразу с сути без вступлений и без повтора заголовка. Сначала блок «### Главное в 3 пунктах» (3 очень коротких тезиса), затем «### Ключевые моменты с таймкодами» в формате `[MM:SS] Тема — 1 фраза`. Язык: русский."

    const val FAST_TLDR_TASK: String =
        "Сверхкратко (до 8 строк, без вступления): «### Главное в 3 пунктах» (3 короткие строки) и 3 самых важных таймкода `[MM:SS]`. Язык: русский."

    const val CHAPTERS_TASK: String =
        "Составь только список глав и ключевых моментов видео с точными таймкодами в формате `[MM:SS] Короткое название — суть`. Без воды и вступлений. Язык: русский."

    fun splitTextIntoChunks(text: String, maxChunkChars: Int = 36_000): List<String> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        val limit = maxChunkChars.coerceAtLeast(2_000)
        if (clean.length <= limit) return listOf(clean)

        val chunks = mutableListOf<String>()
        var cursor = 0
        while (cursor < clean.length) {
            var end = (cursor + limit).coerceAtMost(clean.length)
            if (end < clean.length) {
                val nl = clean.lastIndexOf('\n', end)
                if (nl > cursor + (limit * 0.55).toInt()) {
                    end = nl + 1
                } else {
                    val sp = clean.lastIndexOf(' ', end)
                    if (sp > cursor + (limit * 0.65).toInt()) {
                        end = sp + 1
                    }
                }
            }
            val part = clean.substring(cursor, end).trim()
            if (part.isNotEmpty()) chunks.add(part)
            cursor = end
        }
        return chunks
    }

    fun buildTranscriptPrompt(
        title: String,
        url: String,
        transcriptText: String,
        userQuestion: String,
        maxChars: Int = 45_000
    ): String {
        val cleanText = transcriptText.trim()
        val clipped = if (cleanText.length > maxChars) {
            cleanText.substring(0, maxChars) + "\n\n[...текст обрезан по лимиту символьного окна...]"
        } else {
            cleanText
        }
        return buildString {
            appendLine("Ниже приведён транскрипт видео с YouTube.")
            if (title.isNotBlank()) appendLine("Название: $title")
            if (url.isNotBlank()) appendLine("Ссылка: $url")
            appendLine()
            appendLine("Задача: $userQuestion")
            appendLine()
            appendLine("=== ТРАНСКРИПТ ===")
            append(clipped)
        }
    }

    fun buildMapPrompt(
        title: String,
        url: String,
        chunkIndex: Int,
        totalChunks: Int,
        chunkText: String
    ): String {
        return buildString {
            appendLine("Это часть ${chunkIndex + 1} из $totalChunks длинного видео YouTube.")
            if (title.isNotBlank()) appendLine("Название: $title")
            if (url.isNotBlank()) appendLine("Ссылка: $url")
            appendLine()
            appendLine("Сделай подробную структурированную выжимку именно этой части: ключевые тезисы, факты, выводы и таймкоды (если они есть в тексте).")
            appendLine()
            appendLine("=== ЧАСТЬ ${chunkIndex + 1}/$totalChunks ===")
            append(chunkText.trim())
        }
    }

    fun buildReducePrompt(
        title: String,
        url: String,
        partSummaries: List<String>,
        finalTask: String = "Объедини выжимки всех частей в единое цельное резюме видео на русском языке с ключевыми выводами и таймкодами."
    ): String {
        return buildString {
            appendLine("Ниже приведены выжимки по частям одного видео YouTube.")
            if (title.isNotBlank()) appendLine("Название: $title")
            if (url.isNotBlank()) appendLine("Ссылка: $url")
            appendLine()
            appendLine("Задача: $finalTask")
            appendLine()
            partSummaries.forEachIndexed { idx, summary ->
                appendLine("--- Часть ${idx + 1} ---")
                appendLine(summary.trim())
                appendLine()
            }
        }.trim()
    }

    fun stripMarkdownForTts(markdownText: String): String {
        return markdownText
            .replace(Regex("(?is)<think>.*?</think>"), " ")
            .replace(Regex("(?s)```[a-z0-9_-]*\\n?(.*?)```"), " код ")
            .replace(Regex("`([^`]+)`"), "$1")
            .replace(Regex("\\[([^\\]]+)\\]\\([^)]+\\)"), "$1")
            .replace(Regex("(?m)^#{1,6}\\s+"), "")
            .replace(Regex("(?m)^>\\s?"), "")
            .replace(Regex("[*_~|]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
