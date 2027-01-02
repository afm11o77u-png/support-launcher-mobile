package com.supportlauncher.mobile.emulator

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualControllerLogicTest {

    @Test
    fun fourWayLatest_multiFingerPressAndRelease_prioritizesLatestAndRestoresPrevious() {
        val tracker = VirtualDpadTracker()
        val radius = 100f

        // 1. Finger 0 presses RIGHT
        val step1 = tracker.resolveKeys(
            listOf(VirtualDpadTracker.PointerPoint(pointerId = 0, dx = 60f, dy = 5f)),
            radius,
            EmulatorPrefs.DPAD_MODE_4WAY_LATEST,
        )
        assertEquals(setOf(KeyEvent.KEYCODE_DPAD_RIGHT), step1)

        // 2. Finger 1 presses UP while Finger 0 still holds RIGHT -> UP only
        val step2 = tracker.resolveKeys(
            listOf(
                VirtualDpadTracker.PointerPoint(pointerId = 0, dx = 60f, dy = 5f),
                VirtualDpadTracker.PointerPoint(pointerId = 1, dx = 5f, dy = -65f),
            ),
            radius,
            EmulatorPrefs.DPAD_MODE_4WAY_LATEST,
        )
        assertEquals(setOf(KeyEvent.KEYCODE_DPAD_UP), step2)

        // 3. Finger 0 jiggles slightly while still RIGHT -> UP remains active
        val step3 = tracker.resolveKeys(
            listOf(
                VirtualDpadTracker.PointerPoint(pointerId = 0, dx = 64f, dy = 8f),
                VirtualDpadTracker.PointerPoint(pointerId = 1, dx = 5f, dy = -65f),
            ),
            radius,
            EmulatorPrefs.DPAD_MODE_4WAY_LATEST,
        )
        assertEquals(setOf(KeyEvent.KEYCODE_DPAD_UP), step3)

        // 4. Finger 1 (UP) lifts -> smoothly returns to RIGHT
        val step4 = tracker.resolveKeys(
            listOf(VirtualDpadTracker.PointerPoint(pointerId = 0, dx = 64f, dy = 8f)),
            radius,
            EmulatorPrefs.DPAD_MODE_4WAY_LATEST,
        )
        assertEquals(setOf(KeyEvent.KEYCODE_DPAD_RIGHT), step4)

        // 5. Finger 0 lifts -> empty
        val step5 = tracker.resolveKeys(
            emptyList(),
            radius,
            EmulatorPrefs.DPAD_MODE_4WAY_LATEST,
        )
        assertEquals(emptySet<Int>(), step5)
    }

    @Test
    fun fourWayLatest_threeFingerStack_handlesMiddleRemovalCorrectly() {
        val tracker = VirtualDpadTracker()
        val radius = 100f

        tracker.resolveKeys(
            listOf(VirtualDpadTracker.PointerPoint(0, 60f, 0f)),
            radius,
            EmulatorPrefs.DPAD_MODE_4WAY_LATEST,
        )
        tracker.resolveKeys(
            listOf(
                VirtualDpadTracker.PointerPoint(0, 60f, 0f),
                VirtualDpadTracker.PointerPoint(1, 0f, -60f),
            ),
            radius,
            EmulatorPrefs.DPAD_MODE_4WAY_LATEST,
        )
        val withThird = tracker.resolveKeys(
            listOf(
                VirtualDpadTracker.PointerPoint(0, 60f, 0f),
                VirtualDpadTracker.PointerPoint(1, 0f, -60f),
                VirtualDpadTracker.PointerPoint(2, -60f, 0f),
            ),
            radius,
            EmulatorPrefs.DPAD_MODE_4WAY_LATEST,
        )
        assertEquals(setOf(KeyEvent.KEYCODE_DPAD_LEFT), withThird)

        // Middle finger (1: UP) lifts -> LEFT stays active
        val afterMiddleLift = tracker.resolveKeys(
            listOf(
                VirtualDpadTracker.PointerPoint(0, 60f, 0f),
                VirtualDpadTracker.PointerPoint(2, -60f, 0f),
            ),
            radius,
            EmulatorPrefs.DPAD_MODE_4WAY_LATEST,
        )
        assertEquals(setOf(KeyEvent.KEYCODE_DPAD_LEFT), afterMiddleLift)

        // Third finger (2: LEFT) lifts -> falls back to RIGHT (0)
        val afterThirdLift = tracker.resolveKeys(
            listOf(VirtualDpadTracker.PointerPoint(0, 60f, 0f)),
            radius,
            EmulatorPrefs.DPAD_MODE_4WAY_LATEST,
        )
        assertEquals(setOf(KeyEvent.KEYCODE_DPAD_RIGHT), afterThirdLift)
    }

    @Test
    fun fourWayLatest_singleFingerSlide_switchesImmediatelyWithoutDiagonals() {
        val tracker = VirtualDpadTracker()
        val radius = 100f

        val right = tracker.resolveKeys(
            listOf(VirtualDpadTracker.PointerPoint(0, 70f, 10f)),
            radius,
            EmulatorPrefs.DPAD_MODE_4WAY_LATEST,
        )
        assertEquals(setOf(KeyEvent.KEYCODE_DPAD_RIGHT), right)

        // Slide into upper-right where vertical magnitude dominates
        val up = tracker.resolveKeys(
            listOf(VirtualDpadTracker.PointerPoint(0, 45f, -75f)),
            radius,
            EmulatorPrefs.DPAD_MODE_4WAY_LATEST,
        )
        assertEquals(setOf(KeyEvent.KEYCODE_DPAD_UP), up)

        // Slide into deadzone -> releases
        val deadzone = tracker.resolveKeys(
            listOf(VirtualDpadTracker.PointerPoint(0, 5f, -5f)),
            radius,
            EmulatorPrefs.DPAD_MODE_4WAY_LATEST,
        )
        assertEquals(emptySet<Int>(), deadzone)
    }

    @Test
    fun eightWayMode_allowsDiagonals() {
        val tracker = VirtualDpadTracker()
        val radius = 100f

        val diagonal = tracker.resolveKeys(
            listOf(VirtualDpadTracker.PointerPoint(0, 60f, -60f)),
            radius,
            EmulatorPrefs.DPAD_MODE_8WAY,
        )
        assertEquals(
            setOf(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP),
            diagonal,
        )
    }

    @Test
    fun layoutCalculator_clampsScalePercentAndPreventsOverlap() {
        val density = 3f
        // Narrow portrait phone: 360dp x 800dp -> 1080px x 2400px
        val portraitAtMax = VirtualControllerLayoutCalculator.compute(
            width = 1080f,
            height = 2400f,
            density = density,
            console = EmulatorConsole.SFC,
            scalePercent = 200, // above MAX_TOUCH_SCALE (150)
        )
        assertNotNull(portraitAtMax)
        portraitAtMax!!
        assertTrue(portraitAtMax.effectiveScale <= 1.5f)
        // D-pad right edge must stay strictly left of right-cluster left edge
        assertTrue(portraitAtMax.dpadCenterX + portraitAtMax.dpadRadius < portraitAtMax.rightClusterLeftEdge)
        // Everything stays inside horizontal and vertical bounds
        assertTrue(portraitAtMax.dpadCenterX - portraitAtMax.dpadRadius >= 0f)
        assertTrue(portraitAtMax.rightClusterRightEdge <= 1080f)
        assertTrue(portraitAtMax.shoulderY >= 0f)
        assertTrue(portraitAtMax.dpadCenterY + portraitAtMax.dpadRadius <= 2400f)

        // Spacious landscape screen: 1920px x 1080px at density 2f (960dp x 540dp)
        val landscape70 = VirtualControllerLayoutCalculator.compute(
            width = 1920f,
            height = 1080f,
            density = 2f,
            console = EmulatorConsole.SFC,
            scalePercent = 40, // below MIN_TOUCH_SCALE (70)
        )!!
        val landscape100 = VirtualControllerLayoutCalculator.compute(
            width = 1920f,
            height = 1080f,
            density = 2f,
            console = EmulatorConsole.SFC,
            scalePercent = 100,
        )!!
        val landscape150 = VirtualControllerLayoutCalculator.compute(
            width = 1920f,
            height = 1080f,
            density = 2f,
            console = EmulatorConsole.SFC,
            scalePercent = 150,
        )!!

        assertEquals(0.7f, landscape70.effectiveScale, 0.001f)
        assertEquals(1.0f, landscape100.effectiveScale, 0.001f)
        assertTrue(landscape150.effectiveScale > landscape100.effectiveScale)
        assertTrue(landscape70.dpadRadius < landscape100.dpadRadius)
        assertTrue(landscape100.dpadRadius < landscape150.dpadRadius)
        assertTrue(landscape150.dpadCenterX + landscape150.dpadRadius < landscape150.rightClusterLeftEdge)
    }

    @Test
    fun psLayout_placesShoulderButtonsAtTopWithoutOverlapsAndRespectsInsets() {
        val density = 3f
        // Motorola edge 60 pro-like landscape dimensions (2712x1220 px)
        val safeInsets = VirtualControllerSafeInsets(
            left = 108f, // e.g. 36dp camera cutout / gesture inset
            top = 0f,
            right = 72f, // e.g. 24dp gesture inset
            bottom = 48f,
            topLeftReservedBottom = 66f, // FPS overlay
            topRightReservedBottom = 144f, // 48dp topControls (1x + menu)
        )
        val metrics = VirtualControllerLayoutCalculator.compute(
            width = 2712f,
            height = 1220f,
            density = density,
            console = EmulatorConsole.PS,
            scalePercent = 100,
            safeInsets = safeInsets,
        )
        assertNotNull(metrics)
        metrics!!

        // Placed below topControls and FPS overlay
        assertTrue(metrics.psShoulderY >= safeInsets.topRightReservedBottom + 8f * density - 0.01f)
        // Inset from curved edges and cutout/gesture areas
        assertTrue(metrics.psLeftStartX >= safeInsets.left)
        assertTrue(metrics.psLeftStartX >= 20f * density)
        assertTrue(2712f - metrics.psRightEndX >= safeInsets.right)
        assertTrue(2712f - metrics.psRightEndX >= 20f * density)

        // L1/L2 on left, R2/R1 on right do not overlap each other
        val l2Right = metrics.psLeftStartX + 2f * metrics.psShoulderW + metrics.psShoulderGap
        val r2Left = metrics.psRightEndX - 2f * metrics.psShoulderW - metrics.psShoulderGap
        assertTrue(l2Right < r2Left)

        // Shoulder buttons stay strictly above D-pad and face button cluster
        val shoulderBottom = metrics.psShoulderY + metrics.psShoulderH
        val dpadTop = metrics.dpadCenterY - metrics.dpadRadius
        val faceTop = metrics.rightCenterY - metrics.btnRadius * 2.4f
        assertTrue(shoulderBottom < dpadTop)
        assertTrue(shoulderBottom < faceTop)

        // Also check 150% scale does not overlap D-pad or face buttons
        val maxScaleMetrics = VirtualControllerLayoutCalculator.compute(
            width = 2712f,
            height = 1220f,
            density = density,
            console = EmulatorConsole.PS,
            scalePercent = 150,
            safeInsets = safeInsets,
        )!!
        val maxShoulderBottom = maxScaleMetrics.psShoulderY + maxScaleMetrics.psShoulderH
        assertTrue(maxShoulderBottom < maxScaleMetrics.dpadCenterY - maxScaleMetrics.dpadRadius)
        assertTrue(maxShoulderBottom < maxScaleMetrics.rightCenterY - maxScaleMetrics.btnRadius * 2.4f)
    }

    @Test
    fun shoulderLatch_togglesOnTapAndReleasesOnSecondTapOrClear() {
        val latch = VirtualShoulderLatchState()

        // 1. Tap R1 -> latched ON
        val step1 = latch.update(setOf(KeyEvent.KEYCODE_BUTTON_R1), latchEnabled = true)
        assertEquals(setOf(KeyEvent.KEYCODE_BUTTON_R1), step1)
        assertTrue(latch.isLatched(KeyEvent.KEYCODE_BUTTON_R1))

        // 2. Lift finger -> R1 stays latched ON
        val step2 = latch.update(emptySet(), latchEnabled = true)
        assertEquals(setOf(KeyEvent.KEYCODE_BUTTON_R1), step2)
        assertTrue(latch.isLatched(KeyEvent.KEYCODE_BUTTON_R1))

        // 3. Tap L1 while R1 is latched -> both L1 and R1 latched
        val step3 = latch.update(setOf(KeyEvent.KEYCODE_BUTTON_L1), latchEnabled = true)
        assertEquals(setOf(KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_L1), step3)

        // 4. Tap R1 again -> R1 unlatched, L1 stays latched
        val step4 = latch.update(setOf(KeyEvent.KEYCODE_BUTTON_R1), latchEnabled = true)
        assertEquals(setOf(KeyEvent.KEYCODE_BUTTON_L1), step4)
        assertFalse(latch.isLatched(KeyEvent.KEYCODE_BUTTON_R1))

        // 5. Hold R1 continuously -> does not re-toggle until lifted
        val step5 = latch.update(setOf(KeyEvent.KEYCODE_BUTTON_R1), latchEnabled = true)
        assertEquals(setOf(KeyEvent.KEYCODE_BUTTON_L1), step5)
        assertFalse(latch.isLatched(KeyEvent.KEYCODE_BUTTON_R1))

        // 6. clear() (menu / state load / reset / exit) -> releases all
        latch.clear()
        assertFalse(latch.isLatched(KeyEvent.KEYCODE_BUTTON_L1))
        assertEquals(emptySet<Int>(), latch.update(emptySet(), latchEnabled = true))
    }

    @Test
    fun shoulderLatch_whenDisabled_behavesAsMomentaryHold() {
        val latch = VirtualShoulderLatchState()

        val down = latch.update(setOf(KeyEvent.KEYCODE_BUTTON_R1), latchEnabled = false)
        assertEquals(setOf(KeyEvent.KEYCODE_BUTTON_R1), down)
        assertFalse(latch.isLatched(KeyEvent.KEYCODE_BUTTON_R1))

        val up = latch.update(emptySet(), latchEnabled = false)
        assertEquals(emptySet<Int>(), up)
    }
}
