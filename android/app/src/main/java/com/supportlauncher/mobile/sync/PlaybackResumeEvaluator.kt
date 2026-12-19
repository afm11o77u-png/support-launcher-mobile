package com.supportlauncher.mobile.sync

import org.json.JSONObject
import java.time.Instant
import kotlin.math.abs
import kotlin.math.max

data class PlaybackState(
    val schemaVersion: Int = 1,
    val videoId: String,
    val title: String,
    val positionSeconds: Double,
    val updatedAt: String,
    val device: String,
    val url: String? = null,
)

object PlaybackResumeEvaluator {
    const val LOCAL_DEVICE = "android"
    private const val SAME_VIDEO_THRESHOLD_SECONDS = 15.0

    fun compareUtc(a: String?, b: String?): Int {
        val ta = parseInstant(a)
        val tb = parseInstant(b)
        if (ta == null && tb == null) return 0
        if (ta == null) return -1
        if (tb == null) return 1
        return ta.compareTo(tb)
    }

    private fun parseInstant(value: String?): Instant? {
        if (value.isNullOrBlank()) return null
        return runCatching { Instant.parse(value.trim()) }.getOrNull()
    }

    fun parsePlaybackState(json: String?): PlaybackState? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(json)
            val videoId = obj.optString("videoId", "").trim()
            if (videoId.isEmpty()) return null
            PlaybackState(
                schemaVersion = obj.optInt("schemaVersion", 1),
                videoId = videoId,
                title = obj.optString("title", ""),
                positionSeconds = max(0.0, obj.optDouble("positionSeconds", 0.0).takeIf { !it.isNaN() } ?: 0.0),
                updatedAt = obj.optString("updatedAt", ""),
                device = obj.optString("device", ""),
                url = obj.optString("url", "").takeIf { it.isNotBlank() },
            )
        }.getOrNull()
    }

    fun toJson(state: PlaybackState): String {
        val obj = JSONObject()
        obj.put("schemaVersion", state.schemaVersion)
        obj.put("videoId", state.videoId)
        obj.put("title", state.title)
        obj.put("positionSeconds", max(0.0, state.positionSeconds))
        obj.put("updatedAt", state.updatedAt)
        obj.put("device", state.device)
        if (!state.url.isNullOrBlank()) {
            obj.put("url", state.url)
        }
        return obj.toString(2)
    }

    fun shouldShowResumePopup(
        remote: PlaybackState?,
        currentVideoId: String?,
        currentPositionSeconds: Double,
        lastLocalSavedAt: String?,
        lastAppliedRemoteAt: String?,
        localDevice: String = LOCAL_DEVICE,
    ): Boolean {
        if (remote == null || remote.videoId.isBlank()) return false
        if (remote.device.isBlank() || remote.device == localDevice) return false
        if (parseInstant(remote.updatedAt) == null) return false

        if (compareUtc(remote.updatedAt, lastLocalSavedAt) <= 0) return false
        if (compareUtc(remote.updatedAt, lastAppliedRemoteAt) <= 0) return false

        if (!currentVideoId.isNullOrBlank() &&
            currentVideoId == remote.videoId &&
            abs(currentPositionSeconds - remote.positionSeconds) < SAME_VIDEO_THRESHOLD_SECONDS
        ) {
            return false
        }
        return true
    }

    fun shouldUploadPlayback(local: PlaybackState, remote: PlaybackState?): Boolean {
        if (remote == null) return true
        return compareUtc(remote.updatedAt, local.updatedAt) <= 0
    }
}
