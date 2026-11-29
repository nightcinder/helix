package com.onyxlens.helix.media.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeWebViewPolicyTest {
    @Test
    fun allowlistPermitsOnlyHttpsYouTubeAndGoogleAuthHosts() {
        assertTrue(isAllowedYouTubeUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(isAllowedYouTubeUrl("https://m.youtube.com/"))
        assertTrue(isAllowedYouTubeUrl("https://youtu.be/dQw4w9WgXcQ"))
        assertTrue(isAllowedYouTubeUrl("https://accounts.google.com/v3/signin"))
        assertTrue(isAllowedYouTubeUrl("https://accounts.youtube.com/accounts/SetSID"))
        assertTrue(isAllowedYouTubeUrl("https://consent.youtube.com/m"))
        assertTrue(isAllowedYouTubeUrl("https://ssl.gstatic.com/accounts/static.js"))
        assertTrue(isAllowedYouTubeUrl("https://lh3.googleusercontent.com/a/avatar"))

        assertFalse(isAllowedYouTubeUrl(null))
        assertFalse(isAllowedYouTubeUrl(""))
        assertFalse(isAllowedYouTubeUrl("http://www.youtube.com/"))
        assertFalse(isAllowedYouTubeUrl("file:///sdcard/secret.html"))
        assertFalse(isAllowedYouTubeUrl("content://com.example/file"))
        assertFalse(isAllowedYouTubeUrl("javascript:alert(1)"))
        assertFalse(isAllowedYouTubeUrl("https://evilyoutube.com/watch?v=123"))
        assertFalse(isAllowedYouTubeUrl("https://evil.googleusercontent.com/payload"))
        assertFalse(isAllowedYouTubeUrl("https://googleusercontent.com/"))
        assertFalse(isAllowedYouTubeUrl("https://example.com/phish"))
    }

    @Test
    fun stripsWebViewTokensFromUserAgent() {
        val wvUa = "Mozilla/5.0 (Linux; Android 15; Pixel 9; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36"
        val cleaned = stripWebViewUaToken(wvUa)
        assertFalse("; wv" in cleaned)
        assertFalse("Version/4.0" in cleaned)
        assertTrue("Chrome/131.0.0.0" in cleaned)
        assertEquals(
            "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            cleaned,
        )
    }

    @Test
    fun buildApplySegmentsJsValidatesVideoIdAndNumbersOnly() {
        assertEquals("void 0;", buildApplySegmentsJs("bad';alert(1);//", listOf(SkipSegment(1.0, 2.0, "sponsor"))))
        val js = buildApplySegmentsJs(
            "dQw4w9WgXcQ",
            listOf(
                SkipSegment(1.5, 4.25, "sponsor"),
                SkipSegment(Double.NaN, 5.0, "intro"),
                SkipSegment(10.0, 5.0, "outro"),
            ),
            enabled = true,
        )
        assertEquals(
            "window.__helixSbVideoId='dQw4w9WgXcQ';window.__helixSbEnabled=true;window.__helixSbSegments=[[1.5,4.25]];",
            js,
        )
    }

    @Test
    fun bootstrapJsInstallsIdempotentlyAndHooksVideoEvents() {
        val js = buildSponsorBlockBootstrapJs()
        assertTrue(js.contains("yt-navigate-finish"))
        assertTrue(js.contains("HelixYouTube"))
        assertTrue(js.contains("timeupdate"))
    }
    @Test
    fun videoLoadTrackerDedupesSpaAndResetsOnPageReload() {
        val tracker = YouTubeVideoLoadTracker()
        assertEquals(
            VideoUrlTransition.NewVideo("dQw4w9WgXcQ"),
            tracker.onUrlChanged("https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
        )
        assertEquals(
            VideoUrlTransition.SameVideo,
            tracker.onUrlChanged("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=5s"),
        )
        // Reload / hard navigation creates a fresh JS context: onPageFinished clears cached video ID.
        tracker.onPageFinished()
        assertEquals(
            VideoUrlTransition.NewVideo("dQw4w9WgXcQ"),
            tracker.onUrlChanged("https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
        )
        assertEquals(
            VideoUrlTransition.NoVideo,
            tracker.onUrlChanged("https://www.youtube.com/feed/subscriptions"),
        )
    }
}
