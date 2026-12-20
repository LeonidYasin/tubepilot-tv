package com.tubepilot.tv

import org.json.JSONObject
import java.util.Locale

/**
 * Parses safe, permission-gated AI action proposals returned inside JSON blocks, e.g.:
 * ```json
 * {"actions":[{"op":"click","el":12,"reason":"Открыть объявление"}]}
 * ```
 */
object AiActionPlan {

    data class ProposedAction(
        val op: String,
        val targetTabId: String = "",
        val elementIndex: Int = 0,
        val selector: String = "",
        val text: String = "",
        val url: String = "",
        val dir: String = "down",
        val submit: Boolean = false,
        val reason: String = ""
    ) {
        fun describe(): String {
            val opLabel = when (op.lowercase(Locale.ROOT)) {
                "click" -> "Нажать элемент #$elementIndex"
                "type" -> "Ввести «${text.take(40)}» в #$elementIndex"
                "scroll" -> "Прокрутить ${if (dir == "up") "вверх" else "вниз"}"
                "open" -> "Открыть URL: ${url.take(45)}"
                "back" -> "Назад по истории"
                else -> op
            }
            return if (reason.isNotBlank()) "$opLabel — $reason" else opLabel
        }

        fun toJsCallJson(): String {
            return JSONObject().apply {
                put("op", op)
                if (elementIndex > 0) put("el", elementIndex)
                if (selector.isNotBlank()) put("selector", selector)
                if (text.isNotBlank()) put("text", text)
                if (url.isNotBlank()) put("url", url)
                if (dir.isNotBlank()) put("dir", dir)
                if (submit) put("submit", true)
            }.toString()
        }
    }

    private val ALLOWED_OPS = setOf("click", "type", "scroll", "open", "back")

    fun extractJsonBlocks(rawText: String): List<String> {
        val cleaned = rawText.replace(Regex("(?is)<think>.*?</think>"), "")
        val blocks = mutableListOf<String>()
        val fencedRe = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
        for (m in fencedRe.findAll(cleaned)) {
            val body = m.groupValues[1].trim()
            if (body.contains("\"actions\"")) blocks += body
        }
        if (blocks.isEmpty()) {
            val braceStart = cleaned.indexOf("{\"actions\"")
            if (braceStart >= 0) {
                val tail = cleaned.substring(braceStart)
                val end = tail.lastIndexOf('}')
                if (end > 0) blocks += tail.substring(0, end + 1)
            }
        }
        return blocks
    }

    fun parse(rawText: String, maxActions: Int = 8): List<ProposedAction> {
        val results = mutableListOf<ProposedAction>()
        for (jsonStr in extractJsonBlocks(rawText)) {
            val obj = runCatching { JSONObject(jsonStr) }.getOrNull() ?: continue
            val arr = obj.optJSONArray("actions") ?: continue
            for (i in 0 until arr.length()) {
                if (results.size >= maxActions) break
                val item = arr.optJSONObject(i) ?: continue
                val op = item.optString("op", "").trim().lowercase(Locale.ROOT)
                if (op !in ALLOWED_OPS) continue
                val el = item.optInt("el", 0)
                val selector = item.optString("selector", "").trim()
                val text = item.optString("text", "")
                val url = item.optString("url", "").trim()
                val dir = item.optString("dir", "down").trim().lowercase(Locale.ROOT)
                val submit = item.optBoolean("submit", false)
                val tabId = item.optString("tabId", "").trim()
                val reason = item.optString("reason", "").trim()

                if (op == "open") {
                    val safeUrl = WebAiProviderRegistry.normalizeHttpUrl(url)
                    if (safeUrl.isEmpty()) continue
                    results += ProposedAction(op, tabId, el, selector, text, safeUrl, dir, submit, reason)
                } else if ((op == "click" || op == "type") && el <= 0 && selector.isBlank()) {
                    continue
                } else {
                    results += ProposedAction(op, tabId, el, selector, text, url, dir, submit, reason)
                }
            }
            if (results.isNotEmpty()) break
        }
        return results
    }
}
