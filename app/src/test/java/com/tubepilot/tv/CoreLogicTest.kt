package com.tubepilot.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreLogicTest {

    @Test
    fun splitTextIntoChunksPreservesWholeTextForShortInput() {
        val sample = "Привет, это короткий транскрипт видео."
        val chunks = PromptBuilder.splitTextIntoChunks(sample, maxChunkChars = 5000)
        assertEquals(1, chunks.size)
        assertEquals(sample, chunks[0])
    }

    @Test
    fun splitTextIntoChunksSplitsLongInputOnBoundaries() {
        val line = "Строка транскрипта с полезным текстом для проверки разбивки.\n"
        val longText = line.repeat(90)
        val chunks = PromptBuilder.splitTextIntoChunks(longText, maxChunkChars = 2000)
        assertTrue(chunks.size >= 2)
        assertTrue(chunks.all { it.length <= 2000 })
    }

    @Test
    fun stripMarkdownForTtsRemovesThinkAndFormatting() {
        val md = "<think>внутренние рассуждения</think>\n## Главный вывод\n**Важно**: `код` и [ссылка](https://example.com)."
        val clean = PromptBuilder.stripMarkdownForTts(md)
        assertFalse(clean.contains("внутренние рассуждения"))
        assertFalse(clean.contains("**"))
        assertFalse(clean.contains("##"))
        assertTrue(clean.contains("Главный вывод"))
        assertTrue(clean.contains("Важно"))
        assertTrue(clean.contains("ссылка"))
    }

    @Test
    fun providerRegistryNormalizesCustomUrlAndRejectsUnsafeSchemes() {
        assertEquals("", WebAiProviderRegistry.normalizeHttpUrl("javascript:alert(1)"))
        assertEquals("", WebAiProviderRegistry.normalizeHttpUrl("not-a-url"))
        assertEquals(
            "https://perplexity.ai/search",
            WebAiProviderRegistry.normalizeHttpUrl("  https://perplexity.ai/search  ")
        )

        val custom = WebAiProviderRegistry.getById("custom_web", "javascript:evil()")
        assertEquals("https://www.perplexity.ai/", custom.homeUrl)
    }

    @Test
    fun navModeCyclesInExpectedOrder() {
        assertEquals(NavMode.CURSOR, NavMode.SPATIAL.next())
        assertEquals(NavMode.PLAYER, NavMode.CURSOR.next())
        assertEquals(NavMode.SPATIAL, NavMode.PLAYER.next())
    }

    @Test
    fun uaProfileCyclesInExpectedOrder() {
        assertEquals(UaProfile.DESKTOP, UaProfile.AUTO.next())
        assertEquals(UaProfile.MOBILE, UaProfile.DESKTOP.next())
        assertEquals(UaProfile.SMART_TV, UaProfile.MOBILE.next())
        assertEquals(UaProfile.AUTO, UaProfile.SMART_TV.next())
    }

    @Test
    fun normalizeBearerTokenStripsPrefixAndWhitespace() {
        assertEquals("abc123", AppPrefs.normalizeBearerToken("  Bearer abc123  "))
        assertEquals("abc123", AppPrefs.normalizeBearerToken("Authorization: bearer \"abc123\""))
        assertEquals("abc123", AppPrefs.normalizeBearerToken("abc123"))
    }
}
