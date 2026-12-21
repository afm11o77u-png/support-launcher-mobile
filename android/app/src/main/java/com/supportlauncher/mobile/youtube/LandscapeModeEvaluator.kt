package com.supportlauncher.mobile.youtube

data class LandscapeUiState(
    val isImmersiveSystemBars: Boolean,
    val hideChromeBars: Boolean,
    val hideWebToolbar: Boolean,
    val hideBottomNav: Boolean,
    val applyWebVideoFit: Boolean,
    val showOverlayControls: Boolean,
    val showMenuButton: Boolean,
)

object LandscapeModeEvaluator {
    fun evaluate(
        isLandscape: Boolean,
        isYoutubeTab: Boolean,
        isCustomViewFullscreen: Boolean,
        isMenuTemporarilyShown: Boolean,
        isInPictureInPictureMode: Boolean = false,
        isMiniPlayer: Boolean = false,
    ): LandscapeUiState {
        if (isInPictureInPictureMode) {
            return LandscapeUiState(
                isImmersiveSystemBars = true,
                hideChromeBars = true,
                hideWebToolbar = true,
                hideBottomNav = true,
                applyWebVideoFit = !isCustomViewFullscreen,
                showOverlayControls = false,
                showMenuButton = false,
            )
        }
        if (isMiniPlayer) {
            return LandscapeUiState(
                isImmersiveSystemBars = false,
                hideChromeBars = false,
                hideWebToolbar = isLandscape,
                hideBottomNav = isLandscape,
                applyWebVideoFit = !isCustomViewFullscreen,
                showOverlayControls = false,
                showMenuButton = false,
            )
        }
        if (!isLandscape) {
            return LandscapeUiState(
                isImmersiveSystemBars = false,
                hideChromeBars = false,
                hideWebToolbar = false,
                hideBottomNav = false,
                applyWebVideoFit = false,
                showOverlayControls = false,
                showMenuButton = false,
            )
        }

        val inLandscapeYoutube = isYoutubeTab
        val isImmersiveSystemBars = isCustomViewFullscreen || inLandscapeYoutube
        val hideChromeBars = isCustomViewFullscreen || (inLandscapeYoutube && !isMenuTemporarilyShown)
        val applyWebVideoFit = !isCustomViewFullscreen && inLandscapeYoutube && !isMenuTemporarilyShown
        val showOverlayControls = isCustomViewFullscreen || inLandscapeYoutube

        return LandscapeUiState(
            isImmersiveSystemBars = isImmersiveSystemBars,
            hideChromeBars = hideChromeBars,
            hideWebToolbar = true,
            hideBottomNav = true,
            applyWebVideoFit = applyWebVideoFit,
            showOverlayControls = showOverlayControls,
            showMenuButton = false,
        )
    }

    fun shouldKeepScreenOn(
        isYoutubeTab: Boolean,
        hasVideo: Boolean,
        isPaused: Boolean,
        isActivityResumed: Boolean,
    ): Boolean {
        return isYoutubeTab && hasVideo && !isPaused && isActivityResumed
    }
}
