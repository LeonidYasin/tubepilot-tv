package com.tubepilot.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeYouTubeTest {

    @Test
    fun buildSapisidAuthHeaderFormatsSha1Hash() {
        val cookies = "PREF=tz=Europe.Moscow; SAPISID=test_sapisid_123; SID=abc"
        val auth = YouTubeInnerTubeClient.buildSapisidAuthHeader(cookies, nowSec = 1700000000L)
        assertNotNull(auth)
        assertTrue(auth!!.startsWith("SAPISIDHASH 1700000000_"))
        val hex = auth.substringAfter("_")
        assertEquals(40, hex.length)
        assertTrue(hex.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun buildSapisidAuthHeaderFallsBackToSecure3PApiSidAndReturnsNullWhenMissing() {
        val secureCookie = "__Secure-3PAPISID=sec_val_456; OTHER=1"
        val auth = YouTubeInnerTubeClient.buildSapisidAuthHeader(secureCookie, nowSec = 12345L)
        assertNotNull(auth)
        assertTrue(auth!!.startsWith("SAPISIDHASH 12345_"))
        assertNull(YouTubeInnerTubeClient.buildSapisidAuthHeader("PREF=1; VISITOR=2", nowSec = 12345L))
    }

    @Test
    fun extractConfigFromHtmlReadsKeyVisitorVersionAndLoginFlag() {
        val html = """
            <html><script>
            ytcfg.set({"INNERTUBE_API_KEY":"AIzaTestKey99","VISITOR_DATA":"CgtTestVis","INNERTUBE_CLIENT_VERSION":"2.20260101.00.00","LOGGED_IN":true});
            </script></html>
        """.trimIndent()
        val cfg = YouTubeInnerTubeClient.extractConfigFromHtml(html)
        assertEquals("AIzaTestKey99", cfg.apiKey)
        assertEquals("CgtTestVis", cfg.visitorData)
        assertEquals("2.20260101.00.00", cfg.clientVersion)
        assertTrue(cfg.loggedIn)
    }

    @Test
    fun extractBalancedJsonObjectHandlesNestedBracesAndEscapedQuotes() {
        val src = """prefix; var ytInitialData = {"a":1,"txt":"hello \"}\" world","nested":{"b":[1,2]}}; tail;"""
        val obj = YouTubeInnerTubeClient.extractBalancedJsonObject(src, "ytInitialData =")
        assertNotNull(obj)
        assertTrue(obj!!.startsWith("{\"a\":1"))
        assertTrue(obj.endsWith("}}"))
        assertNull(YouTubeInnerTubeClient.extractBalancedJsonObject(src, "missingMarker"))
    }

    @Test
    fun defaultSystemPlaylistsIncludeWatchLaterAndLiked() {
        val pls = YouTubeInnerTubeClient.defaultSystemPlaylists()
        val ids = pls.map { it.playlistId }
        assertTrue(ids.contains("WL"))
        assertTrue(ids.contains("LL"))
        assertTrue(pls.all { it.isSystem })
    }

    @Test
    fun parseFeedResponseParsesLockupAndLegacyRenderersAndContinuation() {
        val payload = """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "richGridRenderer": {
                          "contents": [
                            {
                              "richItemRenderer": {
                                "content": {
                                  "lockupViewModel": {
                                    "contentId": "dQw4w9WgXcQ",
                                    "contentType": "LOCKUP_CONTENT_TYPE_VIDEO",
                                    "metadata": {
                                      "lockupMetadataViewModel": {
                                        "title": { "content": "Modern Kotlin TV Video" },
                                        "metadata": {
                                          "contentMetadataViewModel": {
                                            "metadataRows": [
                                              { "metadataParts": [{ "text": { "content": "Android Dev" } }] },
                                              { "metadataParts": [{ "text": { "content": "120K views" } }, { "text": { "content": "2 days ago" } }] }
                                            ]
                                          }
                                        }
                                      }
                                    },
                                    "contentImage": {
                                      "thumbnailViewModel": {
                                        "image": { "sources": [{ "url": "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg" }] },
                                        "overlays": [
                                          { "thumbnailOverlayBadgeViewModel": { "thumbnailBadges": [{ "thumbnailBadgeViewModel": { "text": "14:22" } }] } }
                                        ]
                                      }
                                    }
                                  }
                                }
                              }
                            },
                            {
                              "richItemRenderer": {
                                "content": {
                                  "videoRenderer": {
                                    "videoId": "abc123XYZ00",
                                    "title": { "runs": [{ "text": "Kabbalah Lecture" }] },
                                    "ownerText": { "runs": [{ "text": "Prof Jiang" }] },
                                    "publishedTimeText": { "simpleText": "1 year ago" },
                                    "lengthText": { "simpleText": "42:10" }
                                  }
                                }
                              }
                            },
                            {
                              "continuationItemRenderer": {
                                "continuationEndpoint": {
                                  "continuationCommand": { "token": "NEXT_PAGE_TOK_1" }
                                }
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val page = YouTubeFeedParser.parseFeedResponse(payload)
        assertEquals(2, page.videos.size)
        assertEquals("dQw4w9WgXcQ", page.videos[0].videoId)
        assertEquals("Modern Kotlin TV Video", page.videos[0].title)
        assertEquals("Android Dev", page.videos[0].channelName)
        assertEquals("14:22", page.videos[0].durationText)
        assertEquals("abc123XYZ00", page.videos[1].videoId)
        assertEquals("Prof Jiang", page.videos[1].channelName)
        assertEquals("NEXT_PAGE_TOK_1", page.continuationToken)

        val filtered = YouTubeFeedParser.filterVideosByQuery(page.videos, "jiang kabbalah")
        assertEquals(1, filtered.size)
        assertEquals("abc123XYZ00", filtered[0].videoId)
    }

    @Test
    fun parseFeedResponseParsesPlaylistsAndFiltersByQuery() {
        val payload = """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "itemSectionRenderer": {
                              "contents": [{
                                "playlistRenderer": {
                                  "playlistId": "PL_MY_KOTLIN_01",
                                  "title": { "simpleText": "Лекции по философии" },
                                  "videoCountText": { "runs": [{ "text": "18 видео" }] },
                                  "shortBylineText": { "runs": [{ "text": "Leonid" }] }
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val page = YouTubeFeedParser.parseFeedResponse(payload)
        assertEquals(1, page.playlists.size)
        assertEquals("PL_MY_KOTLIN_01", page.playlists[0].playlistId)
        assertEquals("VLPL_MY_KOTLIN_01", page.playlists[0].browseId)
        assertEquals(1, YouTubeFeedParser.filterPlaylistsByQuery(page.playlists, "философии").size)
        assertEquals(0, YouTubeFeedParser.filterPlaylistsByQuery(page.playlists, "кулинария").size)
    }

    @Test
    fun parseWatchNextAndCommentsExtractsDescriptionRelatedAndComments() {
        val nextJson = """
            {
              "contents": {
                "twoColumnWatchNextResults": {
                  "results": {
                    "results": {
                      "contents": [
                        {
                          "videoPrimaryInfoRenderer": {
                            "title": { "runs": [{ "text": "Main Lecture Title" }] },
                            "viewCount": { "videoViewCountRenderer": { "viewCount": { "simpleText": "95K views" } } }
                          }
                        },
                        {
                          "videoSecondaryInfoRenderer": {
                            "owner": { "videoOwnerRenderer": { "title": { "runs": [{ "text": "Deep Channel" }] } } },
                            "attributedDescription": { "content": "Detailed course notes line 1\nLine 2" }
                          }
                        },
                        {
                          "itemSectionRenderer": {
                            "sectionIdentifier": "comment-item-section",
                            "contents": [
                              {
                                "continuationItemRenderer": {
                                  "continuationEndpoint": {
                                    "continuationCommand": { "token": "COMMENTS_CONT_XYZ" }
                                  }
                                }
                              }
                            ]
                          }
                        }
                      ]
                    }
                  },
                  "secondaryResults": {
                    "secondaryResults": {
                      "results": [
                        {
                          "compactVideoRenderer": {
                            "videoId": "rel_vid_777",
                            "title": { "simpleText": "Related Video 1" },
                            "shortBylineText": { "runs": [{ "text": "Related Channel" }] },
                            "lengthText": { "simpleText": "08:15" }
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val meta = YouTubeFeedParser.parseWatchNext("mainVid1", nextJson)
        assertEquals("Main Lecture Title", meta.title)
        assertEquals("Deep Channel", meta.channelName)
        assertTrue(meta.description.contains("Detailed course notes"))
        assertEquals("COMMENTS_CONT_XYZ", meta.commentsContinuation)
        assertEquals(1, meta.relatedVideos.size)
        assertEquals("rel_vid_777", meta.relatedVideos[0].videoId)

        val commentsJson = """
            {
              "frameworkUpdates": {
                "entityBatchUpdate": {
                  "mutations": [
                    {
                      "payload": {
                        "commentEntityPayload": {
                          "properties": {
                            "content": { "content": "Отличный разбор темы!" },
                            "publishedTime": "3 days ago"
                          },
                          "author": { "displayName": "@viewer1" },
                          "toolbar": { "likeCountLiked": "42" }
                        }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val cmPage = YouTubeFeedParser.parseComments(commentsJson)
        assertEquals(1, cmPage.items.size)
        assertEquals("@viewer1", cmPage.items[0].author)
        assertEquals("Отличный разбор темы!", cmPage.items[0].text)
        assertEquals("42", cmPage.items[0].likesText)
    }

    @Test
    fun transcriptClientParsesTracksPicksPreferredAndParsesJson3Cues() {
        val playerJson = """
            {
              "videoDetails": { "title": "Quantum History" },
              "captions": {
                "playerCaptionsTracklistRenderer": {
                  "captionTracks": [
                    { "baseUrl": "https://yt/cap?lang=en", "languageCode": "en", "kind": "asr" },
                    { "baseUrl": "https://yt/cap?lang=ru&kind=asr", "languageCode": "ru", "kind": "asr" },
                    { "baseUrl": "https://yt/cap?lang=ru", "languageCode": "ru" }
                  ]
                }
              }
            }
        """.trimIndent()

        val (title, tracks) = YouTubeTranscriptClient.parseTracksFromPlayerJson(playerJson)
        assertEquals("Quantum History", title)
        assertEquals(3, tracks.size)

        val pickedRu = YouTubeTranscriptClient.pickBestTrack(tracks, "ru")
        assertNotNull(pickedRu)
        assertEquals("ru", pickedRu!!.langCode)
        assertFalse(pickedRu.isAutoGenerated)

        val json3 = """
            {
              "events": [
                { "tStartMs": 1200, "dDurationMs": 2000, "segs": [{ "utf8": "Привет " }, { "utf8": "мир!" }] },
                { "tStartMs": 65000, "dDurationMs": 2500, "segs": [{ "utf8": "Вторая реплика." }] }
              ]
            }
        """.trimIndent()
        val cues = YouTubeTranscriptClient.parseJson3TimedCues(json3)
        assertEquals(2, cues.size)
        assertEquals("Привет мир!", cues[0].text)
        val formatted = YouTubeTranscriptClient.formatCuesAsText(cues, includeTimestamps = true)
        assertTrue(formatted.contains("[00:01] Привет мир!"))
        assertTrue(formatted.contains("[01:05] Вторая реплика."))
    }

    @Test
    fun parseFeedResponseExtractsWatchProgressFromLegacyAndLockupCards() {
        val payload = """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "richGridRenderer": {
                          "contents": [
                            {
                              "richItemRenderer": {
                                "content": {
                                  "lockupViewModel": {
                                    "contentId": "vidLockup11",
                                    "contentType": "LOCKUP_CONTENT_TYPE_VIDEO",
                                    "metadata": { "lockupMetadataViewModel": { "title": { "content": "Watched Lockup" } } },
                                    "contentImage": {
                                      "thumbnailViewModel": {
                                        "overlays": [
                                          { "thumbnailBottomOverlayViewModel": { "progressBar": { "thumbnailOverlayProgressBarViewModel": { "startPercent": 67 } } } }
                                        ]
                                      }
                                    }
                                  }
                                }
                              }
                            },
                            {
                              "richItemRenderer": {
                                "content": {
                                  "videoRenderer": {
                                    "videoId": "vidLegacy22",
                                    "title": { "simpleText": "Watched Legacy" },
                                    "thumbnailOverlays": [
                                      { "thumbnailOverlayResumePlaybackProgressRenderer": { "percentDurationWatched": 42 } }
                                    ]
                                  }
                                }
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()

        val page = YouTubeFeedParser.parseFeedResponse(payload)
        assertEquals(2, page.videos.size)
        assertEquals(67, page.videos[0].watchProgressPercent)
        assertEquals(42, page.videos[1].watchProgressPercent)
    }

    @Test
    fun parseWatchNextExtractsChaptersAndHeatmapAndMatchesPosition() {
        val nextJson = """
            {
              "playerOverlays": {
                "playerOverlayRenderer": {
                  "decoratedPlayerBarRenderer": {
                    "playerBar": {
                      "multiMarkersPlayerBarRenderer": {
                        "markersMap": [
                          {
                            "key": "DESCRIPTION_CHAPTERS",
                            "value": {
                              "chapters": [
                                { "chapterRenderer": { "title": { "simpleText": "Введение" }, "timeRangeStartMillis": 0, "thumbnail": { "thumbnails": [{ "url": "https://i.ytimg.com/vi/chHeat1/ch0.jpg", "width": 168, "height": 94 }] } } },
                                { "chapterRenderer": { "title": { "simpleText": "Главная идея" }, "timeRangeStartMillis": 90000, "thumbnail": { "thumbnails": [{ "url": "https://i.ytimg.com/vi/chHeat1/ch1.jpg", "width": 336, "height": 188 }] } } },
                                { "chapterRenderer": { "title": { "simpleText": "Выводы" }, "timeRangeStartMillis": 210000 } }
                              ]
                            }
                          }
                        ]
                      }
                    }
                  }
                }
              },
              "frameworkUpdates": {
                "entityBatchUpdate": {
                  "mutations": [
                    {
                      "payload": {
                        "macroMarkersListEntity": {
                          "markersList": {
                            "markerType": "MARKER_TYPE_HEATMAP",
                            "markers": [
                              { "startMillis": "0", "durationMillis": "10000", "intensityScoreNormalized": 0.25 },
                              { "startMillis": "90000", "durationMillis": "10000", "intensityScoreNormalized": 0.92 }
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val meta = YouTubeFeedParser.parseWatchNext("chHeat1", nextJson)
        assertEquals(3, meta.chapters.size)
        assertEquals("Главная идея", meta.chapters[1].title)
        assertEquals(90_000L, meta.chapters[1].startMs)
        assertEquals("https://i.ytimg.com/vi/chHeat1/ch1.jpg", meta.chapters[1].thumbnailUrl)
        assertEquals(2, meta.heatmap.size)
        assertEquals(0.92f, meta.heatmap[1].intensity, 0.001f)

        val segs = YouTubeSeekBar.buildChapterSegments(meta.chapters, 300_000L)
        assertEquals(3, segs.size)
        assertEquals(0f, segs[0].startFrac, 0.001f)
        assertEquals(0.3f, segs[0].endFrac, 0.001f)
        assertEquals(0.3f, segs[1].startFrac, 0.001f)
        assertEquals(0.7f, segs[1].endFrac, 0.001f)
        assertEquals(1.0f, segs[2].endFrac, 0.001f)

        val ch = YouTubeFeedParser.findActiveChapter(meta.chapters, 125_000L)
        assertNotNull(ch)
        assertEquals(1, ch!!.first)
        assertEquals("Главная идея", ch.second.title)

        val intensity = YouTubeFeedParser.findHeatmapIntensity(meta.heatmap, 94_000L)
        assertNotNull(intensity)
        assertEquals(0.92f, intensity!!, 0.001f)
    }

    @Test
    fun outerViewportGuardPreventsYoutubePipPauseOnSplitScreen() {
        val js = NativeWebVideoPlayer.OUTER_VIEWPORT_GUARD_JS
        assertTrue(js.contains("outerWidth"))
        assertTrue(js.contains("outerHeight"))
        assertTrue(js.contains("screen.width"))
        assertTrue(js.contains("screen.height"))
    }

    @Test
    fun parseFeedResponseSupportsTvHtml5TileRenderer() {
        val json = """
            {
              "contents": {
                "tvBrowseRenderer": {
                  "content": {
                    "tvSurfaceContentRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "shelfRenderer": {
                              "content": {
                                "horizontalListRenderer": {
                                  "items": [{
                                    "tileRenderer": {
                                      "contentId": "tvTile12345",
                                      "contentType": "TILE_CONTENT_TYPE_VIDEO",
                                      "header": {
                                        "tileHeaderRenderer": {
                                          "thumbnail": { "thumbnails": [{ "url": "https://i.ytimg.com/vi/tvTile12345/hqdefault.jpg", "width": 480 }] },
                                          "thumbnailOverlays": [{
                                            "thumbnailOverlayTimeStatusRenderer": { "text": { "simpleText": "14:20" } }
                                          }]
                                        }
                                      },
                                      "metadata": {
                                        "tileMetadataRenderer": {
                                          "title": { "simpleText": "TV Recommendation Item" },
                                          "lines": [
                                            { "lineRenderer": { "items": [{ "lineItemRenderer": { "text": { "simpleText": "TV Channel" } } }] } },
                                            { "lineRenderer": { "items": [{ "lineItemRenderer": { "text": { "simpleText": "120K views" } } }] } }
                                          ]
                                        }
                                      },
                                      "onSelectCommand": { "watchEndpoint": { "videoId": "tvTile12345" } }
                                    }
                                  }]
                                }
                              }
                            }
                          }]
                        }
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val page = YouTubeFeedParser.parseFeedResponse(json)
        assertEquals(1, page.videos.size)
        assertEquals("tvTile12345", page.videos[0].videoId)
        assertEquals("TV Recommendation Item", page.videos[0].title)
        assertEquals("TV Channel", page.videos[0].channelName)
        assertEquals("14:20", page.videos[0].durationText)
    }

    @Test
    fun mergeFreshFeedVideosPrioritizesUnseenCardsAndDeduplicates() {
        fun vid(id: String) = YouTubeFeedParser.NativeVideoItem(
            videoId = id,
            title = "Video $id",
            channelName = "Ch",
            metaText = "",
            durationText = "",
            thumbnailUrl = ""
        )
        val merged = YouTubeInnerTubeClient.mergeFreshFeedVideos(
            primary = listOf(vid("v1"), vid("v2"), vid("v3")),
            supplementary = listOf(vid("v2"), vid("v4"), vid("v5")),
            avoidIds = setOf("v1", "v2")
        )
        assertEquals(listOf("v4", "v5", "v3", "v2", "v1"), merged.map { it.videoId })
    }

    @Test
    fun cursorShouldExitToTopToolbarOnlyOnFreshUpAtTopEdge() {
        assertTrue(
            CursorOverlayView.shouldExitToTopToolbar(
                keyCode = android.view.KeyEvent.KEYCODE_DPAD_UP,
                action = android.view.KeyEvent.ACTION_DOWN,
                repeatCount = 0,
                isDragging = false,
                cursorY = 4f,
                density = 2f
            )
        )
        assertFalse(
            CursorOverlayView.shouldExitToTopToolbar(
                keyCode = android.view.KeyEvent.KEYCODE_DPAD_UP,
                action = android.view.KeyEvent.ACTION_DOWN,
                repeatCount = 0,
                isDragging = true,
                cursorY = 4f,
                density = 2f
            )
        )
        assertFalse(
            CursorOverlayView.shouldExitToTopToolbar(
                keyCode = android.view.KeyEvent.KEYCODE_DPAD_UP,
                action = android.view.KeyEvent.ACTION_DOWN,
                repeatCount = 0,
                isDragging = false,
                cursorY = 120f,
                density = 2f
            )
        )
    }

    @Test
    fun shownVideosCodecDeduplicatesKeepsNewestOrderAndRespectsLimit() {
        fun vid(id: String, title: String, channel: String = "Channel $id") = YouTubeFeedParser.NativeVideoItem(
            videoId = id,
            title = title,
            channelName = channel,
            metaText = "10K views",
            durationText = "05:00",
            thumbnailUrl = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
        )

        val firstJson = ShownVideosCodec.mergeAndEncode(
            existingJson = "",
            incoming = listOf(vid("a1", "Alpha Video"), vid("b2", "Beta Video")),
            sourceLabel = "Главная",
            nowMs = 1_700_000_000_000L,
            limit = 3
        )
        val secondJson = ShownVideosCodec.mergeAndEncode(
            existingJson = firstJson,
            incoming = listOf(vid("c3", "Gamma Release"), vid("a1", "Alpha Video Updated", "")),
            sourceLabel = "Подписки",
            nowMs = 1_700_000_060_000L,
            limit = 3
        )
        val decoded = ShownVideosCodec.decodeToVideoItems(secondJson)
        assertEquals(listOf("c3", "a1", "b2"), decoded.map { it.videoId })
        assertEquals("Channel a1", decoded[1].channelName)
        assertTrue(decoded[0].metaText.contains("Подписки"))
        assertTrue(decoded[2].metaText.contains("Главная"))
        assertEquals(1, YouTubeFeedParser.filterVideosByQuery(decoded, "gamma подписки").size)

        val cappedJson = ShownVideosCodec.mergeAndEncode(
            existingJson = secondJson,
            incoming = listOf(vid("d4", "Delta"), vid("e5", "Epsilon")),
            sourceLabel = "Поиск",
            nowMs = 1_700_000_120_000L,
            limit = 3
        )
        assertEquals(3, ShownVideosCodec.count(cappedJson))
        assertEquals(listOf("d4", "e5", "c3"), ShownVideosCodec.decodeToVideoItems(cappedJson).map { it.videoId })
    }

    @Test
    fun formatBufferSummaryFormatsSpeedBufferAheadAndDropRate() {
        assertEquals("--", NativeWebVideoPlayer.formatSpeed(0))
        assertEquals("750 кбит/с", NativeWebVideoPlayer.formatSpeed(750))
        assertEquals("5.7 Мбит/с", NativeWebVideoPlayer.formatSpeed(5700))

        val normal = NativeWebVideoPlayer.formatBufferSummary(
            durMs = 200_000L,
            posMs = 50_000L,
            bufferedMs = 100_000L,
            speedKbps = 5700L,
            dropped = 10L,
            total = 1000L,
            preloadSec = 10,
            buffering = false,
            holding = false
        )
        assertTrue(normal.contains("+50с (25% вперёд)"))
        assertTrue(normal.contains("5.7 Мбит/с"))
        assertTrue(normal.contains("Цель: 10с"))
        assertFalse(normal.contains("пропуски"))

        val highDrop = NativeWebVideoPlayer.formatBufferSummary(
            durMs = 200_000L,
            posMs = 50_000L,
            bufferedMs = 52_000L,
            speedKbps = 800L,
            dropped = 170L,
            total = 1000L,
            preloadSec = 30,
            buffering = true,
            holding = false
        )
        assertTrue(highDrop.contains("⏳ Буферизация"))
        assertTrue(highDrop.contains("800 кбит/с"))
        assertTrue(highDrop.contains("пропуски 17%"))
    }

    @Test
    fun pickFreshReplacementVideosDropsSeenTailWhenEnoughFreshVideosArrive() {
        fun vid(id: String) = YouTubeFeedParser.NativeVideoItem(
            videoId = id,
            title = "Video $id",
            channelName = "Ch",
            metaText = "",
            durationText = "03:00",
            thumbnailUrl = ""
        )
        val oldHome = listOf(vid("o1"), vid("o2"), vid("o3"))
        val freshPage = listOf(vid("o1"), vid("n1"), vid("n2"), vid("n3"), vid("n4"), vid("n5"), vid("n6"))
        val replaced = YouTubeInnerTubeClient.pickFreshReplacementVideos(
            primary = oldHome,
            supplementary = freshPage,
            avoidIds = setOf("o1", "o2", "o3"),
            minFreshCount = 6
        )
        assertEquals(listOf("n1", "n2", "n3", "n4", "n5", "n6"), replaced.map { it.videoId })
        assertTrue(replaced.none { it.videoId in setOf("o1", "o2", "o3") })
    }

    @Test
    fun actualResolutionLabelAndButtonReflectTrueDecodedDimensions() {
        assertEquals("", NativeWebVideoPlayer.formatActualResolutionLabel(0, 0))
        assertEquals("480p", NativeWebVideoPlayer.formatActualResolutionLabel(854, 480))
        assertEquals("1080p", NativeWebVideoPlayer.formatActualResolutionLabel(1920, 800))
        assertEquals("720p", NativeWebVideoPlayer.formatActualResolutionLabel(1280, 720))
        assertEquals("📺 480p→1080p", NativeWebVideoPlayer.formatQualityButtonLabel(854, 480, "hd1080"))
        assertEquals("📺 1080p", NativeWebVideoPlayer.formatQualityButtonLabel(1920, 1080, "hd1080"))
        assertEquals("📺 720p", NativeWebVideoPlayer.formatQualityButtonLabel(1280, 720, "auto"))
        assertEquals("📺 1080p", NativeWebVideoPlayer.formatQualityButtonLabel(0, 0, "hd1080"))
    }

    @Test
    fun adaptiveSeekStepAndSideBufferSummaryBehaveAccurately() {
        assertEquals(5_000L, NativeWebVideoPlayer.computeAdaptiveSeekStepMs(1, 3_600_000L))
        assertEquals(5_000L, NativeWebVideoPlayer.computeAdaptiveSeekStepMs(2, 3_600_000L))
        assertEquals(10_000L, NativeWebVideoPlayer.computeAdaptiveSeekStepMs(3, 3_600_000L))
        assertEquals(20_000L, NativeWebVideoPlayer.computeAdaptiveSeekStepMs(7, 3_600_000L))
        assertEquals(45_000L, NativeWebVideoPlayer.computeAdaptiveSeekStepMs(12, 3_600_000L))
        assertEquals(30_000L, NativeWebVideoPlayer.computeAdaptiveSeekStepMs(12, 600_000L))

        val hud = NativeWebVideoPlayer.formatBufferSideSummary(
            durMs = 1_000_000L,
            posMs = 100_000L,
            bufferedMs = 340_000L,
            speedKbps = 8_700L,
            dropped = 30L,
            total = 2_000L,
            width = 960,
            height = 352,
            audioBoostDb = 11.4f,
            dspActive = true,
            buffering = false
        )
        assertTrue(hud.contains("📥 Буфер +240с (24%)"))
        assertTrue(hud.contains("↓ 8.7 Мбит/с"))
        assertTrue(hud.contains("📺 480p"))
        assertTrue(hud.contains("📢 Речь +11.4 дБ"))
    }

    @Test
    fun subtitleCustomizationBuildsAccurateWorldStandardCssAndColors() {
        val defaultCss = NativeWebVideoPlayer.buildDomCaptionCss(
            style = NativeWebVideoPlayer.SubtitleStyleSpec(),
            isFullscreen = true,
            controlsVisible = false,
            wantOn = true
        )
        assertTrue(defaultCss.contains("bottom: 1.5% !important"))
        assertTrue(defaultCss.contains("color: #FFFFFF !important"))
        assertTrue(defaultCss.contains("background-color: transparent !important"))

        val yellowShadowTopCss = NativeWebVideoPlayer.buildDomCaptionCss(
            style = NativeWebVideoPlayer.SubtitleStyleSpec(
                position = "top",
                scalePercent = 145,
                textColorKey = "yellow",
                fontKey = "condensed",
                bgKey = "shadow"
            ),
            isFullscreen = false,
            controlsVisible = true,
            wantOn = true
        )
        assertTrue(yellowShadowTopCss.contains("top: 8px !important"))
        assertTrue(yellowShadowTopCss.contains("#FACC15"))
        assertTrue(yellowShadowTopCss.contains("Roboto Condensed"))
        assertTrue(yellowShadowTopCss.contains("background-color: transparent !important"))
        assertTrue(yellowShadowTopCss.contains("text-align: left !important"))

        val hiddenDomCss = NativeWebVideoPlayer.buildDomCaptionCss(
            style = NativeWebVideoPlayer.SubtitleStyleSpec(),
            isFullscreen = true,
            controlsVisible = false,
            wantOn = false
        )
        assertTrue(hiddenDomCss.contains("display: none !important"))
    }

    @Test
    fun displaySubtitleCuesKeepWholeSentencesInBalancedTwoLines() {
        val raw = listOf(
            SubtitleCueMatcher.CueSegment(1000L, 4200L, "стоит проверять. Если вы, как скот в стойле, будете принимать всё на веру, то проиграете.")
        )
        val display = SubtitleCueMatcher.buildDisplayCues(raw, maxBlockChars = 112)
        assertEquals(2, display.size)
        assertEquals("стоит проверять.", display[0].text)
        assertTrue(display[1].text.startsWith("Если вы, как скот"))
        assertTrue(display[1].text.contains("\n"))
        assertTrue(display[1].text.endsWith("то проиграете."))
        // Ensure first line does not end with a dangling preposition like " в"
        val line1 = display[1].text.substringBefore("\n")
        assertFalse(line1.endsWith(" в"))
    }

    @Test
    fun openRouterFreeSelectorRanksStrongestModelsAndTriggersFailover() {
        assertTrue(OpenRouterFreeSelector.shouldUseAutoBestFree("https://openrouter.ai/api/v1", "auto:free", false))
        assertTrue(OpenRouterFreeSelector.shouldUseAutoBestFree("https://openrouter.ai/api/v1", "qwen/qwen3-32b", true))
        assertFalse(OpenRouterFreeSelector.shouldUseAutoBestFree("http://192.168.0.50:8080/v1", "auto:free", true))

        val payload = """
            {
              "data": [
                {"id": "openrouter/free", "context_length": 200000, "supported_parameters": ["tools"], "pricing": {"prompt": "0", "completion": "0"}},
                {"id": "qwen/qwen3-235b-a22b:free", "context_length": 131072, "supported_parameters": ["tools"], "pricing": {"prompt": "0", "completion": "0"}},
                {"id": "meta-llama/llama-3.2-3b-instruct:free", "context_length": 131072, "pricing": {"prompt": "0", "completion": "0"}},
                {"id": "openai/gpt-4o", "context_length": 128000, "pricing": {"prompt": "0.000005", "completion": "0.000015"}}
              ]
            }
        """.trimIndent()
        val ranked = OpenRouterFreeSelector.rankFreeModelsFromJson(payload)
        assertEquals(3, ranked.size)
        assertEquals("qwen/qwen3-235b-a22b:free", ranked.first().id)
        assertEquals("openrouter/free", ranked.last().id)

        assertTrue(OpenRouterFreeSelector.isFailoverableError("HTTP 429 rate limited"))
        assertTrue(OpenRouterFreeSelector.isFailoverableError("HTTP 503 service unavailable"))
        assertTrue(OpenRouterFreeSelector.isFailoverableError("timeout waiting stream"))
        assertFalse(OpenRouterFreeSelector.isFailoverableError("HTTP 401 unauthorized invalid api key"))
    }

    @Test
    fun captionCatalogExtractsTracksAndTranslationLanguages() {
        val playerJson = """
            {
              "captions": {
                "playerCaptionsTracklistRenderer": {
                  "captionTracks": [
                    {"baseUrl": "https://www.youtube.com/api/timedtext?v=abc&lang=en", "name": {"simpleText": "English (auto-generated)"}, "languageCode": "en", "kind": "asr", "isTranslatable": true}
                  ],
                  "translationLanguages": [
                    {"languageCode": "ru", "languageName": {"simpleText": "Русский"}},
                    {"languageCode": "de", "languageName": {"simpleText": "Deutsch"}}
                  ]
                }
              }
            }
        """.trimIndent()
        val (_, catalog) = YouTubeTranscriptClient.parseCatalogFromPlayerJson(playerJson, "ios")
        assertEquals(1, catalog.tracks.size)
        assertEquals("en", catalog.tracks[0].langCode)
        assertTrue(catalog.tracks[0].isAutoGenerated)
        assertEquals(2, catalog.translationLanguages.size)
        assertEquals("ru", catalog.translationLanguages[0].langCode)
        assertEquals("Русский", catalog.translationLanguages[0].langName)
    }

    @Test
    fun directApiSseDeltaParsesContentAndReasoningFallback() {
        val delta = DirectApiClient.parseSseDelta("""data: {"choices":[{"delta":{"content":"Привет "}}]}""")!!
        assertEquals("Привет ", delta.first)
        assertEquals("", delta.second)

        val thinkDelta = DirectApiClient.parseSseDelta("""data: {"choices":[{"delta":{"reasoning":"шаг 1"}}]}""")!!
        assertEquals("", thinkDelta.first)
        assertEquals("шаг 1", thinkDelta.second)

        val msgFallback = DirectApiClient.parseSseDelta("""data: {"choices":[{"message":{"content":"Итог"}}]}""")!!
        assertEquals("Итог", msgFallback.first)
    }

    @Test
    fun cloudSttDetectsUncaptionedGapsAndParsesWhisperAndTimestampedReplies() {
        val cues = listOf(
            SubtitleCueMatcher.CueSegment(1_000L, 4_000L, "Первая фраза"),
            SubtitleCueMatcher.CueSegment(35_000L, 38_000L, "После долгой паузы")
        )
        val gaps = CloudSttClient.findUncaptionedGaps(cues, durationMs = 40_000L, minGapMs = 12_000L)
        assertEquals(1, gaps.size)
        assertEquals(4_000L, gaps[0].startMs)
        assertEquals(35_000L, gaps[0].endMs)

        val whisperJson = """
            {"segments":[
              {"start": 1.2, "end": 4.5, "text": "Professor explains the concept."},
              {"start": 4.6, "end": 8.0, "text": "Without server captions."}
            ]}
        """.trimIndent()
        val parsedWhisper = CloudSttClient.parseWhisperVerboseJson(whisperJson, offsetMs = 3_180_000L, fallbackEndMs = 3_300_000L)
        assertEquals(2, parsedWhisper.size)
        assertEquals(3_181_200L, parsedWhisper[0].startMs)
        assertTrue(parsedWhisper[1].text.contains("Without server captions"))

        val reply = "[00:05] Добро пожаловать\n[00:12] Продолжаем лекцию"
        val parsedLines = CloudSttClient.parseTimestampedSttReply(reply, offsetMs = 60_000L, gapDurationMs = 30_000L)
        assertEquals(2, parsedLines.size)
        assertEquals(65_000L, parsedLines[0].startMs)
        assertEquals(72_000L, parsedLines[1].startMs)
    }

    @Test
    fun promptBuilderNeverClipsDefaultTranscriptAndExtractsHtmlRenderer() {
        val longBody = "слово ".repeat(15_000)
        val prompt = PromptBuilder.buildTranscriptPrompt("Long Lecture", "https://youtu.be/xyz", longBody, PromptBuilder.FULL_SUMMARY_TASK)
        assertTrue(prompt.length > longBody.length)
        assertFalse(prompt.contains("текст обрезан"))

        val limit128k = PromptBuilder.computeSingleTurnCharLimit(
            isApi = true,
            recommendedMaxChars = 64_000,
            baseUrl = "https://openrouter.ai/api/v1",
            model = "auto:free"
        )
        assertTrue(limit128k >= 200_000)

        val htmlSample = """<html><script>var ytInitialPlayerResponse = {"playerCaptionsTracklistRenderer":{"captionTracks":[],"translationLanguages":[{"languageCode":"fr","languageName":{"simpleText":"Французский"}}]},"videoDetails":{}};</script></html>"""
        val extracted = YouTubeTranscriptClient.extractRendererJsonFromHtml(htmlSample)
        assertNotNull(extracted)
        val (_, htmlCat) = YouTubeTranscriptClient.parseCatalogFromPlayerJson(extracted!!, "watch_html")
        assertEquals(1, htmlCat.translationLanguages.size)
        assertEquals("fr", htmlCat.translationLanguages[0].langCode)
    }

    @Test
    fun apiKeyNormalizationNeverTruncatesOpenRouterPrefixAndSidxParsesSegment() {
        val openRouterKey = "sk-or-v1-" + "a1b2c3d4".repeat(8)
        assertEquals(openRouterKey, AppPrefs.normalizeApiKey("  Bearer $openRouterKey \n"))
        assertEquals(openRouterKey, AppPrefs.normalizeBearerToken(openRouterKey))

        val hex64 = "deadbeef".repeat(8)
        assertEquals(hex64, AppPrefs.normalizeTunXboxToken("Token: $hex64"))
        assertEquals(openRouterKey, AppPrefs.normalizeTunXboxToken(openRouterKey))
    }

    @Test
    fun streamResolverPrefersOriginalNonDubbedAudioAndParallelChunkBounds() {
        val playerJson = """
            {
              "playabilityStatus": {"status": "OK"},
              "videoDetails": {"title": "Test 1080p", "lengthSeconds": "3600"},
              "streamingData": {
                "adaptiveFormats": [
                  {
                    "itag": 137,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=137&clen=90000000",
                    "mimeType": "video/mp4; codecs=\"avc1.640028\"",
                    "width": 1920,
                    "height": 1080,
                    "fps": 30,
                    "bitrate": 3200000
                  },
                  {
                    "itag": 140,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=140&dubbed=1",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "bitrate": 256000,
                    "audioTrack": {"isAutoDubbed": true, "audioIsDefault": false}
                  },
                  {
                    "itag": 140,
                    "url": "https://rr1.googlevideo.com/videoplayback?itag=140&orig=1",
                    "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                    "bitrate": 128000,
                    "audioTrack": {"isAutoDubbed": false, "audioIsDefault": true}
                  }
                ]
              }
            }
        """.trimIndent()
        val resolved = YouTubeStreamResolver.parsePlayerResponse("vid12345678", playerJson, preferredMaxHeight = 1080)
        assertNotNull(resolved)
        assertEquals(1080, resolved!!.selectedVideo?.height)
        assertTrue(resolved.audio!!.url.contains("orig=1"))
        assertFalse(resolved.audio!!.isAutoDubbed)

        // 1 MiB parallel chunk sizing check
        val parallelChunkBytes = 1024L * 1024L
        assertEquals(
            1024L * 1024L - 1L,
            YouTubeChunkedDataSource.computeChunkEnd(
                startPos = 0L,
                requestedLength = 5_000_000L,
                totalContentLength = 90_000_000L,
                chunkSizeBytes = parallelChunkBytes
            )
        )
        assertEquals(
            2_499_999L,
            YouTubeChunkedDataSource.computeChunkEnd(
                startPos = 2_000_000L,
                requestedLength = 500_000L,
                totalContentLength = 90_000_000L,
                chunkSizeBytes = parallelChunkBytes
            )
        )
    }

    @Test
    fun adTrackBlockerRespectsOptInEnabledToggle() {
        val prev = AdTrackBlocker.enabled
        try {
            AdTrackBlocker.enabled = false
            assertFalse(AdTrackBlocker.shouldBlockUrl("https://googleads.g.doubleclick.net/pagead/id"))
            assertFalse(AdTrackBlocker.shouldBlockUrl("https://www.youtube.com/api/stats/ads?v=123"))

            AdTrackBlocker.enabled = true
            assertTrue(AdTrackBlocker.shouldBlockUrl("https://googleads.g.doubleclick.net/pagead/id"))
            assertTrue(AdTrackBlocker.shouldBlockUrl("https://www.youtube.com/api/stats/ads?v=123"))
            assertFalse(AdTrackBlocker.shouldBlockUrl("https://rr1---sn-4g5e6nsz.googlevideo.com/videoplayback?itag=137"))
        } finally {
            AdTrackBlocker.enabled = prev
        }
    }

    @Test
    fun feedParserExtractsRealYouTubeFeedbackTokensFromCards() {
        val browseJson = """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "richGridRenderer": {
                          "contents": [
                            {
                              "richItemRenderer": {
                                "content": {
                                  "lockupViewModel": {
                                    "contentType": "LOCKUP_CONTENT_TYPE_VIDEO",
                                    "contentId": "abc123def45",
                                    "metadata": {
                                      "lockupMetadataViewModel": {
                                        "title": {"content": "Test Video"},
                                        "metadata": {"contentMetadataViewModel": {"metadataRows": [{"metadataParts": [{"text": {"content": "Test Channel"}}]}]}},
                                        "menuButton": {
                                          "buttonViewModel": {
                                            "onTap": {
                                              "innertubeCommand": {
                                                "showSheetCommand": {
                                                  "panelLoadingStrategy": {
                                                    "inlineContent": {
                                                      "sheetViewModel": {
                                                        "content": {
                                                          "listViewModel": {
                                                            "listItems": [
                                                              {
                                                                "listItemViewModel": {
                                                                  "title": {"content": "Не интересует"},
                                                                  "leadingImage": {"sources": [{"clientResource": {"imageName": "NOT_INTERESTED"}}]},
                                                                  "rendererContext": {"commandContext": {"onTap": {"innertubeCommand": {"feedbackEndpoint": {"feedbackToken": "tok_not_int_1"}}}}}
                                                                }
                                                              },
                                                              {
                                                                "listItemViewModel": {
                                                                  "title": {"content": "Не рекомендовать видео с этого канала"},
                                                                  "leadingImage": {"sources": [{"clientResource": {"imageName": "DO_NOT_RECOMMEND_CHANNEL"}}]},
                                                                  "rendererContext": {"commandContext": {"onTap": {"innertubeCommand": {"feedbackEndpoint": {"feedbackToken": "tok_dont_rec_1"}}}}}
                                                                }
                                                              }
                                                            ]
                                                          }
                                                        }
                                                      }
                                                    }
                                                  }
                                                }
                                              }
                                            }
                                          }
                                        }
                                      }
                                    }
                                  }
                                }
                              }
                            },
                            {
                              "videoRenderer": {
                                "videoId": "xyz987uvw65",
                                "title": {"simpleText": "Legacy Video"},
                                "ownerText": {"simpleText": "Legacy Channel"},
                                "menu": {
                                  "menuRenderer": {
                                    "items": [
                                      {
                                        "menuServiceItemRenderer": {
                                          "text": {"runs": [{"text": "Not interested"}]},
                                          "icon": {"iconType": "NOT_INTERESTED"},
                                          "serviceEndpoint": {"feedbackEndpoint": {"feedbackToken": "tok_not_int_2"}}
                                        }
                                      }
                                    ]
                                  }
                                }
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()
        val page = YouTubeFeedParser.parseFeedResponse(browseJson)
        assertEquals(2, page.videos.size)
        assertEquals("tok_not_int_1", page.videos[0].notInterestedToken)
        assertEquals("tok_dont_rec_1", page.videos[0].dontRecommendChannelToken)
        assertEquals("tok_not_int_2", page.videos[1].notInterestedToken)
        assertEquals("", page.videos[1].dontRecommendChannelToken)
    }

    @Test
    fun feedParserPrefersHd720ThumbnailsOverLowResThumbnails() {
        val browseJson = """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "richGridRenderer": {
                          "contents": [{
                            "richItemRenderer": {
                              "content": {
                                "lockupViewModel": {
                                  "contentType": "LOCKUP_CONTENT_TYPE_VIDEO",
                                  "contentId": "hdThumb12345",
                                  "contentImage": {
                                    "thumbnailViewModel": {
                                      "image": {
                                        "sources": [
                                          {"url": "https://i.ytimg.com/vi/hdThumb12345/mqdefault.jpg", "width": 320, "height": 180},
                                          {"url": "https://i.ytimg.com/vi/hdThumb12345/hq720.jpg", "width": 720, "height": 404},
                                          {"url": "https://i.ytimg.com/vi/hdThumb12345/maxresdefault.jpg", "width": 1280, "height": 720}
                                        ]
                                      }
                                    }
                                  },
                                  "metadata": {
                                    "lockupMetadataViewModel": {
                                      "title": {"content": "HD Thumbnail Video"}
                                    }
                                  }
                                }
                              }
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """.trimIndent()
        val page = YouTubeFeedParser.parseFeedResponse(browseJson)
        assertEquals(1, page.videos.size)
        assertEquals("https://i.ytimg.com/vi/hdThumb12345/hq720.jpg", page.videos[0].thumbnailUrl)
    }
}
