package com.supportlauncher.mobile.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackResumeEvaluatorTest {
    private val pcRemote = PlaybackState(
        schemaVersion = 1,
        videoId = "dQw4w9WgXcQ",
        title = "Sample Video",
        positionSeconds = 125.4,
        updatedAt = "2026-12-19T10:00:00Z",
        device = "pc",
        url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
    )

    @Test
    fun showsPopupWhenRemotePcStateIsNewer() {
        assertTrue(
            PlaybackResumeEvaluator.shouldShowResumePopup(
                remote = pcRemote,
                currentVideoId = null,
                currentPositionSeconds = 0.0,
                lastLocalSavedAt = "2026-12-19T09:00:00Z",
                lastAppliedRemoteAt = null,
            ),
        )
    }

    @Test
    fun hidesPopupWhenSameDeviceOrAlreadyApplied() {
        assertFalse(
            PlaybackResumeEvaluator.shouldShowResumePopup(
                remote = pcRemote.copy(device = "android"),
                currentVideoId = null,
                currentPositionSeconds = 0.0,
                lastLocalSavedAt = null,
                lastAppliedRemoteAt = null,
            ),
        )
        assertFalse(
            PlaybackResumeEvaluator.shouldShowResumePopup(
                remote = pcRemote,
                currentVideoId = null,
                currentPositionSeconds = 0.0,
                lastLocalSavedAt = null,
                lastAppliedRemoteAt = "2026-12-19T10:00:00Z",
            ),
        )
    }

    @Test
    fun hidesPopupWhenWatchingSameVideoWithinFifteenSeconds() {
        assertFalse(
            PlaybackResumeEvaluator.shouldShowResumePopup(
                remote = pcRemote,
                currentVideoId = "dQw4w9WgXcQ",
                currentPositionSeconds = 120.0,
                lastLocalSavedAt = null,
                lastAppliedRemoteAt = null,
            ),
        )
        assertTrue(
            PlaybackResumeEvaluator.shouldShowResumePopup(
                remote = pcRemote,
                currentVideoId = "dQw4w9WgXcQ",
                currentPositionSeconds = 100.0,
                lastLocalSavedAt = null,
                lastAppliedRemoteAt = null,
            ),
        )
    }

    @Test
    fun skipsUploadWhenRemoteIsNewer() {
        val olderLocal = pcRemote.copy(device = "android", updatedAt = "2026-12-19T09:59:00Z")
        val newerLocal = pcRemote.copy(device = "android", updatedAt = "2026-12-19T10:01:00Z")
        assertFalse(PlaybackResumeEvaluator.shouldUploadPlayback(olderLocal, pcRemote))
        assertTrue(PlaybackResumeEvaluator.shouldUploadPlayback(newerLocal, pcRemote))
    }
}
