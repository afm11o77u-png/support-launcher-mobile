package com.supportlauncher.mobile.youtube

object MiniPlayerEvaluator {
    fun shouldEnterMiniPlayer(
        isYoutubeTab: Boolean,
        isFullscreen: Boolean,
        isInPip: Boolean,
        isMiniPlayer: Boolean,
        hasVideo: Boolean,
        isPaused: Boolean,
    ): Boolean {
        return isYoutubeTab && !isFullscreen && !isInPip && !isMiniPlayer && hasVideo && !isPaused
    }
}
