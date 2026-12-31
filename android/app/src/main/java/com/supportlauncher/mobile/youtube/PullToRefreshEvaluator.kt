package com.supportlauncher.mobile.youtube

import com.supportlauncher.mobile.sync.YouTubeUrlParser
import java.net.URI

/**
 * Determines whether pull-to-refresh should be enabled or triggered on a YouTube WebView.
 */
object PullToRefreshEvaluator {
    private val PLAYBACK_PATH_PREFIXES = setOf("watch", "shorts", "live", "embed", "v")
    private val NON_LIST_HOSTS = setOf("accounts.youtube.com", "consent.youtube.com")

    fun isRefreshableListUrl(url: String?): Boolean {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return false
        if (!YouTubeUrlParser.isYouTubeHost(raw)) return false
        if (YouTubeUrlParser.extractVideoId(raw) != null) return false

        val uri = runCatching { URI(raw) }.getOrNull() ?: return false
        val host = uri.host?.lowercase().orEmpty()
        if (host == "youtu.be" || host.endsWith(".youtu.be")) return false
        if (host in NON_LIST_HOSTS) return false

        val firstSegment = uri.path
            ?.split('/')
            ?.firstOrNull { it.isNotBlank() }
            ?.lowercase()
            .orEmpty()
        return firstSegment !in PLAYBACK_PATH_PREFIXES
    }

    fun isAtTop(scrollY: Int, canScrollUp: Boolean): Boolean {
        return scrollY <= 0 && !canScrollUp
    }

    fun isPullToRefreshEnabled(
        url: String?,
        isFullscreen: Boolean,
        isInPip: Boolean,
        isMiniPlayer: Boolean,
    ): Boolean {
        if (isFullscreen || isInPip || isMiniPlayer) return false
        return isRefreshableListUrl(url)
    }

    fun canStartPullToRefresh(
        url: String?,
        scrollY: Int,
        canScrollUp: Boolean,
        isFullscreen: Boolean,
        isInPip: Boolean,
        isMiniPlayer: Boolean,
    ): Boolean {
        if (!isPullToRefreshEnabled(url, isFullscreen, isInPip, isMiniPlayer)) return false
        return isAtTop(scrollY = scrollY, canScrollUp = canScrollUp)
    }
}
