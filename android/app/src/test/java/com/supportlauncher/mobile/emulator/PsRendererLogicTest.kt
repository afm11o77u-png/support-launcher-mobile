package com.supportlauncher.mobile.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PsRendererLogicTest {

    @Test
    fun normalizeRendererMode_defaultsToHardwareAndAcceptsSoftware() {
        assertEquals(PsRendererLogic.RENDERER_HARDWARE, PsRendererLogic.normalizeRendererMode(null))
        assertEquals(PsRendererLogic.RENDERER_HARDWARE, PsRendererLogic.normalizeRendererMode(""))
        assertEquals(PsRendererLogic.RENDERER_HARDWARE, PsRendererLogic.normalizeRendererMode("hardware"))
        assertEquals(PsRendererLogic.RENDERER_HARDWARE, PsRendererLogic.normalizeRendererMode("unknown"))
        assertEquals(PsRendererLogic.RENDERER_SOFTWARE, PsRendererLogic.normalizeRendererMode("software"))
        assertEquals(PsRendererLogic.RENDERER_SOFTWARE, PsRendererLogic.normalizeRendererMode("  SOFTWARE "))
    }

    @Test
    fun normalizeResolutionScale_clampsBetween1And4() {
        assertEquals(1, PsRendererLogic.normalizeResolutionScale(0))
        assertEquals(1, PsRendererLogic.normalizeResolutionScale(-5))
        assertEquals(1, PsRendererLogic.normalizeResolutionScale(1))
        assertEquals(2, PsRendererLogic.normalizeResolutionScale(2))
        assertEquals(3, PsRendererLogic.normalizeResolutionScale(3))
        assertEquals(4, PsRendererLogic.normalizeResolutionScale(4))
        assertEquals(4, PsRendererLogic.normalizeResolutionScale(8))
    }

    @Test
    fun resolveRendererSelection_selectsHardwareByDefault() {
        val hw = PsRendererLogic.resolveRendererSelection(null)
        assertEquals(PsRendererLogic.RENDERER_HARDWARE, hw.requestedMode)
        assertTrue(hw.useHardwareRenderer)

        val sw = PsRendererLogic.resolveRendererSelection("software")
        assertEquals(PsRendererLogic.RENDERER_SOFTWARE, sw.requestedMode)
        assertFalse(sw.useHardwareRenderer)
    }

    @Test
    fun evaluateBootFallback_switchesToSoftwareAndRecordsReasonWhenHardwareFails() {
        val fallback = PsRendererLogic.evaluateBootFallback(
            requestedMode = PsRendererLogic.RENDERER_HARDWARE,
            fallbackReason = "OpenGL ES 3 初期化失敗: eglCreateContext() failed",
        )
        assertTrue(fallback.didFallback)
        assertEquals(PsRendererLogic.RENDERER_SOFTWARE, fallback.nextPersistedMode)
        assertEquals("PS_RENDERER_FALLBACK", fallback.logHeader)
        assertTrue(fallback.logDetail!!.contains("eglCreateContext() failed"))
    }

    @Test
    fun evaluateBootFallback_preservesShaderNameAndErrorInCrashRecord() {
        val shaderErr = "Shader failed to compile (stage=Vertex, name=batch_vs):\n0:105: L0003: Keyword 'noperspective' is reserved"
        val fallback = PsRendererLogic.evaluateBootFallback(
            requestedMode = PsRendererLogic.RENDERER_HARDWARE,
            fallbackReason = "Hardware GPU renderer failed during System::BootSystem; fell back to Software renderer:\n$shaderErr",
        )
        assertTrue(fallback.didFallback)
        assertEquals(PsRendererLogic.RENDERER_SOFTWARE, fallback.nextPersistedMode)
        assertEquals("PS_RENDERER_FALLBACK", fallback.logHeader)
        assertTrue(fallback.logDetail!!.contains("stage=Vertex, name=batch_vs"))
        assertTrue(fallback.logDetail!!.contains("Keyword 'noperspective' is reserved"))
    }

    @Test
    fun evaluateBootFallback_doesNotFallbackWhenNoReasonOrSoftwareRequested() {
        val okHw = PsRendererLogic.evaluateBootFallback(
            requestedMode = PsRendererLogic.RENDERER_HARDWARE,
            fallbackReason = "   ",
        )
        assertFalse(okHw.didFallback)
        assertEquals(PsRendererLogic.RENDERER_HARDWARE, okHw.nextPersistedMode)
        assertNull(okHw.logHeader)
        assertNull(okHw.logDetail)

        val okSw = PsRendererLogic.evaluateBootFallback(
            requestedMode = PsRendererLogic.RENDERER_SOFTWARE,
            fallbackReason = "ignored",
        )
        assertFalse(okSw.didFallback)
        assertEquals(PsRendererLogic.RENDERER_SOFTWARE, okSw.nextPersistedMode)
        assertNull(okSw.logHeader)
        assertNull(okSw.logDetail)
    }

    @Test
    fun formatFpsAndSpeedOverlay_formatsFpsAndPercentSafely() {
        assertEquals("59.9 fps (100%)", PsRendererLogic.formatFpsAndSpeedOverlay(59.94f, 100.2f))
        assertEquals("34.5 fps (58%)", PsRendererLogic.formatFpsAndSpeedOverlay(34.5f, 57.6f))
        assertEquals("0.0 fps (0%)", PsRendererLogic.formatFpsAndSpeedOverlay(-1f, Float.NaN))
    }

    @Test
    fun psQualitySettings_hasExpectedDefaults() {
        val defaults = PsRendererLogic.PsQualitySettings()
        assertEquals(2, defaults.resolutionScale)
        assertTrue(defaults.pgxpEnabled)
        assertEquals(PsRendererLogic.TEXTURE_FILTER_NEAREST, defaults.textureFilter)
        assertTrue(defaults.trueColorEnabled)
        assertFalse(defaults.widescreenHackEnabled)
        assertEquals(PsRendererLogic.ASPECT_RATIO_AUTO, defaults.aspectRatio)
    }

    @Test
    fun normalizeTextureFilter_handlesKnownAndUnknownValues() {
        assertEquals(PsRendererLogic.TEXTURE_FILTER_NEAREST, PsRendererLogic.normalizeTextureFilter(null))
        assertEquals(PsRendererLogic.TEXTURE_FILTER_NEAREST, PsRendererLogic.normalizeTextureFilter("invalid"))
        assertEquals(PsRendererLogic.TEXTURE_FILTER_BILINEAR, PsRendererLogic.normalizeTextureFilter("bilinear"))
        assertEquals(PsRendererLogic.TEXTURE_FILTER_XBR, PsRendererLogic.normalizeTextureFilter("  xbr "))
        assertEquals("なし（既定）", PsRendererLogic.textureFilterLabel(PsRendererLogic.TEXTURE_FILTER_NEAREST))
        assertEquals("xBR（非常に低速）", PsRendererLogic.textureFilterLabel(PsRendererLogic.TEXTURE_FILTER_XBR))
    }

    @Test
    fun normalizeAspectRatio_mapsToDuckStationNames() {
        assertEquals(PsRendererLogic.ASPECT_RATIO_AUTO, PsRendererLogic.normalizeAspectRatio(null))
        assertEquals(PsRendererLogic.ASPECT_RATIO_16_9, PsRendererLogic.normalizeAspectRatio("16:9"))
        assertEquals(PsRendererLogic.ASPECT_RATIO_STRETCH, PsRendererLogic.normalizeAspectRatio("stretch"))
        assertEquals("Auto (Game Native)", PsRendererLogic.toDuckStationAspectRatioName(PsRendererLogic.ASPECT_RATIO_AUTO))
        assertEquals("16:9", PsRendererLogic.toDuckStationAspectRatioName(PsRendererLogic.ASPECT_RATIO_16_9))
        assertEquals("Auto (Match Window)", PsRendererLogic.toDuckStationAspectRatioName(PsRendererLogic.ASPECT_RATIO_STRETCH))
        assertEquals("自動（4:3）", PsRendererLogic.aspectRatioLabel(PsRendererLogic.ASPECT_RATIO_AUTO))
        assertEquals("画面に合わせて伸ばす", PsRendererLogic.aspectRatioLabel(PsRendererLogic.ASPECT_RATIO_STRETCH))
    }

    @Test
    fun calculateDisplayRect_landscapeCenters43And169AndFillsStretch() {
        val rect43 = PsRendererLogic.calculateDisplayRect(2712, 1220, PsRendererLogic.ASPECT_RATIO_AUTO)
        assertEquals(PsRendererLogic.DisplayRect(x = 542, y = 0, width = 1627, height = 1220), rect43)

        val rect169 = PsRendererLogic.calculateDisplayRect(2712, 1220, PsRendererLogic.ASPECT_RATIO_16_9)
        assertEquals(PsRendererLogic.DisplayRect(x = 271, y = 0, width = 2169, height = 1220), rect169)

        val rectStretch = PsRendererLogic.calculateDisplayRect(2712, 1220, PsRendererLogic.ASPECT_RATIO_STRETCH)
        assertEquals(PsRendererLogic.DisplayRect(x = 0, y = 0, width = 2712, height = 1220), rectStretch)
    }

    @Test
    fun calculateDisplayRect_portraitCenters43And169AndFillsStretch() {
        val rect43 = PsRendererLogic.calculateDisplayRect(1220, 1300, PsRendererLogic.ASPECT_RATIO_AUTO)
        assertEquals(PsRendererLogic.DisplayRect(x = 0, y = 192, width = 1220, height = 915), rect43)

        val rect169 = PsRendererLogic.calculateDisplayRect(1220, 1300, PsRendererLogic.ASPECT_RATIO_16_9)
        assertEquals(PsRendererLogic.DisplayRect(x = 0, y = 307, width = 1220, height = 686), rect169)

        val rectStretch = PsRendererLogic.calculateDisplayRect(1220, 1300, PsRendererLogic.ASPECT_RATIO_STRETCH)
        assertEquals(PsRendererLogic.DisplayRect(x = 0, y = 0, width = 1220, height = 1300), rectStretch)
    }

    @Test
    fun calculateDisplayRect_returnsEmptyForNonPositiveDimensions() {
        val zero = PsRendererLogic.calculateDisplayRect(0, 1080, PsRendererLogic.ASPECT_RATIO_AUTO)
        assertEquals(PsRendererLogic.DisplayRect(0, 0, 0, 0), zero)

        val neg = PsRendererLogic.calculateDisplayRect(1920, -10, PsRendererLogic.ASPECT_RATIO_16_9)
        assertEquals(PsRendererLogic.DisplayRect(0, 0, 0, 0), neg)
    }
}
