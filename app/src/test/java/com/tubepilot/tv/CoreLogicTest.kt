package com.tubepilot.tv

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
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
    fun summaryPromptsKeepProgressiveDetailLevels() {
        assertTrue(PromptBuilder.CLASSIC_SUMMARY_TASK.contains("без прокрутки"))
        assertTrue(PromptBuilder.DETAILED_SUMMARY_TASK.contains("5–7"))
        assertTrue(PromptBuilder.FULL_SUMMARY_TASK.contains("полный подробный конспект"))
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
        val hex64 = "a1b2c3d4".repeat(8)
        val jsonSnippet = """{"mcpServers":{"tunxbox":{"url":"http://192.168.0.101:8766/mcp","headers":{"Authorization":"Bearer ${hex64.uppercase()}"}}}}"""
        assertEquals(hex64, AppPrefs.normalizeBearerToken(jsonSnippet))
    }

    @Test
    fun directApiClientDetectsLocalLanAndStripsThinkBlocks() {
        assertTrue(DirectApiClient.isLocalOrPrivateUrl("http://192.168.0.50:8080/v1"))
        assertTrue(DirectApiClient.isLocalOrPrivateUrl("http://127.0.0.1:8080/v1"))
        assertFalse(DirectApiClient.isLocalOrPrivateUrl("https://openrouter.ai/api/v1"))
        val raw = "<think>\ninternal reasoning\n</think>\n\nКороткое резюме ролика."
        assertEquals("Короткое резюме ролика.", DirectApiClient.stripReasoningTags(raw))
    }

    @Test
    fun parseTimestampSecondsSupportsMmSsAndHhMmSs() {
        assertEquals(185, MarkdownFormatter.parseTimestampSeconds("03:05"))
        assertEquals(3723, MarkdownFormatter.parseTimestampSeconds("1:02:03"))
        assertEquals(null, MarkdownFormatter.parseTimestampSeconds("99:99"))
        assertEquals(null, MarkdownFormatter.parseTimestampSeconds("text"))
    }

    @Test
    fun apkSanitizeAndSha256NormalizationValidateCorrectly() {
        assertEquals("tubepilot-tv-v0.6.0-debug.apk", ApkPushInstaller.sanitizeFileName("../dir/tubepilot-tv-v0.6.0-debug.apk"))
        assertEquals("bad_name.apk", ApkPushInstaller.sanitizeFileName("bad name"))
        val sha = "A".repeat(64)
        assertEquals("a".repeat(64), ApkPushInstaller.normalizeSha256("  $sha "))
        assertEquals(null, ApkPushInstaller.normalizeSha256("   "))
    }

    @Test
    fun lanInterfaceFilterRejectsVirtualTunnels() {
        assertTrue(LanDiscoveryBeacon.isPhysicalLanInterface("wlan0"))
        assertTrue(LanDiscoveryBeacon.isPhysicalLanInterface("eth0"))
        assertFalse(LanDiscoveryBeacon.isPhysicalLanInterface("tun0"))
        assertFalse(LanDiscoveryBeacon.isPhysicalLanInterface("lo"))
        assertFalse(LanDiscoveryBeacon.isPhysicalLanInterface(""))
    }

    @Test
    fun extractChaptersDeduplicatesAndFormatsTimestamps() {
        val sample = """
            ### Главное в 3 пунктах
            - [00:45] **Введение** и постановка вопроса
            - 00:45 Повтор того же таймкода
            - [1:02:05] Финальный разбор и выводы по теме видео с очень длинным хвостом строки
        """.trimIndent()
        val chapters = MarkdownFormatter.extractChapters(sample)
        assertEquals(2, chapters.size)
        assertEquals(45, chapters[0].seconds)
        assertEquals("00:45", chapters[0].timestamp)
        assertTrue(chapters[0].label.contains("Введение"))
        assertEquals(3725, chapters[1].seconds)
        assertEquals("1:02:05", chapters[1].timestamp)
    }

    @Test
    fun summaryPresetsSupportClassicDetailedChaptersAndComments() {
        assertTrue(PromptBuilder.DEFAULT_SUMMARY_TASK.contains("2–3"))
        assertTrue(PromptBuilder.DEFAULT_SUMMARY_TASK.contains("без таймкодов"))
        assertTrue(PromptBuilder.DETAILED_SUMMARY_TASK.contains("5–7"))
        assertTrue(PromptBuilder.FULL_SUMMARY_TASK.contains("полный подробный конспект"))
        assertTrue(PromptBuilder.CHAPTERS_TASK.contains("[MM:SS]"))
        assertTrue(PromptBuilder.PAGE_AND_COMMENTS_TASK.contains("комментариев"))
    }

    @Test
    fun searchUrlResolverHandlesUrlsAndGoogleOrYoutubeQueries() {
        assertEquals("https://example.com/path", SearchUrlResolver.resolve("example.com/path", SearchTarget.GOOGLE))
        assertEquals("http://192.168.1.10:8080", SearchUrlResolver.resolve("http://192.168.1.10:8080", SearchTarget.YOUTUBE))
        assertEquals(
            "https://www.google.com/search?q=android%20tv%20box",
            SearchUrlResolver.resolve("android tv box", SearchTarget.GOOGLE)
        )
        assertEquals(
            "https://www.youtube.com/results?search_query=android%20tv%20box",
            SearchUrlResolver.resolve("android tv box", SearchTarget.YOUTUBE)
        )
        assertEquals("https://www.google.com/", SearchUrlResolver.resolve("   ", SearchTarget.GOOGLE))
    }

    @Test
    fun aiActionPlanExtractsFencedBlocksAndDescribesSafely() {
        val reply = """
            <think>анализирую</think>
            Вот подходящие товары. Можно отсортировать или ввести запрос:
            ```json
            {"actions":[{"op":"type","el":2,"text":"RTX 3060","reason":"Поиск видеокарты"}]}
            ```
        """.trimIndent()
        val blocks = AiActionPlan.extractJsonBlocks(reply)
        assertEquals(1, blocks.size)
        assertTrue(blocks[0].contains("\"actions\""))

        val sampleAction = AiActionPlan.ProposedAction(
            op = "click",
            elementIndex = 12,
            reason = "Открыть объявление"
        )
        assertTrue(sampleAction.describe().contains("#12"))
        assertTrue(sampleAction.describe().contains("Открыть объявление"))
    }

    @Test
    fun qrCodeHelperBuildsUrlAndEncodesBinaryMatrix() {
        val url = QrCodeHelper.buildCookiesCompanionUrl("192.168.0.100", 8778, "tv pass")
        assertEquals("http://192.168.0.100:8778/cookies?token=tv+pass", url)
        val remoteUrl = QrCodeHelper.buildRemoteCompanionUrl("192.168.0.101", 8778, "2")
        assertEquals("http://192.168.0.101:8778/remote?token=2", remoteUrl)
        val remoteLoginUrl = QrCodeHelper.buildRemoteLoginUrl("192.168.0.101", 8778, "2")
        assertEquals("http://192.168.0.101:8778/remote?token=2&focus=login", remoteLoginUrl)
        val remoteLoginNoTok = QrCodeHelper.buildRemoteLoginUrl("192.168.0.101", 8778, "")
        assertEquals("http://192.168.0.101:8778/remote?focus=login", remoteLoginNoTok)
        val matrix = QrCodeHelper.encodeBinaryMatrix(url, 64)
        assertEquals(64 * 64, matrix.size)
        assertTrue(matrix.any { it })
        assertTrue(matrix.any { !it })
    }

    @Test
    fun cookieImportParserSupportsHeaderJsonAndNetscapeFormats() {
        val fromHeader = CookieImportParser.parseToEntries("SID=abc123; HSID=xyz789")
        assertEquals(2, fromHeader.size)
        assertEquals("https://www.youtube.com", fromHeader[0].url)
        assertTrue(fromHeader[0].header.contains("SID=abc123; Domain=.youtube.com"))

        val fromJson = CookieImportParser.parseToEntries(
            """[{"name":"SID","value":"v1","domain":".google.com","path":"/","secure":true,"httpOnly":true},{"name":"PREF","value":"f6=400","domain":".youtube.com"},{"name":"OTHER","value":"skip","domain":".example.com"}]"""
        )
        assertEquals(2, fromJson.size)
        assertEquals("https://accounts.google.com", fromJson[0].url)
        assertTrue(fromJson[0].header.contains("SID=v1; Domain=.google.com; Path=/; Secure; HttpOnly"))
        assertEquals("https://www.youtube.com", fromJson[1].url)

        val netscape = """
            # Netscape HTTP Cookie File
            #HttpOnly_.youtube.com	TRUE	/	TRUE	1893456000	LOGIN_INFO	secret_val
            .google.com	TRUE	/	TRUE	1893456000	HSID	hsid_val
        """.trimIndent()
        val fromNetscape = CookieImportParser.parseToEntries(netscape)
        assertEquals(2, fromNetscape.size)
        assertTrue(fromNetscape[0].header.contains("LOGIN_INFO=secret_val; Domain=.youtube.com; Path=/; Secure; HttpOnly"))
        assertEquals("https://accounts.google.com", fromNetscape[1].url)
    }

    @Test
    fun historyBackResolverSkipsGoogleAuthRedirectLoops() {
        val urls = listOf(
            "https://www.youtube.com/watch?v=abc",
            "https://www.youtube.com/signin?next=%2F",
            "https://accounts.google.com/ServiceLogin?service=youtube",
            "https://accounts.google.com/v3/signin/identifier"
        )
        assertEquals(-3, HistoryBackResolver.resolveSafeBackSteps(urls, 3))

        val noOrigin = listOf(
            "https://accounts.google.com/ServiceLogin?service=youtube",
            "https://accounts.google.com/v3/signin/identifier"
        )
        assertEquals(0, HistoryBackResolver.resolveSafeBackSteps(noOrigin, 1))

        val normal = listOf(
            "https://www.youtube.com/",
            "https://www.youtube.com/results?search_query=tv"
        )
        assertEquals(-1, HistoryBackResolver.resolveSafeBackSteps(normal, 1))
    }

    @Test
    fun credentialVaultEncodingAndEmailMaskingWorkCleanly() {
        val encoded = CredentialVault.encodeRecord("user.demo@example.com", "P@ss:w|ord123!")
        val decoded = CredentialVault.decodeRecord(encoded)
        assertTrue(decoded != null)
        assertEquals("user.demo@example.com", decoded!!.email)
        assertEquals("P@ss:w|ord123!", decoded.password)
        assertEquals("us***@example.com", CredentialVault.maskEmail("user.demo@example.com"))
        assertTrue(CredentialVault.decodeRecord("") == null)
        assertTrue(CredentialVault.decodeRecord("corrupt-payload") == null)

        PendingAuthTransfer.stage("demo@gmail.com", "secret!", autoSubmit = true, ttlMs = 10_000L)
        assertEquals("demo@gmail.com", PendingAuthTransfer.credentials?.email)
        assertEquals("secret!", PendingAuthTransfer.credentials?.password)
        assertTrue(PendingAuthTransfer.consumeShouldAutoSubmit())
        PendingAuthTransfer.clear()
        assertTrue(PendingAuthTransfer.credentials == null)
    }

    @Test
    fun googleAuthUaSanitizerAndSubnetPrefixExtractionWorkCleanly() {
        val rawWv = "Mozilla/5.0 (Linux; Android 13; VONTAR X3 Build/TP1A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/138.0.7204.179 Safari/537.36"
        val sanitized = GoogleAuthUaHelper.sanitizeWebViewUserAgent(rawWv)
        assertFalse(sanitized.contains("; wv"))
        assertFalse(sanitized.contains("Version/4.0"))
        assertTrue(sanitized.contains("Chrome/138.0.7204.179"))

        assertTrue(GoogleAuthUaHelper.isGoogleAuthUrl("https://accounts.google.com/v3/signin/identifier"))
        assertTrue(GoogleAuthUaHelper.isGoogleAuthUrl("https://accounts.google.com/ServiceLogin?service=youtube"))
        assertFalse(GoogleAuthUaHelper.isGoogleAuthUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))

        val subnets = LanDiscoveryBeacon.extractSubnetPrefixes(listOf("10.189.113.89", "192.168.0.105", "bad-ip"))
        assertEquals(listOf("10.189.113", "192.168.0"), subnets)
    }

    @Test
    fun accountIdentityAndSessionTransferHelpersWorkCleanly() {
        val sampleJson = """
            {
              "actions": [{
                "openPopupAction": {
                  "popup": {
                    "multiPageMenuRenderer": {
                      "header": {
                        "activeAccountHeaderRenderer": {
                          "accountName": { "simpleText": "Leonid Test" },
                          "channelHandle": { "simpleText": "@leonid" },
                          "email": { "simpleText": "leonid@example.com" }
                        }
                      }
                    }
                  }
                }
              }]
            }
        """.trimIndent()
        val identity = YouTubeFeedParser.parseAccountIdentity(sampleJson)
        assertTrue(identity != null)
        assertEquals("Leonid Test (@leonid)", identity!!.displayLabel())

        val tokens = TvSessionTransferHelper.buildCandidateTokens(" 77 ")
        assertEquals(listOf("77", "2", ""), tokens)
        val defaultTokens = TvSessionTransferHelper.buildCandidateTokens("")
        assertEquals(listOf("2", ""), defaultTokens)

        assertTrue(TvSessionTransferHelper.hasAuthCookies(listOf("SAPISID=xyz; Domain=.youtube.com")))
        assertFalse(TvSessionTransferHelper.hasAuthCookies(listOf("PREF=f6=400; Domain=.youtube.com")))

        val peers = listOf(LanDiscoveryBeacon.DiscoveredPeer("10.189.113.237", 8778, "Vontar X3", "0.19.58"))
        val urls = TvSessionTransferHelper.buildCandidatePeerUrls("http://192.168.0.101:8778", peers)
        assertEquals(2, urls.size)
        assertEquals("http://10.189.113.237:8778", urls[0].first)
        assertEquals("http://192.168.0.101:8778", urls[1].first)
    }

    @Test
    fun themeCookieHelperTogglesDarkAndLightKeepingOtherParams() {
        val updatedDark = ThemeCookieHelper.updateYouTubePrefValue("f4=4000000&tz=Europe.Moscow", dark = true)
        assertTrue(updatedDark.contains("f4=4000000"))
        assertTrue(updatedDark.contains("tz=Europe.Moscow"))
        assertTrue(updatedDark.contains("f6=400"))

        val updatedLight = ThemeCookieHelper.updateYouTubePrefValue(updatedDark, dark = false)
        assertTrue(updatedLight.contains("f6=80000"))
        assertFalse(updatedLight.contains("f6=400"))

        val extracted = ThemeCookieHelper.extractPrefCookieValue("SID=abc; PREF=$updatedDark; HSID=xyz")
        assertEquals(updatedDark, extracted)
    }

    @Test
    fun streamResolverSelectsH2641080p60AndAudioCleanly() {
        val sampleJson = """
            {
              "playabilityStatus": { "status": "OK" },
              "videoDetails": { "title": "Test Video", "lengthSeconds": "120" },
              "streamingData": {
                "adaptiveFormats": [
                  {
                    "itag": 315,
                    "url": "https://example.com/4k_vp9",
                    "mimeType": "video/webm; codecs=\"vp9\"",
                    "width": 3840, "height": 2160, "fps": 60, "bitrate": 15000000
                  },
                  {
                    "itag": 303,
                    "url": "https://example.com/1080_vp9",
                    "mimeType": "video/webm; codecs=\"vp9\"",
                    "width": 1920, "height": 1080, "fps": 60, "bitrate": 5000000
                  },
                  {
                    "itag": 299,
                    "url": "https://example.com/1080_avc",
                    "mimeType": "video/mp4; codecs=\"avc1.64002a\"",
                    "width": 1920, "height": 1080, "fps": 60, "bitrate": 4200000
                  },
                  {
                    "itag": 136,
                    "url": "https://example.com/720_avc",
                    "mimeType": "video/mp4; codecs=\"avc1.4d401f\"",
                    "width": 1280, "height": 720, "fps": 30, "bitrate": 2100000
                  },
                  {
                    "itag": 140,
                    "url": "https://example.com/audio_aac",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "bitrate": 128000
                  }
                ]
              }
            }
        """.trimIndent()
        val parsed = YouTubeStreamResolver.parsePlayerResponse("vid123", sampleJson, preferredMaxHeight = 1080)
        assertTrue(parsed != null)
        assertTrue(parsed!!.isPlayable)
        assertEquals(299, parsed.selectedVideo?.itag)
        assertEquals(140, parsed.audio?.itag)
        assertEquals("1080p60 H.264", parsed.selectedVideo?.label)

        val picked720 = YouTubeStreamResolver.chooseBestVariant(parsed.videoVariants, 720)
        assertEquals(136, picked720?.itag)
    }

    @Test
    fun streamResolverSupportsHlsFallbackWhenAdaptiveUrlsMissing() {
        val sampleJson = """
            {
              "playabilityStatus": { "status": "OK" },
              "videoDetails": { "title": "Live Stream", "lengthSeconds": "0" },
              "streamingData": {
                "hlsManifestUrl": "https://manifest.googlevideo.com/api/manifest/hls_variant/playlist.m3u8",
                "adaptiveFormats": []
              }
            }
        """.trimIndent()
        val parsed = YouTubeStreamResolver.parsePlayerResponse("live1", sampleJson)
        assertTrue(parsed != null)
        assertTrue(parsed!!.isPlayable)
        assertEquals("https://manifest.googlevideo.com/api/manifest/hls_variant/playlist.m3u8", parsed.hlsManifestUrl)
    }

    @Test
    fun chunkedDataSourceRangeMathBoundsChunksCleanly() {
        assertEquals(267000541L, YouTubeChunkedDataSource.parseTotalLengthFromContentRange("bytes 0-4194303/267000541"))
        assertEquals(-1L, YouTubeChunkedDataSource.parseTotalLengthFromContentRange("bytes 0-100/*"))
        assertEquals(4194303L, YouTubeChunkedDataSource.computeChunkEnd(0L, -1L, 267000541L))
        assertEquals(267000540L, YouTubeChunkedDataSource.computeChunkEnd(266000000L, -1L, 267000541L))
        assertEquals(1023L, YouTubeChunkedDataSource.computeChunkEnd(0L, 1024L, 267000541L))
    }

    @Test
    fun adTrackBlockerBlocksAdsAndPreservesPlaybackAndAuth() {
        val prev = AdTrackBlocker.enabled
        AdTrackBlocker.enabled = true
        try {
            assertTrue(AdTrackBlocker.shouldBlockUrl("https://googleads.g.doubleclick.net/pagead/id"))
            assertTrue(AdTrackBlocker.shouldBlockUrl("https://static.doubleclick.net/instream/ad_status.js"))
            assertTrue(AdTrackBlocker.shouldBlockUrl("https://www.google.com/pagead/lvz?evtid=123"))
            assertTrue(AdTrackBlocker.shouldBlockUrl("https://www.google.ru/pagead/lvz?evtid=456"))
            assertTrue(AdTrackBlocker.shouldBlockUrl("https://www.youtube.com/api/stats/ads?foo=1"))
            assertTrue(AdTrackBlocker.shouldBlockUrl("https://www.youtube.com/api/stats/qoe?docid=abc"))
            assertTrue(AdTrackBlocker.shouldBlockUrl("https://www.youtube.com/api/stats/atr?docid=abc"))
            assertTrue(AdTrackBlocker.shouldBlockUrl("https://www.youtube.com/youtubei/v1/log_event"))
            assertTrue(AdTrackBlocker.shouldBlockUrl("https://play.google.com/log?format=json"))
            assertTrue(AdTrackBlocker.isJavaScriptUrl("https://static.doubleclick.net/instream/ad_status.js"))

            assertFalse(AdTrackBlocker.shouldBlockUrl("https://rr1---sn-nv47lnsr.googlevideo.com/videoplayback?itag=137"))
            assertFalse(AdTrackBlocker.shouldBlockUrl("https://www.youtube.com/youtubei/v1/player"))
            assertFalse(AdTrackBlocker.shouldBlockUrl("https://www.youtube.com/api/stats/watchtime?docid=abc"))
            assertFalse(AdTrackBlocker.shouldBlockUrl("https://play.google.com/store/apps/details?id=com.tubepilot.tv"))
            assertFalse(AdTrackBlocker.shouldBlockUrl("https://i.ytimg.com/vi/abc/hqdefault.jpg"))
            assertFalse(AdTrackBlocker.shouldBlockUrl("https://accounts.google.com/ServiceLogin"))
            assertFalse(AdTrackBlocker.shouldBlockUrl("https://www.youtube.com/watch?v=gXkdHfbLO2A"))
        } finally {
            AdTrackBlocker.enabled = prev
        }
    }

    @Test
    fun searchUrlResolverSupportsEnginesAndDetectsRussianDomains() {
        assertEquals("https://yandex.ru/search/?text=ozon", SearchUrlResolver.resolve("ozon", SearchTarget.YANDEX))
        assertEquals("https://www.ozon.ru/search/?text=ssd", SearchUrlResolver.resolve("ssd", SearchTarget.OZON))
        assertEquals("https://www.wildberries.ru/catalog/0/search.aspx?search=ssd", SearchUrlResolver.resolve("ssd", SearchTarget.WILDBERRIES))
        assertEquals("https://www.avito.ru/all?q=mac", SearchUrlResolver.resolve("mac", SearchTarget.AVITO))
        assertEquals("https://hh.ru/search/vacancy?text=android", SearchUrlResolver.resolve("android", SearchTarget.HH))
        assertEquals("https://duckduckgo.com/?q=test", SearchUrlResolver.resolve("test", SearchTarget.DUCKDUCKGO))
        assertEquals("https://ozon.ru", SearchUrlResolver.resolve("ozon.ru", SearchTarget.GOOGLE))

        assertTrue(SearchUrlResolver.isRussianDomain("https://www.ozon.ru/category/123"))
        assertTrue(SearchUrlResolver.isRussianDomain("https://cdn1.ozone.ru/img.jpg"))
        assertTrue(SearchUrlResolver.isRussianDomain("https://id.vk.com/auth"))
        assertTrue(SearchUrlResolver.isRussianDomain("https://smartcaptcha.yandexcloud.net/"))
        assertTrue(SearchUrlResolver.isRussianDomain("https://cdn1.ozonusercontent.com/x.jpg"))
        assertTrue(SearchUrlResolver.isRussianDomain("https://basket-01.wbcontent.net/x.webp"))
        assertTrue(SearchUrlResolver.isRussianDomain("https://api.avito.tech/"))
        assertFalse(SearchUrlResolver.isRussianDomain("https://www.google.com/search?q=test"))
        assertFalse(SearchUrlResolver.isRussianDomain("https://gcaptcha4.geetest.com/"))
        assertTrue(SearchUrlResolver.isVerificationHost("https://gcaptcha4.geetest.com/"))
        assertTrue(SearchUrlResolver.isVerificationHost("https://ea05b30cb167.w.hcaptcha.com/"))
        assertFalse(SearchUrlResolver.isVerificationHost("https://www.avito.ru/"))

        assertEquals("ozon.ru", SearchUrlResolver.registrableDirectHost("https://www.ozon.ru/search/?text=ssd"))
        assertEquals("hh.ru", SearchUrlResolver.registrableDirectHost("https://spb.hh.ru/vacancy/123"))

        assertTrue(SearchUrlResolver.isAntiBotTitle("Доступ ограничен: проблема с IP"))
        assertTrue(SearchUrlResolver.isAntiBotTitle("Слишком много запросов"))
        assertTrue(SearchUrlResolver.isAntiBotTitle("Just a moment..."))
        assertTrue(SearchUrlResolver.isAntiBotTitle("CAPTCHA check"))
        assertTrue(SearchUrlResolver.isAntiBotTitle("QRATOR firewall"))
        assertFalse(SearchUrlResolver.isAntiBotTitle("iPhone 15 — объявления на Авито"))

        val mismatchAdvice = SearchUrlResolver.buildRouteAdvice(
            url = "https://www.avito.ru/",
            directBypass = true,
            antiBot = true,
            verificationAligned = false
        )
        assertTrue(mismatchAdvice.contains("Выровнять IP проверок"))
        val alignedAdvice = SearchUrlResolver.buildRouteAdvice(
            url = "https://www.avito.ru/",
            directBypass = true,
            antiBot = true,
            verificationAligned = true
        )
        assertTrue(alignedAdvice.contains("уже выровнен"))
        assertEquals(
            "🇷🇺 RU · ⚠️",
            IpInfoHelper.formatCompactBadge(null, isDirectBypass = true, ruProtectionKnownOn = true, fetchError = null, antiBotWarning = true, verificationAligned = false)
        )
        assertEquals(
            "🇷🇺 RU · ✓пр",
            IpInfoHelper.formatCompactBadge(null, isDirectBypass = true, ruProtectionKnownOn = true, fetchError = null, antiBotWarning = true, verificationAligned = true)
        )
    }

    @Test
    fun mcpProtocolHandlesInitializeToolsListAndToolCall() {
        val stubBackend = object : TubePilotMcpProtocol.Backend {
            override fun statusJson() = org.json.JSONObject().put("app", "TubePilot TV").put("ok", true)
            override fun tabsJson() = org.json.JSONObject().put("ok", true).put("tabs", org.json.JSONArray())
            override fun recentLogs(lines: Int) = org.json.JSONArray()
            override fun openTabTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true).put("tabId", "tab_1")
            override fun switchTabTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true)
            override fun closeTabTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true)
            override fun navigateTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true)
            override fun extractPageTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true).put("text", "ok")
            override fun clickTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true)
            override fun typeTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true)
            override fun scrollTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true)
            override fun backTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true)
            override fun reloadTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true)
            override fun evalJsTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true)
            override fun screenshotTool() = org.json.JSONObject().put("ok", true).put(TubePilotMcpProtocol.IMAGE_PAYLOAD_KEY, "AQID")
            override fun sendKeyTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true)
            override fun youtubeInfoTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true)
            override fun bypassVpnTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true)
            override fun googleSearchTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true).put("count", 2)
            override fun avitoSearchTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true).put("count", 3)
            override fun avitoItemTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true).put("priceRub", 1800)
            override fun updateJsTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true)
            override fun splitViewTool(args: org.json.JSONObject) = org.json.JSONObject().put("ok", true).put("splitCount", 2)
        }

        val initResp = org.json.JSONObject(TubePilotMcpProtocol.handleMcp("""{"jsonrpc":"2.0","id":1,"method":"initialize"}""", stubBackend).body)
        assertEquals("tubepilot-tv", initResp.getJSONObject("result").getJSONObject("serverInfo").getString("name"))

        val listResp = org.json.JSONObject(TubePilotMcpProtocol.handleMcp("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""", stubBackend).body)
        val toolNames = (0 until listResp.getJSONObject("result").getJSONArray("tools").length()).map {
            listResp.getJSONObject("result").getJSONArray("tools").getJSONObject(it).getString("name")
        }
        assertTrue(toolNames.contains("tubepilot_open_tab"))
        assertTrue(toolNames.contains("tubepilot_bypass_vpn"))
        assertTrue(toolNames.contains("tubepilot_google_search"))
        assertTrue(toolNames.contains("tubepilot_avito_search"))
        assertTrue(toolNames.contains("tubepilot_avito_item"))
        assertTrue(toolNames.contains("tubepilot_update_js"))
        assertTrue(toolNames.contains("tubepilot_split_view"))

        val avitoResp = org.json.JSONObject(
            TubePilotMcpProtocol.handleMcp("""{"jsonrpc":"2.0","id":40,"method":"tools/call","params":{"name":"tubepilot_avito_search","arguments":{"query":"посудомойка","region":"Москва","price_max":2000}}}""", stubBackend).body
        )
        assertEquals(false, avitoResp.getJSONObject("result").getBoolean("isError"))

        val shotResp = org.json.JSONObject(
            TubePilotMcpProtocol.handleMcp("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"tubepilot_screenshot","arguments":{}}}""", stubBackend).body
        )
        val content = shotResp.getJSONObject("result").getJSONArray("content")
        assertEquals("image", content.getJSONObject(0).getString("type"))
        assertEquals("AQID", content.getJSONObject(0).getString("data"))

        val googleResp = org.json.JSONObject(
            TubePilotMcpProtocol.handleMcp("""{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"tubepilot_google_search","arguments":{"query":"tubepilot"}}}""", stubBackend).body
        )
        assertEquals(false, googleResp.getJSONObject("result").getBoolean("isError"))
    }

    @Test
    fun avitoUrlBuilderResolvesRegionsCategoriesAndFilters() {
        assertEquals("moskva", AvitoUrlBuilder.resolveRegionSlug("Москва"))
        assertEquals("sankt-peterburg", AvitoUrlBuilder.resolveRegionSlug("СПб"))
        assertEquals("rossiya", AvitoUrlBuilder.resolveRegionSlug("Россия"))
        assertEquals("tyumen", AvitoUrlBuilder.resolveRegionSlug("Тюмень"))
        assertEquals("bytovaya_tehnika", AvitoUrlBuilder.resolveCategorySlug("Бытовая техника"))

        val url = AvitoUrlBuilder.buildSearchUrl(
            AvitoUrlBuilder.AvitoSearchSpec(
                query = "посудомоечная машина",
                region = "Москва",
                category = "Бытовая техника",
                priceMin = 500,
                priceMax = 2000,
                sort = "cheapest",
                sellerType = "private",
                deliveryOnly = true,
                page = 2
            )
        )
        assertTrue(url.startsWith("https://www.avito.ru/moskva/bytovaya_tehnika?"))
        assertTrue(url.contains("pmin=500"))
        assertTrue(url.contains("pmax=2000"))
        assertTrue(url.contains("s=1"))
        assertTrue(url.contains("user=1"))
        assertTrue(url.contains("d=1"))
        assertTrue(url.contains("p=2"))
    }

    @Test
    fun jsOverrideManagerLoadsOverridesAndResetsCleanly() {
        val tmpDir = java.nio.file.Files.createTempDirectory("tp_js_test").toFile()
        try {
            val mgr = JsOverrideManager(tmpDir) { path -> "/* asset:$path */" }
            assertEquals("/* asset:js/tv_nav.js */", mgr.loadModule("js/tv_nav.js"))

            val setRes = mgr.setOverride("tv_nav.js", "window.__tubePilotNav = {version: 99};")
            assertTrue(setRes.getBoolean("ok"))
            assertTrue(mgr.loadModule("tv_nav.js").contains("version: 99"))

            val badRes = mgr.setOverride("unknown.js", "alert(1)")
            assertFalse(badRes.getBoolean("ok"))

            val clearRes = mgr.clearOverride("tv_nav.js")
            assertTrue(clearRes.getBoolean("removed"))
            assertEquals("/* asset:js/tv_nav.js */", mgr.loadModule("tv_nav.js"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun splitLayoutPlannerComputesDisjointPanesAndOrder() {
        val two = SplitLayoutPlanner.computePanes(1280, 720, 2, gapPx = 4)
        assertEquals(2, two.size)
        assertTrue(two[0].left + two[0].width + 4 == two[1].left)
        assertEquals(720, two[0].height)

        val three = SplitLayoutPlanner.computePanes(1280, 720, 3, gapPx = 4)
        assertEquals(3, three.size)
        assertEquals(720, three[0].height)
        assertTrue(three[1].top + three[1].height + 4 == three[2].top)

        val four = SplitLayoutPlanner.computePanes(1280, 720, 4, gapPx = 4)
        assertEquals(4, four.size)
        assertEquals(four[0].left, four[2].left)
        assertEquals(four[1].left, four[3].left)

        val order = SplitLayoutPlanner.selectSplitTabIds(
            activeTabId = "tab_2",
            requestedIds = listOf("youtube", "tab_1"),
            availableIds = listOf("youtube", "tab_1", "tab_2", "deepseek"),
            targetCount = 3
        )
        assertEquals(listOf("tab_2", "youtube", "tab_1"), order)
    }

    @Test
    fun subtitleCueMatcherMergesFragmentsAndFindsActiveCue() {
        val raw = listOf(
            SubtitleCueMatcher.CueSegment(1000L, 1800L, "Привет"),
            SubtitleCueMatcher.CueSegment(1850L, 2600L, "всем зрителям."),
            SubtitleCueMatcher.CueSegment(3000L, 5000L, "[Музыка]"),
            SubtitleCueMatcher.CueSegment(6000L, 8500L, "Вторая фраза.")
        )
        val merged = SubtitleCueMatcher.mergeSegments(raw)
        assertEquals(2, merged.size)
        assertEquals("Привет всем зрителям.", merged[0].text)
        assertEquals(1000L, merged[0].startMs)
        assertEquals(2600L, merged[0].endMs)
        assertEquals("Вторая фраза.", merged[1].text)

        assertEquals(0, SubtitleCueMatcher.findActiveCueIndex(merged, 1200L))
        assertEquals(1, SubtitleCueMatcher.findActiveCueIndex(merged, 6100L))
        assertEquals(-1, SubtitleCueMatcher.findActiveCueIndex(merged, 15000L))
    }

    @Test
    fun subtitleCueMatcherSequentialQueueAvoidsSwallowingAndAcceleratesCatchUp() {
        val cues = listOf(
            SubtitleCueMatcher.CueSegment(0L, 2000L, "Первая фраза."),
            SubtitleCueMatcher.CueSegment(2000L, 4000L, "Вторая фраза."),
            SubtitleCueMatcher.CueSegment(4000L, 6000L, "Третья фраза.")
        )
        // Video advanced across cue 1 to cue 2 during active speech: must enqueue both [1, 2] without flush
        val sequentialPlan = SubtitleCueMatcher.planSequentialDispatch(
            cues = cues,
            lastSpokenIdx = 0,
            positionMs = 4300L,
            lastPollPosMs = 1950L,
            pendingQueueSize = 1
        )
        assertEquals(false, sequentialPlan.flushFirst)
        assertEquals(listOf(1, 2), sequentialPlan.cueIndicesToSpeak)
        assertEquals(2, sequentialPlan.newLastIdx)

        // User sought backward or jumped far forward: must flush queue and speak active cue immediately
        val seekPlan = SubtitleCueMatcher.planSequentialDispatch(
            cues = cues,
            lastSpokenIdx = 2,
            positionMs = 300L,
            lastPollPosMs = 4300L,
            pendingQueueSize = 2
        )
        assertEquals(true, seekPlan.flushFirst)
        assertEquals(listOf(0), seekPlan.cueIndicesToSpeak)
        assertEquals(0, seekPlan.newLastIdx)

        // Catch-up pacing accelerates smoothly when queued utterances back up
        val normalRate = SubtitleCueMatcher.computeCatchUpSpeechRate(110, 1.0f, pendingQueueSize = 0, cueTextLen = 30, cueDurationMs = 2000L)
        val catchUpRate = SubtitleCueMatcher.computeCatchUpSpeechRate(110, 1.0f, pendingQueueSize = 2, cueTextLen = 40, cueDurationMs = 2000L)
        assertTrue(catchUpRate > normalRate + 0.25f)

        // DOM fallback suppresses incremental partial-word churn while active utterance plays
        assertEquals(false, SubtitleCueMatcher.shouldEnqueueDomFallback("We are", "We are spiritual", pendingQueueSize = 1))
        assertEquals(true, SubtitleCueMatcher.shouldEnqueueDomFallback("We are", "New distinct phrase", pendingQueueSize = 1))

        // Male vs female Google TTS voice classification
        assertEquals(SubtitleCueMatcher.VoiceGender.MALE, SubtitleCueMatcher.classifyVoiceGender("ru-ru-x-rud-local"))
        assertEquals(SubtitleCueMatcher.VoiceGender.MALE, SubtitleCueMatcher.classifyVoiceGender("ru-ru-x-ruf-local"))
        assertEquals(SubtitleCueMatcher.VoiceGender.FEMALE, SubtitleCueMatcher.classifyVoiceGender("ru-ru-x-dfc-local"))
        assertEquals(SubtitleCueMatcher.VoiceGender.FEMALE, SubtitleCueMatcher.classifyVoiceGender("ru-ru-x-ruc-local"))
    }

    @Test
    fun apkPushInstallerReportsHonestPlanAndReconcilesState() {
        val noPerm = ApkPushInstaller.resolveInstallPlan(
            installRequested = true,
            canRequestInstalls = false,
            appInForeground = true,
            notificationsEnabled = true,
            targetVersionName = "0.17.10",
            targetVersionCode = 72L,
            currentVersionCode = 70L
        )
        assertEquals("awaiting_permission", noPerm.status)
        assertFalse(noPerm.installerLaunched)
        assertFalse(noPerm.shouldOpenInstallerNow)
        assertTrue(noPerm.shouldPostNotification)
        assertEquals("unknown_sources_permission_required", noPerm.reason)

        val bgWithNotif = ApkPushInstaller.resolveInstallPlan(
            installRequested = true,
            canRequestInstalls = true,
            appInForeground = false,
            notificationsEnabled = true,
            targetVersionName = "0.17.10",
            targetVersionCode = 72L,
            currentVersionCode = 70L
        )
        assertEquals("pending_user_confirmation", bgWithNotif.status)
        assertFalse(bgWithNotif.installerLaunched)
        assertFalse(bgWithNotif.shouldOpenInstallerNow)
        assertTrue(bgWithNotif.shouldPostNotification)
        assertEquals("app_in_background_notification_posted", bgWithNotif.reason)

        val bgNoNotif = ApkPushInstaller.resolveInstallPlan(
            installRequested = true,
            canRequestInstalls = true,
            appInForeground = false,
            notificationsEnabled = false,
            targetVersionName = "0.17.10",
            targetVersionCode = 72L,
            currentVersionCode = 70L
        )
        assertEquals("app_in_background_notifications_disabled", bgNoNotif.reason)
        assertFalse(bgNoNotif.installerLaunched)

        val fgReady = ApkPushInstaller.resolveInstallPlan(
            installRequested = true,
            canRequestInstalls = true,
            appInForeground = true,
            notificationsEnabled = true,
            targetVersionName = "0.17.10",
            targetVersionCode = 72L,
            currentVersionCode = 70L
        )
        assertEquals("installer_opened", fgReady.status)
        assertTrue(fgReady.installerLaunched)
        assertTrue(fgReady.shouldOpenInstallerNow)

        val installed = ApkPushInstaller.reconcilePersistedState(
            savedStatus = "pending_user_confirmation",
            savedReason = "app_in_background_notification_posted",
            savedMessage = "pending",
            pendingVersionCode = 72L,
            pendingVersionName = "0.17.10",
            currentVersionCode = 72L,
            stagedFileExists = true
        )
        assertEquals("installed", installed.status)
        assertTrue(installed.verifiedInstalled)
        assertEquals("version_code_reached", installed.reason)

        val missing = ApkPushInstaller.reconcilePersistedState(
            savedStatus = "pending_user_confirmation",
            savedReason = "app_in_background_notification_posted",
            savedMessage = "pending",
            pendingVersionCode = 72L,
            pendingVersionName = "0.17.10",
            currentVersionCode = 70L,
            stagedFileExists = false
        )
        assertEquals("expired_or_missing", missing.status)
        assertFalse(missing.verifiedInstalled)
    }

    @Test
    fun ipInfoHelperParsesLiveResponsesAndFormatsBadges() {
        assertEquals("🇵🇹", IpInfoHelper.countryCodeToFlag("PT"))
        assertEquals("🇷🇺", IpInfoHelper.countryCodeToFlag("ru"))
        assertEquals("🌐", IpInfoHelper.countryCodeToFlag("invalid"))

        val whoJson = """{"ip":"50.7.43.34","success":true,"country":"Portugal","country_code":"PT","city":"Loures","connection":{"isp":"FDCservers.net"}}"""
        val s1 = IpInfoHelper.parseIpWhoIs(whoJson, nowMs = 1000L)
        assertTrue(s1 != null)
        assertEquals("PT", s1!!.countryCode)
        assertEquals("50.7.43.34", s1.ip)
        assertEquals("FDCservers.net", s1.isp)
        assertEquals("🇵🇹 PT 50.7.43.34", IpInfoHelper.formatCompactBadge(s1, isDirectBypass = false, ruProtectionKnownOn = true, fetchError = null))
        assertEquals("🇷🇺 RU · прямо", IpInfoHelper.formatCompactBadge(s1, isDirectBypass = true, ruProtectionKnownOn = true, fetchError = null))
        assertEquals("🌐 IP: ?", IpInfoHelper.formatCompactBadge(null, isDirectBypass = false, ruProtectionKnownOn = false, fetchError = "timeout"))

        val apiJson = """{"status":"success","country":"Germany","countryCode":"DE","city":"Frankfurt","isp":"Hetzner","query":"1.2.3.4"}"""
        val s2 = IpInfoHelper.parseIpApi(apiJson, nowMs = 2000L)
        assertTrue(s2 != null)
        assertEquals("DE", s2!!.countryCode)
        assertEquals("1.2.3.4", s2.ip)
    }

    @Test
    fun markdownFormatterCleansThinkingAndParsesTablesAndChapters() {
        val streaming = "<think>размышляю над транскриптом"
        val cleanedStreaming = MarkdownFormatter.cleanAiDisplayText(streaming)
        assertFalse(cleanedStreaming.contains("<think>"))
        assertTrue(cleanedStreaming.contains("формирует ответ"))

        val done = """
            <think>черновик</think>
            ## Ключевые выводы
            #### Детализация
            1. *Первый* важный тезис [01:25]
            2. Второй тезис на [04:10](https://youtu.be/abc?t=250)

            | Тема | Время | Суть |
            | --- | --- | --- |
            | Введение | 00:30 | Постановка задачи |
            | Итоги | 08:15 | Главный вывод |
        """.trimIndent()
        val cleanedDone = MarkdownFormatter.cleanAiDisplayText(done)
        assertFalse(cleanedDone.contains("черновик"))
        assertTrue(cleanedDone.contains("## Ключевые выводы"))

        val (headers, rows) = MarkdownFormatter.simplifyTableLines(
            listOf(
                "| Тема | Время | Суть |",
                "| --- | :---: | ---: |",
                "| Введение | 00:30 | Постановка задачи |",
                "| Итоги | 08:15 | Главный вывод |"
            )
        )
        assertEquals(listOf("Тема", "Время", "Суть"), headers)
        assertEquals(2, rows.size)
        assertEquals(listOf("Введение", "00:30", "Постановка задачи"), rows[0])

        val chapters = MarkdownFormatter.extractChapters(done)
        assertTrue(chapters.any { it.seconds == 85 && it.timestamp == "01:25" })
        assertTrue(chapters.any { it.seconds == 250 && it.timestamp == "04:10" })
        assertTrue(chapters.any { it.seconds == 30 && it.timestamp == "00:30" })
    }

    @Test
    fun webViewNetworkHelperTreatsActiveVpnOrInternetAsOnline() {
        assertFalse(
            WebViewNetworkHelper.shouldTreatNetworkAsOnline(
                hasValidatedInternet = false,
                hasInternetCapability = false,
                hasVpnTransport = false,
                hasLegacyConnected = false
            )
        )
        assertTrue(
            WebViewNetworkHelper.shouldTreatNetworkAsOnline(
                hasValidatedInternet = false,
                hasInternetCapability = false,
                hasVpnTransport = true
            )
        )
        assertTrue(
            WebViewNetworkHelper.shouldTreatNetworkAsOnline(
                hasValidatedInternet = false,
                hasInternetCapability = true,
                hasVpnTransport = false
            )
        )
        assertTrue(
            WebViewNetworkHelper.shouldTreatNetworkAsOnline(
                hasValidatedInternet = true,
                hasInternetCapability = true,
                hasVpnTransport = false
            )
        )
        assertTrue(
            WebViewNetworkHelper.shouldTreatNetworkAsOnline(
                hasValidatedInternet = false,
                hasInternetCapability = false,
                hasVpnTransport = false,
                hasLegacyConnected = true
            )
        )
    }

    @Test
    fun watchProgressComputationClampsAndNormalizesCompletion() {
        assertEquals(0, NativeWebVideoPlayer.computeWatchProgressPercent(500L, 60_000L))
        assertEquals(0, NativeWebVideoPlayer.computeWatchProgressPercent(3_000L, 5_000L))
        assertEquals(50, NativeWebVideoPlayer.computeWatchProgressPercent(30_000L, 60_000L))
        assertEquals(100, NativeWebVideoPlayer.computeWatchProgressPercent(58_000L, 60_000L))
    }

    @Test
    fun buildFollowUpPromptOmitsTranscriptPayload() {
        val follow = PromptBuilder.buildFollowUpPrompt(PromptBuilder.DETAILED_SUMMARY_TASK)
        assertTrue(follow.contains("уже переданный", ignoreCase = true))
        assertTrue(follow.contains("тезис", ignoreCase = true))
        assertFalse(follow.contains("=== ТРАНСКРИПТ ==="))
    }

    @Test
    fun buildTranscriptPromptPlacesTranscriptBeforeTaskForPrefixCache() {
        val p1 = PromptBuilder.buildTranscriptPrompt("Video", "https://youtu.be/abc", "text body", PromptBuilder.FAST_TLDR_TASK)
        val p2 = PromptBuilder.buildTranscriptPrompt("Video", "https://youtu.be/abc", "text body", PromptBuilder.DETAILED_SUMMARY_TASK)
        val idxBody = p1.indexOf("=== ТРАНСКРИПТ ===")
        val idxTask = p1.indexOf("Задача:")
        assertTrue(idxBody in 0 until idxTask)
        val sharedPrefix = p1.substring(0, idxTask)
        assertTrue(p2.startsWith(sharedPrefix))
    }

    @Test
    fun directApiSessionTrackerReusesAndInvalidatesByScope() {
        val tracker = DirectApiClient.SessionTracker(maxSessions = 2, maxMessagesPerSession = 7)
        val url = "http://192.168.0.50:8080/v1"
        val model = "inkling-2-mini-iq3_s"

        assertFalse(tracker.canReuse("vid1", url, model))
        val first = tracker.buildRequestMessages("vid1", url, model, "transcript + tldr", newChat = false)
        assertEquals(2, first.size)
        tracker.commitTurn("vid1", url, model, "transcript + tldr", "short reply", newChat = true)
        assertTrue(tracker.canReuse("vid1", url, model))
        assertFalse(tracker.canReuse("vid1", url, "Qwen3.5-9B"))
        assertFalse(tracker.canReuse("vid1", "http://127.0.0.1:8080/v1", model))

        val follow = tracker.buildRequestMessages("vid1", url, model, "more detail", newChat = false)
        assertEquals(listOf("system", "user", "assistant", "user"), follow.map { it.role })
        assertEquals("transcript + tldr", follow[1].content)
        assertEquals("short reply", follow[2].content)
        assertEquals("more detail", follow[3].content)

        // Adding follow-ups beyond maxMessagesPerSession preserves [0..2] initial transcript turn
        for (i in 1..4) {
            tracker.commitTurn("vid1", url, model, "q$i", "a$i", newChat = false)
        }
        val trimmed = tracker.buildRequestMessages("vid1", url, model, "q_next", newChat = false)
        assertEquals("transcript + tldr", trimmed[1].content)
        assertEquals("short reply", trimmed[2].content)

        // LRU eviction after 3 distinct videos when maxSessions = 2
        tracker.commitTurn("vid2", url, model, "v2", "r2", newChat = true)
        tracker.commitTurn("vid3", url, model, "v3", "r3", newChat = true)
        assertFalse(tracker.canReuse("vid1", url, model))
        assertTrue(tracker.canReuse("vid2", url, model))
        assertTrue(tracker.canReuse("vid3", url, model))
    }

    @Test
    fun directApiClientCompleteSessionAppendsTurnsOnWire() {
        val capturedBodies = mutableListOf<org.json.JSONObject>()
        val http = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val buf = okio.Buffer()
                req.body?.writeTo(buf)
                capturedBodies.add(org.json.JSONObject(buf.readUtf8()))
                val reply = "Ответ №${capturedBodies.size}"
                val payload = org.json.JSONObject().put(
                    "choices",
                    org.json.JSONArray().put(
                        org.json.JSONObject().put(
                            "message",
                            org.json.JSONObject().put("content", reply)
                        )
                    )
                ).toString()
                okhttp3.Response.Builder()
                    .request(req)
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            .build()
        val baseUrl = "http://192.168.0.50:8080/v1"
        val client = DirectApiClient(http)
        kotlinx.coroutines.runBlocking {
            val r1 = client.completeSession("vidA", baseUrl, "", "inkling-2-mini-iq3_s", "PROMPT_WITH_TRANSCRIPT", newChat = true)
            assertEquals("Ответ №1", r1.getOrThrow())
            assertTrue(client.canReuseSession("vidA", baseUrl, "inkling-2-mini-iq3_s"))

            val r2 = client.completeSession("vidA", baseUrl, "", "inkling-2-mini-iq3_s", "FOLLOW_UP_ONLY", newChat = false)
            assertEquals("Ответ №2", r2.getOrThrow())
        }
        assertEquals(2, capturedBodies.size)
        val msgs1 = capturedBodies[0].getJSONArray("messages")
        val msgs2 = capturedBodies[1].getJSONArray("messages")
        assertEquals(2, msgs1.length())
        assertEquals(4, msgs2.length())
        assertEquals("PROMPT_WITH_TRANSCRIPT", msgs2.getJSONObject(1).getString("content"))
        assertEquals("Ответ №1", msgs2.getJSONObject(2).getString("content"))
        assertEquals("FOLLOW_UP_ONLY", msgs2.getJSONObject(3).getString("content"))
    }

    @Test
    fun parseEndScreenItemsExtractsVideosAndSkipsChannelsAndCurrentVideo() {
        val playerPayload = """
            {
              "endscreen": {
                "endscreenRenderer": {
                  "elements": [
                    {
                      "endscreenElementRenderer": {
                        "style": "CHANNEL",
                        "title": {"simpleText": "Channel Card"},
                        "endpoint": {"browseEndpoint": {"browseId": "UC123"}}
                      }
                    },
                    {
                      "endscreenElementRenderer": {
                        "style": "VIDEO",
                        "title": {"simpleText": "Self Video"},
                        "endpoint": {"watchEndpoint": {"videoId": "CUR_VID"}}
                      }
                    },
                    {
                      "endscreenElementRenderer": {
                        "style": "VIDEO",
                        "title": {"simpleText": "Следующий разбор"},
                        "metadata": {"simpleText": "120 тыс. просмотров"},
                        "thumbnailOverlays": [
                          {"thumbnailOverlayTimeStatusRenderer": {"text": {"simpleText": "12:34"}}}
                        ],
                        "image": {"thumbnails": [{"url": "https://i.ytimg.com/vi/REC_111111/hqdefault.jpg", "width": 336, "height": 188}]},
                        "endpoint": {"watchEndpoint": {"videoId": "REC_111111"}}
                      }
                    },
                    {
                      "endscreenElementRenderer": {
                        "style": "PLAYLIST",
                        "title": {"simpleText": "Плейлист курса"},
                        "metadata": {"simpleText": "Автор: Канал"},
                        "endpoint": {"watchEndpoint": {"videoId": "REC_222222", "playlistId": "PLxyz"}}
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val parsed = YouTubeFeedParser.parseEndScreenItems(playerPayload, currentVideoId = "CUR_VID")
        assertEquals(2, parsed.size)
        assertEquals("REC_111111", parsed[0].videoId)
        assertEquals("Следующий разбор", parsed[0].title)
        assertEquals("12:34", parsed[0].durationText)
        assertEquals("https://i.ytimg.com/vi/REC_111111/hqdefault.jpg", parsed[0].thumbnailUrl)
        assertEquals("REC_222222", parsed[1].videoId)
        assertEquals("Плейлист", parsed[1].channelName)

        val domPayload = """
            {
              "domCards": [
                {"videoId": "DOM_333333", "href": "/watch?v=DOM_333333", "title": "Лучшее для вас", "duration": "08:15", "meta": "YouTube", "thumb": "https://i.ytimg.com/vi/DOM_333333/hqdefault.jpg"}
              ],
              "endscreen": null
            }
        """.trimIndent()
        val domParsed = YouTubeFeedParser.parseEndScreenItems(domPayload, currentVideoId = "CUR_VID")
        assertEquals(1, domParsed.size)
        assertEquals("DOM_333333", domParsed[0].videoId)
        assertEquals("Лучшее для вас", domParsed[0].title)
        assertEquals("08:15", domParsed[0].durationText)
    }
}
