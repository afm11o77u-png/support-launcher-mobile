package com.supportlauncher.mobile.youtube

object BackgroundPlaybackEvaluator {
    const val DEFAULT_NOTIFICATION_TITLE = "YouTube 再生中"

    fun shouldKeepPlayingInBackground(
        enabled: Boolean,
        isYoutubeTab: Boolean,
        hasVideo: Boolean,
        isPaused: Boolean,
    ): Boolean {
        return enabled && isYoutubeTab && hasVideo && !isPaused
    }

    fun shouldStartForegroundService(
        enabled: Boolean,
        isYoutubeTab: Boolean,
        hasVideo: Boolean,
        isPaused: Boolean,
        isActivityResumed: Boolean,
    ): Boolean {
        return shouldKeepPlayingInBackground(
            enabled = enabled,
            isYoutubeTab = isYoutubeTab,
            hasVideo = hasVideo,
            isPaused = isPaused,
        ) && isActivityResumed
    }

    fun resolveNotificationTitle(videoTitle: String?): String {
        return videoTitle?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_NOTIFICATION_TITLE
    }
}
