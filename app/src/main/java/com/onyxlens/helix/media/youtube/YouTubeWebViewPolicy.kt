package com.onyxlens.helix.media.youtube

import java.net.URI

private val ALLOWED_BASE_DOMAINS = listOf(
    "youtube.com",
    "youtu.be",
    "accounts.google.com",
    "accounts.youtube.com",
    "consent.youtube.com",
    "consent.google.com",
    "myaccount.google.com",
    "gstatic.com",
)

private val ALLOWED_GOOGLE_USERCONTENT_HOST = Regex("^lh[0-9]+\\.googleusercontent\\.com$")

/**
 * Allows only HTTPS navigations to YouTube and Google sign-in/consent/asset hosts.
 * Rejects cleartext HTTP, file/content/javascript URIs, and arbitrary external hosts.
 */
fun isAllowedYouTubeUrl(url: String?): Boolean {
    val raw = url?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val uri = runCatching { URI(raw) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
    if (host.isEmpty()) return false
    return ALLOWED_BASE_DOMAINS.any { base -> host == base || host.endsWith(".$base") } ||
        ALLOWED_GOOGLE_USERCONTENT_HOST.matches(host)
}

/**
 * Removes Android WebView-identifying tokens (`; wv` and `Version/x.y`) so Google sign-in does not reject
 * authentication with `disallowed_useragent`.
 */
fun stripWebViewUaToken(defaultUa: String): String {
    if (defaultUa.isBlank()) return defaultUa
    return defaultUa
        .replace("; wv)", ")")
        .replace(Regex("Version/\\d+(?:\\.\\d+)*\\s*"), "")
        .replace(Regex("\\s{2,}"), " ")
        .trim()
}

/**
 * Idempotent JS bootstrap injected on YouTube page load to report SPA route changes, track `<video>` playback state,
 * and auto-skip SponsorBlock segments stored on `window.__helixSbSegments`.
 */
fun buildSponsorBlockBootstrapJs(): String = """
(function() {
  if (window.__helixSbInstalled) {
    if (typeof window.__helixSbCheck === 'function') window.__helixSbCheck();
    return;
  }
  window.__helixSbInstalled = true;
  if (typeof window.__helixSbEnabled === 'undefined') window.__helixSbEnabled = true;
  if (!Array.isArray(window.__helixSbSegments)) window.__helixSbSegments = [];

  var lastUrl = '';
  var lastPlaying = null;
  var hookedVideo = null;

  function extractId(href) {
    try {
      var u = new URL(href);
      var v = u.searchParams.get('v');
      if (v && /^[A-Za-z0-9_-]{11}$/.test(v)) return v;
      var m = u.pathname.match(/^\/(?:shorts|live|embed)\/([A-Za-z0-9_-]{11})/);
      return m ? m[1] : null;
    } catch (_) {
      return null;
    }
  }

  function emitPlaying(video) {
    var playing = !!(video && !video.paused && !video.ended && video.readyState >= 2);
    if (playing !== lastPlaying) {
      lastPlaying = playing;
      if (window.HelixYouTube && typeof window.HelixYouTube.onPlaybackStateChanged === 'function') {
        window.HelixYouTube.onPlaybackStateChanged(playing);
      }
    }
  }

  function checkUrl() {
    var href = window.location.href;
    if (href !== lastUrl) {
      lastUrl = href;
      if (window.HelixYouTube && typeof window.HelixYouTube.onVideoChanged === 'function') {
        window.HelixYouTube.onVideoChanged(href);
      }
    }
  }

  function onTimeUpdate(e) {
    var video = e.target;
    if (!video || window.__helixSbEnabled === false) return;
    var activeId = extractId(window.location.href);
    if (!activeId || activeId !== window.__helixSbVideoId) return;
    var segs = window.__helixSbSegments;
    if (!Array.isArray(segs) || segs.length === 0) return;
    var t = video.currentTime;
    for (var i = 0; i < segs.length; i++) {
      var seg = segs[i];
      if (t >= seg[0] && t < seg[1] - 0.25) {
        video.currentTime = seg[1];
        break;
      }
    }
  }

  function attachVideo() {
    var video = document.querySelector('video');
    if (!video || video === hookedVideo) return;
    hookedVideo = video;
    video.addEventListener('play', function() { emitPlaying(video); });
    video.addEventListener('playing', function() { emitPlaying(video); });
    video.addEventListener('pause', function() { emitPlaying(video); });
    video.addEventListener('ended', function() { emitPlaying(video); });
    video.addEventListener('timeupdate', onTimeUpdate);
    emitPlaying(video);
  }

  window.__helixSbCheck = function() {
    checkUrl();
    attachVideo();
  };

  window.addEventListener('yt-navigate-finish', window.__helixSbCheck);
  window.addEventListener('popstate', window.__helixSbCheck);
  window.addEventListener('hashchange', window.__helixSbCheck);
  if (typeof MutationObserver === 'function' && document.documentElement) {
    new MutationObserver(window.__helixSbCheck).observe(document.documentElement, {
      childList: true,
      subtree: true,
    });
  }
  window.__helixSbCheck();
})();
""".trimIndent()

/** Pauses every video of the page, and calls off a [RESUME_VIDEO_JS] that still waits. */
internal const val PAUSE_VIDEOS_JS = """
(function() {
  window.__helixResume = false;
  document.querySelectorAll('video').forEach(function(v) { if (!v.paused) v.pause(); });
})();
"""

/**
 * Plays the video on after its view moved. A page that was told it is hidden may pause, so this waits until the page
 * counts as visible. It answers through the bridge, behind what the page reported during the move.
 */
internal const val RESUME_VIDEO_JS = """
(function() {
  window.__helixResume = true;
  function go() {
    if (!window.__helixResume) return;
    window.__helixResume = false;
    var v = document.querySelector('video');
    function answer() { window.HelixYouTube.onResumed(!!(v && !v.paused && !v.ended)); }
    var started = v && v.paused ? v.play() : null;
    // play() may still be refused after it returns, so the answer waits for its outcome.
    if (started && started.then) started.then(answer, answer); else answer();
  }
  if (document.visibilityState !== 'hidden') return go();
  document.addEventListener('visibilitychange', function seen() {
    if (document.visibilityState === 'hidden') return;
    document.removeEventListener('visibilitychange', seen);
    go();
  });
})();
"""

/**
 * Serializes validated [videoId] and numeric skip intervals `[startSec, endSec]` into JS without embedding raw strings.
 */
fun buildApplySegmentsJs(
    videoId: String,
    segments: List<SkipSegment>,
    enabled: Boolean = true,
): String {
    val validId = normalizeYouTubeVideoId(videoId) ?: return "void 0;"
    val pairs = segments.mapNotNull { seg ->
        if (!seg.startSec.isFinite() || !seg.endSec.isFinite() || seg.startSec < 0.0 || seg.endSec <= seg.startSec) {
            null
        } else {
            "[${seg.startSec},${seg.endSec}]"
        }
    }
    return "window.__helixSbVideoId='$validId';window.__helixSbEnabled=$enabled;window.__helixSbSegments=[${pairs.joinToString(",")}];"
}

sealed interface VideoUrlTransition {
    data object NoVideo : VideoUrlTransition
    data object SameVideo : VideoUrlTransition
    data class NewVideo(val videoId: String) : VideoUrlTransition
}

/**
 * Tracks the active YouTube video ID for the current WebView JS context.
 * Call [onPageFinished] on full page loads so cached SponsorBlock segments and toggle state are re-applied.
 */
class YouTubeVideoLoadTracker {
    var activeVideoId: String? = null
        private set

    fun onPageFinished() {
        activeVideoId = null
    }

    fun onUrlChanged(url: String?): VideoUrlTransition {
        val videoId = extractYouTubeVideoId(url)
        if (videoId == null) {
            activeVideoId = null
            return VideoUrlTransition.NoVideo
        }
        if (videoId == activeVideoId) return VideoUrlTransition.SameVideo
        activeVideoId = videoId
        return VideoUrlTransition.NewVideo(videoId)
    }
}
