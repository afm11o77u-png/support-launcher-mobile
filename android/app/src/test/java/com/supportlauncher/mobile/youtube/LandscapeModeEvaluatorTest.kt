package com.supportlauncher.mobile.youtube

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LandscapeModeEvaluatorTest {
    @Test
    fun portraitYoutubeShowsNormalChromeAndNoOverlay() {
        val state = LandscapeModeEvaluator.evaluate(
            isLandscape = false,
            isYoutubeTab = true,
            isCustomViewFullscreen = false,
            isMenuTemporarilyShown = false,
        )
        assertFalse(state.isImmersiveSystemBars)
        assertFalse(state.hideChromeBars)
        assertFalse(state.hideWebToolbar)
        assertFalse(state.hideBottomNav)
        assertFalse(state.applyWebVideoFit)
        assertFalse(state.showOverlayControls)
        assertFalse(state.showMenuButton)
    }

    @Test
    fun portraitNonYoutubeTabShowsBottomNavAndWebToolbar() {
        val state = LandscapeModeEvaluator.evaluate(
            isLandscape = false,
            isYoutubeTab = false,
            isCustomViewFullscreen = false,
            isMenuTemporarilyShown = false,
        )
        assertFalse(state.isImmersiveSystemBars)
        assertFalse(state.hideChromeBars)
        assertFalse(state.hideWebToolbar)
        assertFalse(state.hideBottomNav)
        assertFalse(state.applyWebVideoFit)
        assertFalse(state.showOverlayControls)
        assertFalse(state.showMenuButton)
    }

    @Test
    fun landscapeYoutubeEntersImmersiveModeWithVideoFitAndNoMenuButton() {
        val state = LandscapeModeEvaluator.evaluate(
            isLandscape = true,
            isYoutubeTab = true,
            isCustomViewFullscreen = false,
            isMenuTemporarilyShown = false,
        )
        assertTrue(state.isImmersiveSystemBars)
        assertTrue(state.hideChromeBars)
        assertTrue(state.hideWebToolbar)
        assertTrue(state.hideBottomNav)
        assertTrue(state.applyWebVideoFit)
        assertTrue(state.showOverlayControls)
        assertFalse(state.showMenuButton)
    }

    @Test
    fun landscapeYoutubeWithMenuShownFlagStillHidesBottomNavAndMenuButton() {
        val state = LandscapeModeEvaluator.evaluate(
            isLandscape = true,
            isYoutubeTab = true,
            isCustomViewFullscreen = false,
            isMenuTemporarilyShown = true,
        )
        assertTrue(state.isImmersiveSystemBars)
        assertFalse(state.hideChromeBars)
        assertTrue(state.hideWebToolbar)
        assertTrue(state.hideBottomNav)
        assertFalse(state.applyWebVideoFit)
        assertTrue(state.showOverlayControls)
        assertFalse(state.showMenuButton)
    }

    @Test
    fun landscapeNonYoutubeTabHidesBottomNavAndWebToolbarAndExitsImmersiveMode() {
        val state = LandscapeModeEvaluator.evaluate(
            isLandscape = true,
            isYoutubeTab = false,
            isCustomViewFullscreen = false,
            isMenuTemporarilyShown = false,
        )
        assertFalse(state.isImmersiveSystemBars)
        assertFalse(state.hideChromeBars)
        assertTrue(state.hideWebToolbar)
        assertTrue(state.hideBottomNav)
        assertFalse(state.applyWebVideoFit)
        assertFalse(state.showOverlayControls)
        assertFalse(state.showMenuButton)
    }

    @Test
    fun customViewFullscreenHidesSystemBarsAndBottomNavAndShowsLockOnly() {
        val state = LandscapeModeEvaluator.evaluate(
            isLandscape = true,
            isYoutubeTab = true,
            isCustomViewFullscreen = true,
            isMenuTemporarilyShown = false,
        )
        assertTrue(state.isImmersiveSystemBars)
        assertTrue(state.hideChromeBars)
        assertTrue(state.hideWebToolbar)
        assertTrue(state.hideBottomNav)
        assertFalse(state.applyWebVideoFit)
        assertTrue(state.showOverlayControls)
        assertFalse(state.showMenuButton)
    }

    @Test
    fun portraitIgnoresCustomViewFullscreenAndShowsNormalChrome() {
        val state = LandscapeModeEvaluator.evaluate(
            isLandscape = false,
            isYoutubeTab = true,
            isCustomViewFullscreen = true,
            isMenuTemporarilyShown = false,
        )
        assertFalse(state.isImmersiveSystemBars)
        assertFalse(state.hideChromeBars)
        assertFalse(state.hideWebToolbar)
        assertFalse(state.hideBottomNav)
        assertFalse(state.applyWebVideoFit)
        assertFalse(state.showOverlayControls)
        assertFalse(state.showMenuButton)
    }

    @Test
    fun keepScreenOnWhenPlayingYoutubeInResumedActivity() {
        assertTrue(
            LandscapeModeEvaluator.shouldKeepScreenOn(
                isYoutubeTab = true,
                hasVideo = true,
                isPaused = false,
                isActivityResumed = true,
            )
        )
    }

    @Test
    fun allowSleepWhenPaused() {
        assertFalse(
            LandscapeModeEvaluator.shouldKeepScreenOn(
                isYoutubeTab = true,
                hasVideo = true,
                isPaused = true,
                isActivityResumed = true,
            )
        )
    }

    @Test
    fun allowSleepWhenNoVideoLoaded() {
        assertFalse(
            LandscapeModeEvaluator.shouldKeepScreenOn(
                isYoutubeTab = true,
                hasVideo = false,
                isPaused = false,
                isActivityResumed = true,
            )
        )
    }

    @Test
    fun allowSleepWhenNotOnYoutubeTab() {
        assertFalse(
            LandscapeModeEvaluator.shouldKeepScreenOn(
                isYoutubeTab = false,
                hasVideo = true,
                isPaused = false,
                isActivityResumed = true,
            )
        )
    }

    @Test
    fun allowSleepWhenActivityNotResumed() {
        assertFalse(
            LandscapeModeEvaluator.shouldKeepScreenOn(
                isYoutubeTab = true,
                hasVideo = true,
                isPaused = false,
                isActivityResumed = false,
            )
        )
    }

    @Test
    fun pictureInPictureHidesChromeAndOverlayControlsAndAppliesVideoFit() {
        val state = LandscapeModeEvaluator.evaluate(
            isLandscape = false,
            isYoutubeTab = true,
            isCustomViewFullscreen = false,
            isMenuTemporarilyShown = true,
            isInPictureInPictureMode = true,
        )
        assertTrue(state.isImmersiveSystemBars)
        assertTrue(state.hideChromeBars)
        assertTrue(state.hideWebToolbar)
        assertTrue(state.hideBottomNav)
        assertTrue(state.applyWebVideoFit)
        assertFalse(state.showOverlayControls)
        assertFalse(state.showMenuButton)
    }

    @Test
    fun pictureInPictureWithCustomViewSkipsWebVideoFit() {
        val state = LandscapeModeEvaluator.evaluate(
            isLandscape = true,
            isYoutubeTab = true,
            isCustomViewFullscreen = true,
            isMenuTemporarilyShown = false,
            isInPictureInPictureMode = true,
        )
        assertTrue(state.isImmersiveSystemBars)
        assertTrue(state.hideChromeBars)
        assertTrue(state.hideWebToolbar)
        assertTrue(state.hideBottomNav)
        assertFalse(state.applyWebVideoFit)
        assertFalse(state.showOverlayControls)
        assertFalse(state.showMenuButton)
    }

    @Test
    fun miniPlayerShowsBottomNavInPortraitAndHidesInLandscape() {
        val portrait = LandscapeModeEvaluator.evaluate(
            isLandscape = false,
            isYoutubeTab = true,
            isCustomViewFullscreen = false,
            isMenuTemporarilyShown = false,
            isMiniPlayer = true,
        )
        assertFalse(portrait.isImmersiveSystemBars)
        assertFalse(portrait.hideChromeBars)
        assertFalse(portrait.hideWebToolbar)
        assertFalse(portrait.hideBottomNav)
        assertTrue(portrait.applyWebVideoFit)
        assertFalse(portrait.showOverlayControls)
        assertFalse(portrait.showMenuButton)

        val landscape = LandscapeModeEvaluator.evaluate(
            isLandscape = true,
            isYoutubeTab = true,
            isCustomViewFullscreen = false,
            isMenuTemporarilyShown = false,
            isMiniPlayer = true,
        )
        assertFalse(landscape.isImmersiveSystemBars)
        assertFalse(landscape.hideChromeBars)
        assertTrue(landscape.hideWebToolbar)
        assertTrue(landscape.hideBottomNav)
        assertTrue(landscape.applyWebVideoFit)
        assertFalse(landscape.showOverlayControls)
        assertFalse(landscape.showMenuButton)
    }
}
