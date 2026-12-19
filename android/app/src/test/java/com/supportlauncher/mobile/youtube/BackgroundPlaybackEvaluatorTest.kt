package com.supportlauncher.mobile.youtube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundPlaybackEvaluatorTest {
    @Test
    fun keepsPlayingInBackgroundWhenEnabledAndPlayingOnYoutubeTab() {
        assertTrue(
            BackgroundPlaybackEvaluator.shouldKeepPlayingInBackground(
                enabled = true,
                isYoutubeTab = true,
                hasVideo = true,
                isPaused = false,
            ),
        )
    }

    @Test
    fun stopsBackgroundPlaybackWhenSettingDisabled() {
        assertFalse(
            BackgroundPlaybackEvaluator.shouldKeepPlayingInBackground(
                enabled = false,
                isYoutubeTab = true,
                hasVideo = true,
                isPaused = false,
            ),
        )
    }

    @Test
    fun stopsBackgroundPlaybackWhenNotOnYoutubeTab() {
        assertFalse(
            BackgroundPlaybackEvaluator.shouldKeepPlayingInBackground(
                enabled = true,
                isYoutubeTab = false,
                hasVideo = true,
                isPaused = false,
            ),
        )
    }

    @Test
    fun stopsBackgroundPlaybackWhenNoVideoLoaded() {
        assertFalse(
            BackgroundPlaybackEvaluator.shouldKeepPlayingInBackground(
                enabled = true,
                isYoutubeTab = true,
                hasVideo = false,
                isPaused = false,
            ),
        )
    }

    @Test
    fun stopsBackgroundPlaybackWhenVideoPaused() {
        assertFalse(
            BackgroundPlaybackEvaluator.shouldKeepPlayingInBackground(
                enabled = true,
                isYoutubeTab = true,
                hasVideo = true,
                isPaused = true,
            ),
        )
    }

    @Test
    fun startsForegroundServiceOnlyWhenActivityIsResumed() {
        assertTrue(
            BackgroundPlaybackEvaluator.shouldStartForegroundService(
                enabled = true,
                isYoutubeTab = true,
                hasVideo = true,
                isPaused = false,
                isActivityResumed = true,
            ),
        )
        assertFalse(
            BackgroundPlaybackEvaluator.shouldStartForegroundService(
                enabled = true,
                isYoutubeTab = true,
                hasVideo = true,
                isPaused = false,
                isActivityResumed = false,
            ),
        )
    }

    @Test
    fun resolvesNotificationTitleWithFallback() {
        assertEquals(
            "Sample Video",
            BackgroundPlaybackEvaluator.resolveNotificationTitle("  Sample Video  "),
        )
        assertEquals(
            BackgroundPlaybackEvaluator.DEFAULT_NOTIFICATION_TITLE,
            BackgroundPlaybackEvaluator.resolveNotificationTitle(null),
        )
        assertEquals(
            BackgroundPlaybackEvaluator.DEFAULT_NOTIFICATION_TITLE,
            BackgroundPlaybackEvaluator.resolveNotificationTitle("   "),
        )
    }
}
