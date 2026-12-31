package com.supportlauncher.mobile.youtube

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PullToRefreshEvaluatorTest {
    @Test
    fun allowsRefreshOnYouTubeListPages() {
        val listUrls = listOf(
            "https://m.youtube.com/",
            "https://m.youtube.com",
            "https://m.youtube.com/?app=m",
            "https://m.youtube.com/feed/subscriptions",
            "https://m.youtube.com/feed/library",
            "https://m.youtube.com/feed/history",
            "https://m.youtube.com/feed/you",
            "https://m.youtube.com/results?search_query=nes",
            "https://m.youtube.com/@SomeChannel",
            "https://m.youtube.com/channel/UC123456",
            "https://m.youtube.com/playlist?list=PL123456",
            "https://www.youtube.com/",
            "https://www.youtube.com/results?search_query=test",
        )
        listUrls.forEach { url ->
            assertTrue("Expected refreshable list URL: $url", PullToRefreshEvaluator.isRefreshableListUrl(url))
        }
    }

    @Test
    fun blocksRefreshOnPlaybackAndNonListPages() {
        val blockedUrls = listOf(
            null,
            "",
            "   ",
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=30s",
            "https://m.youtube.com/watch",
            "https://m.youtube.com/shorts/dQw4w9WgXcQ",
            "https://m.youtube.com/shorts",
            "https://m.youtube.com/live/dQw4w9WgXcQ",
            "https://m.youtube.com/embed/dQw4w9WgXcQ",
            "https://youtu.be/dQw4w9WgXcQ",
            "https://accounts.google.com/ServiceLogin",
            "https://consent.youtube.com/m?continue=https://m.youtube.com/",
            "https://example.com/",
        )
        blockedUrls.forEach { url ->
            assertFalse("Expected blocked URL: $url", PullToRefreshEvaluator.isRefreshableListUrl(url))
        }
    }

    @Test
    fun isAtTopOnlyWhenScrollYZeroAndCannotScrollUp() {
        assertTrue(PullToRefreshEvaluator.isAtTop(scrollY = 0, canScrollUp = false))
        assertFalse(PullToRefreshEvaluator.isAtTop(scrollY = 1, canScrollUp = false))
        assertFalse(PullToRefreshEvaluator.isAtTop(scrollY = 0, canScrollUp = true))
        assertFalse(PullToRefreshEvaluator.isAtTop(scrollY = 250, canScrollUp = true))
    }

    @Test
    fun canStartPullToRefreshRequiresTopAndListPageAndNormalMode() {
        assertTrue(
            PullToRefreshEvaluator.canStartPullToRefresh(
                url = "https://m.youtube.com/feed/subscriptions",
                scrollY = 0,
                canScrollUp = false,
                isFullscreen = false,
                isInPip = false,
                isMiniPlayer = false,
            ),
        )
        assertFalse(
            PullToRefreshEvaluator.canStartPullToRefresh(
                url = "https://m.youtube.com/feed/subscriptions",
                scrollY = 120,
                canScrollUp = true,
                isFullscreen = false,
                isInPip = false,
                isMiniPlayer = false,
            ),
        )
        assertFalse(
            PullToRefreshEvaluator.canStartPullToRefresh(
                url = "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
                scrollY = 0,
                canScrollUp = false,
                isFullscreen = false,
                isInPip = false,
                isMiniPlayer = false,
            ),
        )
        assertFalse(
            PullToRefreshEvaluator.canStartPullToRefresh(
                url = "https://m.youtube.com/shorts/dQw4w9WgXcQ",
                scrollY = 0,
                canScrollUp = false,
                isFullscreen = false,
                isInPip = false,
                isMiniPlayer = false,
            ),
        )
        assertFalse(
            PullToRefreshEvaluator.canStartPullToRefresh(
                url = "https://m.youtube.com/",
                scrollY = 0,
                canScrollUp = false,
                isFullscreen = true,
                isInPip = false,
                isMiniPlayer = false,
            ),
        )
        assertFalse(
            PullToRefreshEvaluator.canStartPullToRefresh(
                url = "https://m.youtube.com/",
                scrollY = 0,
                canScrollUp = false,
                isFullscreen = false,
                isInPip = true,
                isMiniPlayer = false,
            ),
        )
        assertFalse(
            PullToRefreshEvaluator.canStartPullToRefresh(
                url = "https://m.youtube.com/",
                scrollY = 0,
                canScrollUp = false,
                isFullscreen = false,
                isInPip = false,
                isMiniPlayer = true,
            ),
        )
    }
}
