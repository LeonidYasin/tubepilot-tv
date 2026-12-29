package com.tubepilot.tv

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

data class WebAiProvider(
    val id: String,
    val name: String,
    val isApi: Boolean,
    val homeUrl: String,
    val recommendedMaxChars: Int,
    val inputSelectors: List<String>,
    val sendSelectors: List<String>,
    val newChatSelectors: List<String>,
    val assistantSelectors: List<String>,
    val stopSelectors: List<String>
) {
    fun toJsJson(): String {
        return JSONObject().apply {
            put("id", id)
            put("name", name)
            put("homeUrl", homeUrl)
            put("inputSelectors", JSONArray(inputSelectors))
            put("sendSelectors", JSONArray(sendSelectors))
            put("newChatSelectors", JSONArray(newChatSelectors))
            put("assistantSelectors", JSONArray(assistantSelectors))
            put("stopSelectors", JSONArray(stopSelectors))
        }.toString()
    }
}

object WebAiProviderRegistry {
    val all: List<WebAiProvider> = listOf(
        WebAiProvider(
            id = "deepseek",
            name = "DeepSeek Web",
            isApi = false,
            homeUrl = "https://chat.deepseek.com/",
            recommendedMaxChars = 48_000,
            inputSelectors = listOf(
                "textarea#chat-input",
                "textarea[placeholder*='DeepSeek' i]",
                "textarea[placeholder*='Спросите' i]",
                "textarea[placeholder*='Message' i]",
                "textarea"
            ),
            sendSelectors = listOf(
                "[data-testid='send-button']",
                "div[role='button'].ds-button--primary.ds-button--filled",
                "div.ds-button--primary.ds-button--filled",
                "div[role='button'][aria-label*='send' i]",
                "button[aria-label*='send' i]",
                "button[aria-label*='отправ' i]"
            ),
            newChatSelectors = listOf("a[href='/']", "[aria-label*='New chat' i]", "[aria-label*='Новый чат' i]"),
            assistantSelectors = listOf(".ds-markdown", "[class*='ds-markdown']", "[data-message-author-role='assistant']", "[class*='markdown']"),
            stopSelectors = listOf("button[aria-label*='stop' i]", "button[aria-label*='стоп' i]", "div[role='button'][aria-label*='stop' i]")
        ),
        WebAiProvider(
            id = "claude",
            name = "Claude Web",
            isApi = false,
            homeUrl = "https://claude.ai/new",
            recommendedMaxChars = 60_000,
            inputSelectors = listOf(
                "div.ProseMirror[contenteditable='true']",
                "fieldset div[contenteditable='true']",
                "div[contenteditable='true'][data-testid='chat-input']",
                "div[contenteditable='true']"
            ),
            sendSelectors = listOf(
                "button[aria-label*='Send message' i]",
                "button[aria-label*='Send' i]",
                "button[aria-label*='Отправ' i]",
                "button[data-testid='send-button']"
            ),
            newChatSelectors = listOf("a[href='/new']", "button[aria-label*='New chat' i]"),
            assistantSelectors = listOf("[data-testid='assistant-message']", ".font-claude-response", ".font-claude-message", "[data-is-streaming]"),
            stopSelectors = listOf("button[aria-label*='Stop response' i]", "button[aria-label*='Stop' i]", "button[data-testid='stop-button']")
        ),
        WebAiProvider(
            id = "chatgpt",
            name = "ChatGPT Web",
            isApi = false,
            homeUrl = "https://chatgpt.com/",
            recommendedMaxChars = 48_000,
            inputSelectors = listOf(
                "#prompt-textarea",
                "div#prompt-textarea[contenteditable='true']",
                "textarea[name='prompt-textarea']",
                "textarea[placeholder*='Ask' i]",
                "div[contenteditable='true']"
            ),
            sendSelectors = listOf(
                "button[data-testid='send-button']",
                "button[aria-label*='Send prompt' i]",
                "button[aria-label*='Send' i]"
            ),
            newChatSelectors = listOf("a[href='/']", "button[data-testid='create-new-chat-button']", "a[data-testid='create-new-chat-button']"),
            assistantSelectors = listOf("[data-message-author-role='assistant'] .markdown", "[data-message-author-role='assistant']", "article[data-turn='assistant']"),
            stopSelectors = listOf("button[data-testid='stop-button']", "button[aria-label*='Stop streaming' i]", "button[aria-label*='Stop' i]")
        ),
        WebAiProvider(
            id = "qwen",
            name = "Qwen Web",
            isApi = false,
            homeUrl = "https://chat.qwen.ai/",
            recommendedMaxChars = 48_000,
            inputSelectors = listOf(
                "textarea#chat-input",
                "textarea[placeholder*='Qwen' i]",
                "textarea[placeholder*='Ask' i]",
                "textarea",
                "div[contenteditable='true']"
            ),
            sendSelectors = listOf("button#send-message-button", "button[type='submit']", "button[aria-label*='Send' i]", "[class*='send-btn' i]"),
            newChatSelectors = listOf("[class*='new-chat' i]", "button[aria-label*='New chat' i]"),
            assistantSelectors = listOf(".markdown-prose", "[class*='response-message']", "[class*='assistant'] .markdown", "[data-role='assistant']"),
            stopSelectors = listOf("button[aria-label*='Stop' i]", "[class*='stop-btn' i]", "[class*='stopButton' i]")
        ),
        WebAiProvider(
            id = "gemini",
            name = "Gemini Web",
            isApi = false,
            homeUrl = "https://gemini.google.com/app",
            recommendedMaxChars = 64_000,
            inputSelectors = listOf(
                "rich-textarea .ql-editor[contenteditable='true']",
                "div.ql-editor[contenteditable='true']",
                "div[role='textbox'][contenteditable='true']",
                "textarea[aria-label*='Enter a prompt' i]"
            ),
            sendSelectors = listOf("button.send-button", "button[aria-label*='Send message' i]", "button[aria-label*='Send' i]", "button[aria-label*='Отправ' i]"),
            newChatSelectors = listOf("a[href='/app']", "button[aria-label*='New chat' i]"),
            assistantSelectors = listOf("model-response message-content", "model-response .markdown", ".model-response-text"),
            stopSelectors = listOf("button[aria-label*='Stop response' i]", "button[aria-label*='Stop' i]", "button.stop-button")
        ),
        WebAiProvider(
            id = "grok",
            name = "Grok Web",
            isApi = false,
            homeUrl = "https://grok.com/",
            recommendedMaxChars = 48_000,
            inputSelectors = listOf("textarea[aria-label*='Ask' i]", "textarea", "div[contenteditable='true']"),
            sendSelectors = listOf("button[type='submit']", "button[aria-label*='Send' i]", "button[aria-label*='Submit' i]"),
            newChatSelectors = listOf("a[href='/']", "button[aria-label*='New chat' i]"),
            assistantSelectors = listOf(".message-bubble", "[class*='response'] .prose", ".prose"),
            stopSelectors = listOf("button[aria-label*='Stop' i]")
        ),
        WebAiProvider(
            id = "custom_web",
            name = "Другой веб-чат (URL)",
            isApi = false,
            homeUrl = "https://www.perplexity.ai/",
            recommendedMaxChars = 32_000,
            inputSelectors = listOf("textarea#chat-input", "div.ProseMirror[contenteditable='true']", "textarea", "div[contenteditable='true']"),
            sendSelectors = listOf("button[data-testid='send-button']", "button[type='submit']", "button[aria-label*='Send' i]"),
            newChatSelectors = listOf("button[aria-label*='New' i]", "a[href='/']"),
            assistantSelectors = listOf("[data-message-author-role='assistant']", "[class*='markdown']", ".prose", "article"),
            stopSelectors = listOf("button[aria-label*='Stop' i]", "button[aria-label*='Стоп' i]")
        ),
        WebAiProvider(
            id = "openrouter_free",
            name = "OpenRouter Free (Авто-лучшая)",
            isApi = true,
            homeUrl = "https://openrouter.ai/api/v1",
            recommendedMaxChars = 64_000,
            inputSelectors = emptyList(),
            sendSelectors = emptyList(),
            newChatSelectors = emptyList(),
            assistantSelectors = emptyList(),
            stopSelectors = emptyList()
        ),
        WebAiProvider(
            id = "api_custom",
            name = "Прямой API (OpenAI-совм.)",
            isApi = true,
            homeUrl = "",
            recommendedMaxChars = 60_000,
            inputSelectors = emptyList(),
            sendSelectors = emptyList(),
            newChatSelectors = emptyList(),
            assistantSelectors = emptyList(),
            stopSelectors = emptyList()
        )
    )

    fun webProviders(): List<WebAiProvider> = all.filter { !it.isApi }

    fun getById(id: String, customUrl: String = ""): WebAiProvider {
        val base = all.firstOrNull { it.id == id } ?: all.first()
        if (base.id != "custom_web") return base
        val clean = normalizeHttpUrl(customUrl).ifEmpty { base.homeUrl }
        return base.copy(homeUrl = clean)
    }

    fun normalizeHttpUrl(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase()
            if ((scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()) {
                uri.toString()
            } else {
                ""
            }
        } catch (_: Throwable) {
            ""
        }
    }
}
