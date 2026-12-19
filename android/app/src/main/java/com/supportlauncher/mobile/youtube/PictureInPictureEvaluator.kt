package com.supportlauncher.mobile.youtube

object PictureInPictureEvaluator {
    fun shouldEnterPictureInPicture(
        enabled: Boolean,
        isYoutubeTab: Boolean,
        hasVideo: Boolean,
        isPaused: Boolean,
    ): Boolean {
        return enabled && isYoutubeTab && hasVideo && !isPaused
    }
}
