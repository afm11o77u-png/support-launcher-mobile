package com.supportlauncher.mobile.youtube

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureInPictureEvaluatorTest {
    @Test
    fun entersPipWhenEnabledAndPlayingOnYoutubeTab() {
        assertTrue(
            PictureInPictureEvaluator.shouldEnterPictureInPicture(
                enabled = true,
                isYoutubeTab = true,
                hasVideo = true,
                isPaused = false,
            ),
        )
    }

    @Test
    fun doesNotEnterPipWhenSettingDisabled() {
        assertFalse(
            PictureInPictureEvaluator.shouldEnterPictureInPicture(
                enabled = false,
                isYoutubeTab = true,
                hasVideo = true,
                isPaused = false,
            ),
        )
    }

    @Test
    fun doesNotEnterPipWhenNotOnYoutubeTab() {
        assertFalse(
            PictureInPictureEvaluator.shouldEnterPictureInPicture(
                enabled = true,
                isYoutubeTab = false,
                hasVideo = true,
                isPaused = false,
            ),
        )
    }

    @Test
    fun doesNotEnterPipWhenNoVideoLoaded() {
        assertFalse(
            PictureInPictureEvaluator.shouldEnterPictureInPicture(
                enabled = true,
                isYoutubeTab = true,
                hasVideo = false,
                isPaused = false,
            ),
        )
    }

    @Test
    fun doesNotEnterPipWhenPaused() {
        assertFalse(
            PictureInPictureEvaluator.shouldEnterPictureInPicture(
                enabled = true,
                isYoutubeTab = true,
                hasVideo = true,
                isPaused = true,
            ),
        )
    }
}
