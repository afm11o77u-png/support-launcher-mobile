package com.supportlauncher.mobile.youtube

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniPlayerEvaluatorTest {
    @Test
    fun entersMiniPlayerWhenPlayingNormalVideoOnYoutubeTab() {
        assertTrue(
            MiniPlayerEvaluator.shouldEnterMiniPlayer(
                isYoutubeTab = true,
                isFullscreen = false,
                isInPip = false,
                isMiniPlayer = false,
                hasVideo = true,
                isPaused = false,
            ),
        )
    }

    @Test
    fun doesNotEnterMiniPlayerWhenNotOnYoutubeTab() {
        assertFalse(
            MiniPlayerEvaluator.shouldEnterMiniPlayer(
                isYoutubeTab = false,
                isFullscreen = false,
                isInPip = false,
                isMiniPlayer = false,
                hasVideo = true,
                isPaused = false,
            ),
        )
    }

    @Test
    fun doesNotEnterMiniPlayerWhenFullscreen() {
        assertFalse(
            MiniPlayerEvaluator.shouldEnterMiniPlayer(
                isYoutubeTab = true,
                isFullscreen = true,
                isInPip = false,
                isMiniPlayer = false,
                hasVideo = true,
                isPaused = false,
            ),
        )
    }

    @Test
    fun doesNotEnterMiniPlayerWhenInPip() {
        assertFalse(
            MiniPlayerEvaluator.shouldEnterMiniPlayer(
                isYoutubeTab = true,
                isFullscreen = false,
                isInPip = true,
                isMiniPlayer = false,
                hasVideo = true,
                isPaused = false,
            ),
        )
    }

    @Test
    fun doesNotEnterMiniPlayerWhenAlreadyInMiniPlayer() {
        assertFalse(
            MiniPlayerEvaluator.shouldEnterMiniPlayer(
                isYoutubeTab = true,
                isFullscreen = false,
                isInPip = false,
                isMiniPlayer = true,
                hasVideo = true,
                isPaused = false,
            ),
        )
    }

    @Test
    fun doesNotEnterMiniPlayerWhenNoVideo() {
        assertFalse(
            MiniPlayerEvaluator.shouldEnterMiniPlayer(
                isYoutubeTab = true,
                isFullscreen = false,
                isInPip = false,
                isMiniPlayer = false,
                hasVideo = false,
                isPaused = false,
            ),
        )
    }

    @Test
    fun doesNotEnterMiniPlayerWhenPaused() {
        assertFalse(
            MiniPlayerEvaluator.shouldEnterMiniPlayer(
                isYoutubeTab = true,
                isFullscreen = false,
                isInPip = false,
                isMiniPlayer = false,
                hasVideo = true,
                isPaused = true,
            ),
        )
    }
}
