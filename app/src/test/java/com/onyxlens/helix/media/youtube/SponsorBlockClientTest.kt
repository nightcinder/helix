package com.onyxlens.helix.media.youtube

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SponsorBlockClientTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun extractsVideoIdFromStandardShortsLiveAndShortLinks() {
        assertEquals("dQw4w9WgXcQ", extractYouTubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s"))
        assertEquals("dQw4w9WgXcQ", extractYouTubeVideoId("https://m.youtube.com/watch?list=PL1&v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", extractYouTubeVideoId("https://www.youtube.com/shorts/dQw4w9WgXcQ?feature=share"))
        assertEquals("dQw4w9WgXcQ", extractYouTubeVideoId("https://www.youtube.com/live/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", extractYouTubeVideoId("https://youtu.be/dQw4w9WgXcQ?si=abc"))
        assertNull(extractYouTubeVideoId("https://www.youtube.com/feed/subscriptions"))
        assertNull(extractYouTubeVideoId("https://example.com/watch?v=dQw4w9WgXcQ"))
        assertNull(extractYouTubeVideoId("https://www.youtube.com/watch?v=too_short"))
    }

    @Test
    fun sha256PrefixUsesFourLowercaseHexChars() {
        val prefix = sha256Prefix4("dQw4w9WgXcQ")
        assertEquals(4, prefix.length)
        assertTrue(prefix.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals("5f6b", prefix)
    }

    @Test
    fun filtersKAnonymityBucketsToMatchingVideoAndSkipAction() {
        val json = """
        [
          {
            "videoID": "otherVideo1",
            "segments": [{"segment": [0.0, 10.0], "category": "sponsor", "actionType": "skip"}]
          },
          {
            "videoID": "dQw4w9WgXcQ",
            "segments": [
              {"segment": [45.5, 62.0], "category": "sponsor", "actionType": "skip"},
              {"segment": [10.0, 15.0], "category": "intro", "actionType": "skip"},
              {"segment": [20.0, 25.0], "category": "poi_highlight", "actionType": "poi"},
              {"segment": [80.0, 75.0], "category": "sponsor", "actionType": "skip"}
            ]
          }
        ]
        """.trimIndent()
        val segments = filterSkipSegments(json, "dQw4w9WgXcQ")
        assertEquals(
            listOf(
                SkipSegment(10.0, 15.0, "intro"),
                SkipSegment(45.5, 62.0, "sponsor"),
            ),
            segments,
        )
        assertEquals(15.0, findNextSkipTarget(12.0, segments)!!, 0.001)
        assertNull(findNextSkipTarget(14.9, segments))
        assertNull(findNextSkipTarget(30.0, segments))
    }

    @Test
    fun fetchesPrefixCachesHitAndTreats404AsEmpty() = runTest {
        val client = SponsorBlockClient(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        server.enqueue(
            MockResponse().setBody(
                """[{"videoID":"dQw4w9WgXcQ","segments":[{"segment":[5.0,15.0],"category":"sponsor","actionType":"skip"}]}]""",
            ),
        )
        val first = client.fetchSegments("dQw4w9WgXcQ").getOrThrow()
        assertEquals(1, first.size)
        val req = server.takeRequest()
        assertTrue(req.path!!.startsWith("/api/skipSegments/5f6b"))

        // Second lookup hits in-memory LRU cache without another HTTP request.
        val second = client.fetchSegments("dQw4w9WgXcQ").getOrThrow()
        assertEquals(first, second)
        assertEquals(1, server.requestCount)

        // 404 returns empty list cleanly.
        server.enqueue(MockResponse().setResponseCode(404))
        val missing = client.fetchSegments("abcdefghijk").getOrThrow()
        assertTrue(missing.isEmpty())

        // 500 returns failure without poisoning cache.
        server.enqueue(MockResponse().setResponseCode(500))
        assertTrue(client.fetchSegments("12345678901").isFailure)
    }
}
