package com.supportlauncher.mobile.emulator

import java.util.Locale

object PsRendererLogic {
    const val RENDERER_HARDWARE = "hardware"
    const val RENDERER_SOFTWARE = "software"

    const val MIN_RESOLUTION_SCALE = 1
    const val MAX_RESOLUTION_SCALE = 4
    const val DEFAULT_RESOLUTION_SCALE = 2

    data class RendererSelection(
        val requestedMode: String,
        val useHardwareRenderer: Boolean,
    )

    data class FallbackEvaluation(
        val didFallback: Boolean,
        val nextPersistedMode: String,
        val logHeader: String?,
        val logDetail: String?,
    )

    fun normalizeRendererMode(mode: String?): String = when (mode?.trim()?.lowercase(Locale.ROOT)) {
        RENDERER_SOFTWARE -> RENDERER_SOFTWARE
        else -> RENDERER_HARDWARE
    }

    fun normalizeResolutionScale(scale: Int): Int =
        scale.coerceIn(MIN_RESOLUTION_SCALE, MAX_RESOLUTION_SCALE)

    fun resolveRendererSelection(requestedMode: String?): RendererSelection {
        val normalized = normalizeRendererMode(requestedMode)
        return RendererSelection(
            requestedMode = normalized,
            useHardwareRenderer = normalized == RENDERER_HARDWARE,
        )
    }

    fun evaluateBootFallback(
        requestedMode: String?,
        fallbackReason: String?,
    ): FallbackEvaluation {
        val normalized = normalizeRendererMode(requestedMode)
        val trimmedReason = fallbackReason?.trim().orEmpty()
        if (normalized == RENDERER_HARDWARE && trimmedReason.isNotEmpty()) {
            return FallbackEvaluation(
                didFallback = true,
                nextPersistedMode = RENDERER_SOFTWARE,
                logHeader = "PS_RENDERER_FALLBACK",
                logDetail = "ハードウェア描画の初期化に失敗したためソフトウェア描画に自動切替しました: $trimmedReason",
            )
        }
        return FallbackEvaluation(
            didFallback = false,
            nextPersistedMode = normalized,
            logHeader = null,
            logDetail = null,
        )
    }

    fun formatFpsAndSpeedOverlay(fps: Float, speedPercent: Float): String {
        val safeFps = if (fps.isFinite() && fps >= 0f) fps else 0f
        val safeSpeed = if (speedPercent.isFinite() && speedPercent >= 0f) speedPercent else 0f
        return String.format(Locale.US, "%.1f fps (%.0f%%)", safeFps, safeSpeed)
    }
}
