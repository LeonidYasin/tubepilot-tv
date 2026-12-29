package com.tubepilot.tv

/**
 * Pure Kotlin prompt formatting, Map-Reduce chunking, and TTS Markdown stripping
 * ported from webai-page-chat/src/prompt-builder.js.
 */
object PromptBuilder {

    const val CLASSIC_SUMMARY_TASK: String =
        "Сформулируй максимально краткую суть этого видео: 2–3 очень коротких, ёмких предложения общим объёмом строго до 260–320 символов, чтобы весь текст полностью умещался на экране ТВ без прокрутки. Без списков, без заголовков, без таймкодов и без вводных фраз вроде «В этом видео автор...». Только главная суть и итог. Язык: русский."

    const val DEFAULT_SUMMARY_TASK: String = CLASSIC_SUMMARY_TASK

    const val FAST_TLDR_TASK: String = CLASSIC_SUMMARY_TASK

    const val DETAILED_SUMMARY_TASK: String =
        "Дай структурированное резюме видео средней длины (примерно 700–1000 символов): 5–7 чётких тезисов с главными аргументами, фактами и кратким итоговым выводом. Язык: русский."

    const val FULL_SUMMARY_TASK: String =
        "Разверни полный подробный конспект всего видео: разбери все темы по порядку, важные детали, цифры, примеры, аргументы и итоговые выводы, ничего не упуская. Язык: русский."

    const val CHAPTERS_TASK: String =
        "Составь только список глав и ключевых моментов видео с точными таймкодами в формате `[MM:SS] Короткое название — суть`. Без воды и вступлений. Язык: русский."

    const val PAGE_AND_COMMENTS_TASK: String =
        "Проанализируй всю страницу видео YouTube целиком: 1) суть ролика (2–3 предложения); 2) важные факты/ссылки из описания под видео; 3) выжимка комментариев зрителей (главные мнения, критика, частые вопросы и общая тональность). Язык: русский."

    fun computeSingleTurnCharLimit(
        isApi: Boolean,
        recommendedMaxChars: Int,
        baseUrl: String,
        model: String
    ): Int {
        if (!isApi) return (recommendedMaxChars - 4_000).coerceAtLeast(32_000)
        val isOr = baseUrl.contains("openrouter.ai", ignoreCase = true)
        return OpenRouterFreeSelector.computeSingleTurnCharLimit(model, isOpenRouter = isOr)
    }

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
        maxChars: Int = Int.MAX_VALUE
    ): String {
        val cleanText = transcriptText.trim()
        val bodyText = if (maxChars in 1 until cleanText.length) {
            cleanText.substring(0, maxChars)
        } else {
            cleanText
        }
        return buildString {
            // Transcript first so KV prefix cache stays valid across follow-up presets/questions
            appendLine("Ниже приведён полный транскрипт видео с YouTube.")
            if (title.isNotBlank()) appendLine("Название: $title")
            if (url.isNotBlank()) appendLine("Ссылка: $url")
            appendLine()
            appendLine("=== ТРАНСКРИПТ ===")
            appendLine(bodyText)
            appendLine()
            append("Задача: $userQuestion")
        }
    }

    fun buildContinuationPartPrompt(
        partIndex: Int,
        totalParts: Int,
        title: String,
        chunkText: String
    ): String {
        return buildString {
            appendLine("Ниже передаётся часть $partIndex из $totalParts полного транскрипта видео «$title».")
            appendLine("Просто зафиксируй и запомни эту часть в контексте (остальные части будут следующими сообщениями). Ответь кратко: «Принято $partIndex/$totalParts».")
            appendLine()
            appendLine("=== ЧАСТЬ $partIndex/$totalParts ===")
            append(chunkText.trim())
        }
    }

    fun buildContinuationFinalPrompt(
        partIndex: Int,
        totalParts: Int,
        title: String,
        url: String,
        chunkText: String,
        userQuestion: String
    ): String {
        return buildString {
            appendLine("Это заключительная часть $partIndex из $totalParts полного транскрипта видео «$title» ($url).")
            appendLine()
            appendLine("=== ЧАСТЬ $partIndex/$totalParts ===")
            appendLine(chunkText.trim())
            appendLine()
            append("Теперь, учитывая ВСЕ $totalParts частей транскрипта целиком от начала до конца без пропусков, выполни задачу: $userQuestion")
        }
    }

    fun buildFollowUpPrompt(userQuestion: String): String {
        return buildString {
            appendLine("По этому же видео (используя уже переданный выше в этом чате транскрипт) выполни следующую задачу:")
            append(userQuestion.trim())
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
