package com.supportlauncher.mobile.emulator

import java.util.Locale
import kotlin.math.roundToInt

object PsRendererLogic {
    const val RENDERER_HARDWARE = "hardware"
    const val RENDERER_SOFTWARE = "software"

    const val MIN_RESOLUTION_SCALE = 1
    const val MAX_RESOLUTION_SCALE = 4
    const val DEFAULT_RESOLUTION_SCALE = 2

    const val DEFAULT_PGXP_ENABLED = true
    const val DEFAULT_TRUE_COLOR_ENABLED = true
    const val DEFAULT_WIDESCREEN_HACK_ENABLED = false

    const val TEXTURE_FILTER_NEAREST = "Nearest"
    const val TEXTURE_FILTER_BILINEAR = "Bilinear"
    const val TEXTURE_FILTER_BILINEAR_BIN_ALPHA = "BilinearBinAlpha"
    const val TEXTURE_FILTER_JINC2 = "JINC2"
    const val TEXTURE_FILTER_JINC2_BIN_ALPHA = "JINC2BinAlpha"
    const val TEXTURE_FILTER_XBR = "xBR"
    const val TEXTURE_FILTER_XBR_BIN_ALPHA = "xBRBinAlpha"
    const val DEFAULT_TEXTURE_FILTER = TEXTURE_FILTER_NEAREST

    const val ASPECT_RATIO_AUTO = "auto"
    const val ASPECT_RATIO_16_9 = "16:9"
    const val ASPECT_RATIO_STRETCH = "stretch"
    const val DEFAULT_ASPECT_RATIO = ASPECT_RATIO_AUTO

    data class PsQualitySettings(
        val resolutionScale: Int = DEFAULT_RESOLUTION_SCALE,
        val pgxpEnabled: Boolean = DEFAULT_PGXP_ENABLED,
        val textureFilter: String = DEFAULT_TEXTURE_FILTER,
        val trueColorEnabled: Boolean = DEFAULT_TRUE_COLOR_ENABLED,
        val widescreenHackEnabled: Boolean = DEFAULT_WIDESCREEN_HACK_ENABLED,
        val aspectRatio: String = DEFAULT_ASPECT_RATIO,
    )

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

    fun normalizeTextureFilter(filter: String?): String {
        val raw = filter?.trim().orEmpty()
        return TEXTURE_FILTER_OPTIONS.firstOrNull { it.first.equals(raw, ignoreCase = true) }?.first
            ?: DEFAULT_TEXTURE_FILTER
    }

    fun textureFilterOptions(): List<Pair<String, String>> = TEXTURE_FILTER_OPTIONS

    fun textureFilterLabel(filter: String?): String {
        val normalized = normalizeTextureFilter(filter)
        return TEXTURE_FILTER_OPTIONS.firstOrNull { it.first == normalized }?.second ?: "なし（既定）"
    }

    fun normalizeAspectRatio(aspectRatio: String?): String = when (aspectRatio?.trim()?.lowercase(Locale.ROOT)) {
        ASPECT_RATIO_16_9 -> ASPECT_RATIO_16_9
        ASPECT_RATIO_STRETCH, "auto (match window)", "match_window", "fill" -> ASPECT_RATIO_STRETCH
        else -> ASPECT_RATIO_AUTO
    }

    fun toDuckStationAspectRatioName(aspectRatio: String?): String = when (normalizeAspectRatio(aspectRatio)) {
        ASPECT_RATIO_16_9 -> "16:9"
        ASPECT_RATIO_STRETCH -> "Auto (Match Window)"
        else -> "Auto (Game Native)"
    }

    fun aspectRatioOptions(): List<Pair<String, String>> = ASPECT_RATIO_OPTIONS

    fun aspectRatioLabel(aspectRatio: String?): String {
        val normalized = normalizeAspectRatio(aspectRatio)
        return ASPECT_RATIO_OPTIONS.firstOrNull { it.first == normalized }?.second ?: "自動（4:3）"
    }

    private val TEXTURE_FILTER_OPTIONS = listOf(
        TEXTURE_FILTER_NEAREST to "なし（既定）",
        TEXTURE_FILTER_BILINEAR to "バイリニア",
        TEXTURE_FILTER_BILINEAR_BIN_ALPHA to "バイリニア（端の補間なし）",
        TEXTURE_FILTER_JINC2 to "JINC2（低速）",
        TEXTURE_FILTER_JINC2_BIN_ALPHA to "JINC2（低速・端の補間なし）",
        TEXTURE_FILTER_XBR to "xBR（非常に低速）",
        TEXTURE_FILTER_XBR_BIN_ALPHA to "xBR（非常に低速・端の補間なし）",
    )

    private val ASPECT_RATIO_OPTIONS = listOf(
        ASPECT_RATIO_AUTO to "自動（4:3）",
        ASPECT_RATIO_16_9 to "16:9",
        ASPECT_RATIO_STRETCH to "画面に合わせて伸ばす",
    )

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

    data class DisplayRect(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
    )

    fun calculateDisplayRect(
        containerWidth: Int,
        containerHeight: Int,
        aspectRatio: String?,
    ): DisplayRect {
        if (containerWidth <= 0 || containerHeight <= 0) {
            return DisplayRect(0, 0, 0, 0)
        }
        val normalized = normalizeAspectRatio(aspectRatio)
        if (normalized == ASPECT_RATIO_STRETCH) {
            return DisplayRect(0, 0, containerWidth, containerHeight)
        }
        val targetAspect = when (normalized) {
            ASPECT_RATIO_16_9 -> 16f / 9f
            else -> 4f / 3f
        }
        val containerAspect = containerWidth.toFloat() / containerHeight.toFloat()
        val (rectW, rectH) = if (containerAspect > targetAspect) {
            (containerHeight * targetAspect).roundToInt().coerceIn(1, containerWidth) to containerHeight
        } else {
            containerWidth to (containerWidth / targetAspect).roundToInt().coerceIn(1, containerHeight)
        }
        val x = (containerWidth - rectW) / 2
        val y = (containerHeight - rectH) / 2
        return DisplayRect(x, y, rectW, rectH)
    }

    fun formatFpsAndSpeedOverlay(fps: Float, speedPercent: Float): String {
        val safeFps = if (fps.isFinite() && fps >= 0f) fps else 0f
        val safeSpeed = if (speedPercent.isFinite() && speedPercent >= 0f) speedPercent else 0f
        return String.format(Locale.US, "%.1f fps (%.0f%%)", safeFps, safeSpeed)
    }
}
