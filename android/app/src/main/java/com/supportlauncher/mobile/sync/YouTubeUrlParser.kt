package com.supportlauncher.mobile.sync

import java.net.URI
import java.net.URLDecoder
import kotlin.math.floor
import kotlin.math.max

object YouTubeUrlParser {
    private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

    fun extractVideoId(input: String?): String? {
        val raw = input?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (VIDEO_ID_REGEX.matches(raw)) return raw

        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        val host = uri.host?.lowercase().orEmpty()
        if (host.isEmpty()) return null

        val pathSegments = uri.path
            ?.split('/')
            ?.filter { it.isNotBlank() }
            .orEmpty()

        if (host == "youtu.be" || host.endsWith(".youtu.be")) {
            val candidate = pathSegments.firstOrNull()
            return candidate?.takeIf { VIDEO_ID_REGEX.matches(it) }
        }

        if (host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com")) {
            val queryParams = parseQuery(uri.rawQuery)
            val vParam = queryParams["v"]
            if (!vParam.isNullOrBlank() && VIDEO_ID_REGEX.matches(vParam)) {
                return vParam
            }
            if (pathSegments.size >= 2 && pathSegments[0] in setOf("shorts", "live", "embed", "v")) {
                val candidate = pathSegments[1]
                if (VIDEO_ID_REGEX.matches(candidate)) return candidate
            }
        }
        return null
    }

    fun isYouTubeHost(url: String?): Boolean {
        val uri = runCatching { URI(url?.trim().orEmpty()) }.getOrNull() ?: return false
        val host = uri.host?.lowercase().orEmpty()
        return host == "youtube.com" ||
            host.endsWith(".youtube.com") ||
            host == "youtu.be" ||
            host.endsWith(".youtu.be") ||
            host == "youtube-nocookie.com" ||
            host.endsWith(".youtube-nocookie.com")
    }

    fun buildMobileUrl(videoId: String, positionSeconds: Double? = null): String {
        val base = "https://m.youtube.com/watch?v=$videoId"
        val sec = positionSeconds?.let { floor(max(0.0, it)).toLong() } ?: 0L
        return if (sec > 0L) "$base&t=${sec}s" else base
    }

    fun formatPosition(seconds: Double): String {
        val total = max(0L, floor(seconds).toLong())
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) {
            "%d:%02d:%02d".format(h, m, s)
        } else {
            "%02d:%02d".format(m, s)
        }
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        for (pair in rawQuery.split('&')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val key = URLDecoder.decode(pair.substring(0, idx), Charsets.UTF_8)
            val value = URLDecoder.decode(pair.substring(idx + 1), Charsets.UTF_8)
            result[key] = value
        }
        return result
    }
}
