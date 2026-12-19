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
        assertFalse(state.applyWebVideoFit)
        assertFalse(state.showOverlayControls)
        assertFalse(state.showMenuButton)
    }

    @Test
    fun landscapeYoutubeEntersImmersiveModeWithVideoFitAndControls() {
        val state = LandscapeModeEvaluator.evaluate(
            isLandscape = true,
            isYoutubeTab = true,
            isCustomViewFullscreen = false,
            isMenuTemporarilyShown = false,
        )
        assertTrue(state.isImmersiveSystemBars)
        assertTrue(state.hideChromeBars)
        assertTrue(state.applyWebVideoFit)
        assertTrue(state.showOverlayControls)
        assertTrue(state.showMenuButton)
    }

    @Test
    fun landscapeYoutubeWithMenuShownRestoresChromeAndDisablesWebFit() {
        val state = LandscapeModeEvaluator.evaluate(
            isLandscape = true,
            isYoutubeTab = true,
            isCustomViewFullscreen = false,
            isMenuTemporarilyShown = true,
        )
        assertTrue(state.isImmersiveSystemBars)
        assertFalse(state.hideChromeBars)
        assertFalse(state.applyWebVideoFit)
        assertTrue(state.showOverlayControls)
        assertTrue(state.showMenuButton)
    }

    @Test
    fun landscapeNonYoutubeTabExitsImmersiveMode() {
        val state = LandscapeModeEvaluator.evaluate(
            isLandscape = true,
            isYoutubeTab = false,
            isCustomViewFullscreen = false,
            isMenuTemporarilyShown = false,
        )
        assertFalse(state.isImmersiveSystemBars)
        assertFalse(state.hideChromeBars)
        assertFalse(state.applyWebVideoFit)
        assertFalse(state.showOverlayControls)
        assertFalse(state.showMenuButton)
    }

    @Test
    fun customViewFullscreenHidesSystemBarsAndShowsLockOnly() {
        val state = LandscapeModeEvaluator.evaluate(
            isLandscape = true,
            isYoutubeTab = true,
            isCustomViewFullscreen = true,
            isMenuTemporarilyShown = false,
        )
        assertTrue(state.isImmersiveSystemBars)
        assertTrue(state.hideChromeBars)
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
        assertFalse(state.applyWebVideoFit)
        assertFalse(state.showOverlayControls)
        assertFalse(state.showMenuButton)
    }
}
