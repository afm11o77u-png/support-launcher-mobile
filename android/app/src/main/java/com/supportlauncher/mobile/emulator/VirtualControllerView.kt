package com.supportlauncher.mobile.emulator

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

class VirtualControllerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var console: EmulatorConsole = EmulatorConsole.SFC
        set(value) {
            field = value
            updateButtonLayout()
            invalidate()
        }

    var opacityPercent: Int = 65
        set(value) {
            field = value.coerceIn(15, 100)
            invalidate()
        }

    var dpadMode: String = EmulatorPrefs.DPAD_MODE_4WAY_LATEST
        set(value) {
            val normalized = EmulatorPrefs.normalizeDpadMode(value)
            if (field != normalized) {
                field = normalized
                dpadTracker.clear()
                releaseDpadKeys()
            }
        }

    var scalePercent: Int = EmulatorPrefs.DEFAULT_TOUCH_SCALE
        set(value) {
            val clamped = value.coerceIn(EmulatorPrefs.MIN_TOUCH_SCALE, EmulatorPrefs.MAX_TOUCH_SCALE)
            if (field != clamped) {
                field = clamped
                updateButtonLayout()
                invalidate()
            }
        }

    var lrLatchEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (!value) {
                    releaseLatchedShoulderKeys()
                }
            }
        }

    var safeInsets: VirtualControllerSafeInsets = VirtualControllerSafeInsets()
        set(value) {
            if (field != value) {
                field = value
                updateButtonLayout()
                invalidate()
            }
        }

    var onKeyStateChanged: ((keyCode: Int, isDown: Boolean) -> Unit)? = null

    private data class PadButton(
        val keyCode: Int,
        val label: String,
        val rect: RectF = RectF(),
        val isCircle: Boolean = true,
        val accentColor: Int = Color.rgb(47, 191, 155),
    )

    private val buttons = mutableListOf<PadButton>()
    private val dpadCenter = FloatArray(2)
    private var dpadRadius = 0f

    private val activeKeys = mutableSetOf<Int>()
    private val dpadTracker = VirtualDpadTracker()
    private val shoulderLatchState = VirtualShoulderLatchState()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateButtonLayout()
    }

    private fun updateButtonLayout() {
        buttons.clear()
        val w = width.toFloat()
        val h = height.toFloat()
        val density = resources.displayMetrics.density
        val metrics = VirtualControllerLayoutCalculator.compute(
            width = w,
            height = h,
            density = density,
            console = console,
            scalePercent = scalePercent,
            safeInsets = safeInsets,
        ) ?: return

        dpadRadius = metrics.dpadRadius
        dpadCenter[0] = metrics.dpadCenterX
        dpadCenter[1] = metrics.dpadCenterY

        val btnRadius = metrics.btnRadius
        val rightCenterX = metrics.rightCenterX
        val rightCenterY = metrics.rightCenterY
        val padMargin = metrics.padMargin

        if (console == EmulatorConsole.FC) {
            val spread = btnRadius * 1.45f
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_B,
                    label = "B",
                    rect = circleRect(rightCenterX - spread * 0.7f, rightCenterY + spread * 0.25f, btnRadius),
                    accentColor = Color.rgb(220, 72, 72),
                ),
            )
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_A,
                    label = "A",
                    rect = circleRect(rightCenterX + spread * 0.85f, rightCenterY - spread * 0.25f, btnRadius),
                    accentColor = Color.rgb(220, 72, 72),
                ),
            )
        } else if (console == EmulatorConsole.PS) {
            val diamond = btnRadius * 1.4f
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_Y,
                    label = "□",
                    rect = circleRect(rightCenterX - diamond, rightCenterY, btnRadius),
                    accentColor = Color.rgb(214, 108, 178),
                ),
            )
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_X,
                    label = "△",
                    rect = circleRect(rightCenterX, rightCenterY - diamond, btnRadius),
                    accentColor = Color.rgb(58, 178, 118),
                ),
            )
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_B,
                    label = "×",
                    rect = circleRect(rightCenterX, rightCenterY + diamond, btnRadius),
                    accentColor = Color.rgb(72, 134, 224),
                ),
            )
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_A,
                    label = "○",
                    rect = circleRect(rightCenterX + diamond, rightCenterY, btnRadius),
                    accentColor = Color.rgb(220, 72, 72),
                ),
            )

            // L1 / L2 / R1 / R2 shoulder buttons placed at upper-left and upper-right
            val psShoulderW = metrics.psShoulderW
            val psShoulderH = metrics.psShoulderH
            val psShoulderY = metrics.psShoulderY
            val psLeftStartX = metrics.psLeftStartX
            val psRightEndX = metrics.psRightEndX
            val psGap = metrics.psShoulderGap
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_L1,
                    label = "L1",
                    rect = RectF(psLeftStartX, psShoulderY, psLeftStartX + psShoulderW, psShoulderY + psShoulderH),
                    isCircle = false,
                ),
            )
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_L2,
                    label = "L2",
                    rect = RectF(
                        psLeftStartX + psShoulderW + psGap,
                        psShoulderY,
                        psLeftStartX + 2f * psShoulderW + psGap,
                        psShoulderY + psShoulderH,
                    ),
                    isCircle = false,
                ),
            )
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_R2,
                    label = "R2",
                    rect = RectF(
                        psRightEndX - 2f * psShoulderW - psGap,
                        psShoulderY,
                        psRightEndX - psShoulderW - psGap,
                        psShoulderY + psShoulderH,
                    ),
                    isCircle = false,
                ),
            )
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_R1,
                    label = "R1",
                    rect = RectF(psRightEndX - psShoulderW, psShoulderY, psRightEndX, psShoulderY + psShoulderH),
                    isCircle = false,
                ),
            )
        } else {
            val diamond = btnRadius * 1.4f
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_Y,
                    label = "Y",
                    rect = circleRect(rightCenterX - diamond, rightCenterY, btnRadius),
                    accentColor = Color.rgb(58, 178, 118),
                ),
            )
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_X,
                    label = "X",
                    rect = circleRect(rightCenterX, rightCenterY - diamond, btnRadius),
                    accentColor = Color.rgb(72, 134, 224),
                ),
            )
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_B,
                    label = "B",
                    rect = circleRect(rightCenterX, rightCenterY + diamond, btnRadius),
                    accentColor = Color.rgb(224, 184, 56),
                ),
            )
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_A,
                    label = "A",
                    rect = circleRect(rightCenterX + diamond, rightCenterY, btnRadius),
                    accentColor = Color.rgb(220, 72, 72),
                ),
            )

            // L / R shoulder buttons
            val shoulderW = metrics.shoulderW
            val shoulderH = metrics.shoulderH
            val shoulderY = metrics.shoulderY
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_L1,
                    label = "L",
                    rect = RectF(padMargin, shoulderY, padMargin + shoulderW, shoulderY + shoulderH),
                    isCircle = false,
                ),
            )
            buttons.add(
                PadButton(
                    keyCode = KeyEvent.KEYCODE_BUTTON_R1,
                    label = "R",
                    rect = RectF(w - padMargin - shoulderW, shoulderY, w - padMargin, shoulderY + shoulderH),
                    isCircle = false,
                ),
            )
        }

        // SELECT / START
        val pillW = metrics.pillW
        val pillH = metrics.pillH
        val pillGap = metrics.pillGap
        val pillY = h - padMargin - pillH
        val midX = w * 0.5f
        buttons.add(
            PadButton(
                keyCode = KeyEvent.KEYCODE_BUTTON_SELECT,
                label = "SELECT",
                rect = RectF(midX - pillW - pillGap * 0.5f, pillY, midX - pillGap * 0.5f, pillY + pillH),
                isCircle = false,
            ),
        )
        buttons.add(
            PadButton(
                keyCode = KeyEvent.KEYCODE_BUTTON_START,
                label = "START",
                rect = RectF(midX + pillGap * 0.5f, pillY, midX + pillW + pillGap * 0.5f, pillY + pillH),
                isCircle = false,
            ),
        )
    }

    private fun circleRect(cx: Float, cy: Float, r: Float): RectF =
        RectF(cx - r, cy - r, cx + r, cy + r)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val alphaFactor = opacityPercent / 100f
        val baseFillAlpha = (110 * alphaFactor).toInt().coerceIn(20, 220)
        val activeFillAlpha = (210 * alphaFactor).toInt().coerceIn(60, 255)
        val strokeAlpha = (190 * alphaFactor).toInt().coerceIn(40, 255)

        // Draw D-Pad base circle
        val cx = dpadCenter[0]
        val cy = dpadCenter[1]
        if (dpadRadius > 0f) {
            fillPaint.color = Color.argb(baseFillAlpha, 26, 36, 33)
            strokePaint.color = Color.argb(strokeAlpha, 148, 163, 184)
            canvas.drawCircle(cx, cy, dpadRadius, fillPaint)
            canvas.drawCircle(cx, cy, dpadRadius, strokePaint)

            val arm = dpadRadius * 0.34f
            drawDpadArm(canvas, cx, cy - dpadRadius * 0.58f, arm, KeyEvent.KEYCODE_DPAD_UP, "▲", activeFillAlpha, strokeAlpha)
            drawDpadArm(canvas, cx, cy + dpadRadius * 0.58f, arm, KeyEvent.KEYCODE_DPAD_DOWN, "▼", activeFillAlpha, strokeAlpha)
            drawDpadArm(canvas, cx - dpadRadius * 0.58f, cy, arm, KeyEvent.KEYCODE_DPAD_LEFT, "◀", activeFillAlpha, strokeAlpha)
            drawDpadArm(canvas, cx + dpadRadius * 0.58f, cy, arm, KeyEvent.KEYCODE_DPAD_RIGHT, "▶", activeFillAlpha, strokeAlpha)
        }

        // Draw action & system buttons
        for (btn in buttons) {
            val latched = lrLatchEnabled && shoulderLatchState.isLatched(btn.keyCode)
            val pressed = btn.keyCode in activeKeys
            val r = Color.red(btn.accentColor)
            val g = Color.green(btn.accentColor)
            val b = Color.blue(btn.accentColor)
            if (latched) {
                val latchedFillAlpha = (235 * alphaFactor).toInt().coerceIn(90, 255)
                fillPaint.color = Color.argb(latchedFillAlpha, 56, 224, 176)
                strokePaint.color = Color.argb(255, 225, 255, 245)
                strokePaint.strokeWidth = 5f
            } else {
                fillPaint.color = if (pressed) {
                    Color.argb(activeFillAlpha, r, g, b)
                } else {
                    Color.argb(baseFillAlpha, 26, 36, 33)
                }
                strokePaint.color = Color.argb(strokeAlpha, r, g, b)
                strokePaint.strokeWidth = 3f
            }

            if (btn.isCircle) {
                val br = btn.rect.width() * 0.5f
                canvas.drawCircle(btn.rect.centerX(), btn.rect.centerY(), br, fillPaint)
                canvas.drawCircle(btn.rect.centerX(), btn.rect.centerY(), br, strokePaint)
            } else {
                val corner = btn.rect.height() * 0.38f
                canvas.drawRoundRect(btn.rect, corner, corner, fillPaint)
                canvas.drawRoundRect(btn.rect, corner, corner, strokePaint)
            }

            textPaint.color = if (latched) Color.argb(255, 255, 255, 255) else Color.argb(strokeAlpha, 240, 248, 245)
            textPaint.textSize = if (btn.label.length > 2) btn.rect.height() * 0.44f else btn.rect.height() * 0.42f
            val fm = textPaint.fontMetrics
            val textY = btn.rect.centerY() - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(btn.label, btn.rect.centerX(), textY, textPaint)
        }
    }

    private fun drawDpadArm(
        canvas: Canvas,
        x: Float,
        y: Float,
        radius: Float,
        keyCode: Int,
        glyph: String,
        activeFillAlpha: Int,
        strokeAlpha: Int,
    ) {
        if (keyCode in activeKeys) {
            fillPaint.color = Color.argb(activeFillAlpha, 47, 191, 155)
            canvas.drawCircle(x, y, radius, fillPaint)
        }
        textPaint.color = Color.argb(strokeAlpha, 220, 232, 228)
        textPaint.textSize = radius * 0.85f
        val fm = textPaint.fontMetrics
        canvas.drawText(glyph, x, y - (fm.ascent + fm.descent) * 0.5f, textPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val upIndex = when (action) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> -1
            MotionEvent.ACTION_POINTER_UP -> event.actionIndex
            else -> -2
        }

        val touchedButtons = mutableSetOf<Int>()
        val dpadPointers = mutableListOf<VirtualDpadTracker.PointerPoint>()
        if (upIndex != -1) {
            for (i in 0 until event.pointerCount) {
                if (i == upIndex) continue
                val x = event.getX(i)
                val y = event.getY(i)
                dpadPointers.add(
                    VirtualDpadTracker.PointerPoint(
                        pointerId = event.getPointerId(i),
                        dx = x - dpadCenter[0],
                        dy = y - dpadCenter[1],
                    ),
                )
                collectButtonKeysForPoint(x, y, touchedButtons)
            }
        }

        val nextKeys = mutableSetOf<Int>()
        if (lrLatchEnabled) {
            val touchedShoulders = touchedButtons.filter { it in VirtualShoulderLatchState.SHOULDER_KEY_CODES }.toSet()
            val nonShoulderButtons = touchedButtons - VirtualShoulderLatchState.SHOULDER_KEY_CODES
            val latchedShoulders = shoulderLatchState.update(touchedShoulders, latchEnabled = true)
            nextKeys.addAll(nonShoulderButtons)
            nextKeys.addAll(latchedShoulders)
        } else {
            shoulderLatchState.clear()
            nextKeys.addAll(touchedButtons)
        }

        nextKeys.addAll(dpadTracker.resolveKeys(dpadPointers, dpadRadius, dpadMode))

        val changed = nextKeys != activeKeys
        if (changed) {
            val released = activeKeys - nextKeys
            val pressed = nextKeys - activeKeys
            activeKeys.clear()
            activeKeys.addAll(nextKeys)
            for (key in released) onKeyStateChanged?.invoke(key, false)
            for (key in pressed) onKeyStateChanged?.invoke(key, true)
            invalidate()
        }
        return true
    }

    private fun collectButtonKeysForPoint(x: Float, y: Float, out: MutableSet<Int>) {
        // Ignore points inside D-pad hit area so thumb slides don't trigger nearby buttons
        if (dpadRadius > 0f && hypot(x - dpadCenter[0], y - dpadCenter[1]) <= dpadRadius * 1.45f) {
            return
        }

        // Check buttons (with slight hit padding)
        val pad = 10f
        for (btn in buttons) {
            if (x >= btn.rect.left - pad && x <= btn.rect.right + pad &&
                y >= btn.rect.top - pad && y <= btn.rect.bottom + pad
            ) {
                out.add(btn.keyCode)
            }
        }
    }

    private fun releaseDpadKeys() {
        val dpadKeys = activeKeys.filter {
            it == KeyEvent.KEYCODE_DPAD_UP ||
                it == KeyEvent.KEYCODE_DPAD_DOWN ||
                it == KeyEvent.KEYCODE_DPAD_LEFT ||
                it == KeyEvent.KEYCODE_DPAD_RIGHT
        }
        if (dpadKeys.isEmpty()) return
        activeKeys.removeAll(dpadKeys.toSet())
        for (key in dpadKeys) onKeyStateChanged?.invoke(key, false)
        invalidate()
    }

    private fun releaseLatchedShoulderKeys() {
        val latched = VirtualShoulderLatchState.SHOULDER_KEY_CODES.filter { shoulderLatchState.isLatched(it) }
        shoulderLatchState.clear()
        val toRelease = latched.filter { it in activeKeys }
        if (toRelease.isEmpty()) {
            invalidate()
            return
        }
        activeKeys.removeAll(toRelease.toSet())
        for (key in toRelease) onKeyStateChanged?.invoke(key, false)
        invalidate()
    }

    fun releaseAll() {
        dpadTracker.clear()
        shoulderLatchState.clear()
        if (activeKeys.isEmpty()) return
        val copy = activeKeys.toList()
        activeKeys.clear()
        for (key in copy) onKeyStateChanged?.invoke(key, false)
        invalidate()
    }
}

/**
 * Manages tap-to-latch state for shoulder buttons (L1, L2, R1, R2).
 * When enabled, each new touch on a shoulder button toggles its latched state;
 * when disabled, shoulder buttons behave as standard momentary holds.
 */
class VirtualShoulderLatchState {
    private val latchedKeys = mutableSetOf<Int>()
    private val previousTouchedKeys = mutableSetOf<Int>()

    fun update(touchedShoulderKeys: Set<Int>, latchEnabled: Boolean): Set<Int> {
        if (!latchEnabled) {
            latchedKeys.clear()
            previousTouchedKeys.clear()
            return touchedShoulderKeys
        }
        val newlyTouched = touchedShoulderKeys - previousTouchedKeys
        for (key in newlyTouched) {
            if (key in latchedKeys) {
                latchedKeys.remove(key)
            } else {
                latchedKeys.add(key)
            }
        }
        previousTouchedKeys.clear()
        previousTouchedKeys.addAll(touchedShoulderKeys)
        return latchedKeys.toSet()
    }

    fun isLatched(keyCode: Int): Boolean = keyCode in latchedKeys

    fun clear() {
        latchedKeys.clear()
        previousTouchedKeys.clear()
    }

    companion object {
        val SHOULDER_KEY_CODES = setOf(
            KeyEvent.KEYCODE_BUTTON_L1,
            KeyEvent.KEYCODE_BUTTON_L2,
            KeyEvent.KEYCODE_BUTTON_R1,
            KeyEvent.KEYCODE_BUTTON_R2,
        )
    }
}

/**
 * Tracks D-pad touch pointers and resolves active DPAD KeyEvent codes.
 * Supports 4-way latest-priority mode (with press-order stack) and 8-way mode.
 */
class VirtualDpadTracker {
    data class PointerPoint(
        val pointerId: Int,
        val dx: Float,
        val dy: Float,
    )

    private val fourWayStack = mutableListOf<Pair<Int, Int>>()

    fun resolveKeys(
        pointers: List<PointerPoint>,
        dpadRadius: Float,
        dpadMode: String,
    ): Set<Int> {
        if (dpadRadius <= 0f) {
            fourWayStack.clear()
            return emptySet()
        }
        val hitRadius = dpadRadius * 1.45f
        val deadzone = dpadRadius * 0.2f

        if (dpadMode == EmulatorPrefs.DPAD_MODE_8WAY) {
            fourWayStack.clear()
            val out = mutableSetOf<Int>()
            for (p in pointers) {
                if (hypot(p.dx, p.dy) > hitRadius) continue
                if (p.dx <= -deadzone) out.add(KeyEvent.KEYCODE_DPAD_LEFT)
                else if (p.dx >= deadzone) out.add(KeyEvent.KEYCODE_DPAD_RIGHT)
                if (p.dy <= -deadzone) out.add(KeyEvent.KEYCODE_DPAD_UP)
                else if (p.dy >= deadzone) out.add(KeyEvent.KEYCODE_DPAD_DOWN)
            }
            return out
        }

        // 4-way latest-priority mode
        val currentDirs = LinkedHashMap<Int, Int>()
        for (p in pointers) {
            val dir = resolve4WayDirection(p.dx, p.dy, hitRadius, deadzone)
            if (dir != null) {
                currentDirs[p.pointerId] = dir
            }
        }

        // Remove pointers that lifted, left the D-pad, or entered deadzone
        fourWayStack.removeAll { (id, _) -> id !in currentDirs }

        // Keep existing position if direction is unchanged; promote to latest if newly pressed or changed
        for ((id, dir) in currentDirs) {
            val existingIdx = fourWayStack.indexOfFirst { it.first == id }
            if (existingIdx >= 0) {
                if (fourWayStack[existingIdx].second != dir) {
                    fourWayStack.removeAt(existingIdx)
                    fourWayStack.add(id to dir)
                }
            } else {
                fourWayStack.add(id to dir)
            }
        }

        val activeDir = fourWayStack.lastOrNull()?.second
        return if (activeDir != null) setOf(activeDir) else emptySet()
    }

    fun clear() {
        fourWayStack.clear()
    }

    companion object {
        fun resolve4WayDirection(
            dx: Float,
            dy: Float,
            hitRadius: Float,
            deadzone: Float,
        ): Int? {
            val dist = hypot(dx, dy)
            if (dist > hitRadius || dist < deadzone) return null
            return if (abs(dx) >= abs(dy)) {
                if (dx < 0f) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            } else {
                if (dy < 0f) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
            }
        }
    }
}

data class VirtualControllerSafeInsets(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 0f,
    val bottom: Float = 0f,
    val topLeftReservedBottom: Float = 0f,
    val topRightReservedBottom: Float = 0f,
)

data class VirtualControllerMetrics(
    val effectiveScale: Float,
    val dpadCenterX: Float,
    val dpadCenterY: Float,
    val dpadRadius: Float,
    val btnRadius: Float,
    val rightCenterX: Float,
    val rightCenterY: Float,
    val rightClusterLeftEdge: Float,
    val rightClusterRightEdge: Float,
    val shoulderW: Float,
    val shoulderH: Float,
    val shoulderY: Float,
    val psShoulderW: Float,
    val psShoulderH: Float,
    val psShoulderY: Float,
    val psLeftStartX: Float,
    val psRightEndX: Float,
    val psShoulderGap: Float,
    val pillW: Float,
    val pillH: Float,
    val pillGap: Float,
    val padMargin: Float,
)

object VirtualControllerLayoutCalculator {
    fun compute(
        width: Float,
        height: Float,
        density: Float,
        console: EmulatorConsole,
        scalePercent: Int,
        safeInsets: VirtualControllerSafeInsets = VirtualControllerSafeInsets(),
    ): VirtualControllerMetrics? {
        if (width <= 0f || height <= 0f || density <= 0f) return null

        val isLandscape = width > height
        val padMargin = 20f * density
        val requestedScale = scalePercent.coerceIn(
            EmulatorPrefs.MIN_TOUCH_SCALE,
            EmulatorPrefs.MAX_TOUCH_SCALE,
        ) / 100f

        val baseSize = min(width, height)
        val baseDpadRadius = (if (isLandscape) baseSize * 0.19f else width * 0.17f)
            .coerceIn(56f * density, 104f * density)
        val baseBtnRadius = (baseDpadRadius * 0.38f).coerceIn(22f * density, 38f * density)
        val bottomOffset = if (isLandscape) 12f * density else 32f * density

        val rightHalfFactor = if (console == EmulatorConsole.FC) 1.45f * 0.85f + 1f else 2.4f
        val leftHalfFactor = if (console == EmulatorConsole.FC) 1.45f * 0.7f + 1f else 2.4f
        val rightSpanFactor = rightHalfFactor + leftHalfFactor

        val availableWidth = (width - 2f * padMargin).coerceAtLeast(1f)
        val minCenterGap = 16f * density
        val baseHorizontalSpan = 2f * baseDpadRadius + baseBtnRadius * rightSpanFactor
        val maxHorizontalSpan = (availableWidth - minCenterGap).coerceAtLeast(availableWidth * 0.5f)
        val maxScaleX = maxHorizontalSpan / baseHorizontalSpan

        val availableHeight = if (isLandscape) {
            (height - 2f * padMargin).coerceAtLeast(1f)
        } else {
            (height * 0.52f - padMargin).coerceAtLeast(1f)
        }
        val fixedVerticalPad = bottomOffset + 12f * density +
            (if (console == EmulatorConsole.FC) 0f else 18f * density)
        val baseVerticalSpan = 2f * baseDpadRadius +
            (if (console == EmulatorConsole.FC) 0f else baseBtnRadius * 1.05f)
        val maxVerticalSpan = (availableHeight - fixedVerticalPad).coerceAtLeast(availableHeight * 0.5f)
        val maxScaleY = maxVerticalSpan / baseVerticalSpan

        val effectiveScale = min(requestedScale, min(maxScaleX, maxScaleY)).coerceAtLeast(0.4f)

        val dpadRadius = baseDpadRadius * effectiveScale
        val btnRadius = baseBtnRadius * effectiveScale
        val dpadCenterX = padMargin + dpadRadius
        val dpadCenterY = height - padMargin - dpadRadius - bottomOffset

        val rightCenterX = width - padMargin - btnRadius * rightHalfFactor
        val rightCenterY = dpadCenterY
        val rightClusterLeftEdge = rightCenterX - btnRadius * leftHalfFactor
        val rightClusterRightEdge = rightCenterX + btnRadius * rightHalfFactor

        val shoulderW = btnRadius * 2.3f
        val shoulderH = btnRadius * 1.05f
        val shoulderY = (dpadCenterY - dpadRadius - shoulderH - 18f * density).coerceAtLeast(12f * density)

        // PS shoulder buttons (L1/L2/R1/R2) are placed near the top-left and top-right,
        // inset from curved edges, display cutouts, system gesture areas, and top bar overlays.
        val minEdgeInset = 20f * density
        val psLeftStartX = maxOf(minEdgeInset, safeInsets.left)
        val psRightEndX = (width - maxOf(minEdgeInset, safeInsets.right)).coerceAtLeast(psLeftStartX + 48f * density)
        val psShoulderGap = 8f * density * effectiveScale
        val maxPairSpan = ((psRightEndX - psLeftStartX - psShoulderGap * 3f) * 0.25f).coerceAtLeast(24f * density)
        val psShoulderW = min(shoulderW, maxPairSpan)
        val psShoulderH = shoulderH
        val minTop = maxOf(16f * density, safeInsets.top)
        val reservedTop = maxOf(safeInsets.topLeftReservedBottom, safeInsets.topRightReservedBottom)
        val psShoulderYCandidate = maxOf(minTop, if (reservedTop > 0f) reservedTop + 8f * density else 0f)
        val dpadTop = dpadCenterY - dpadRadius
        val faceTop = rightCenterY - btnRadius * 2.4f
        val maxShoulderBottom = min(dpadTop, faceTop) - 8f * density
        val psShoulderY = psShoulderYCandidate.coerceAtMost((maxShoulderBottom - psShoulderH).coerceAtLeast(minTop))

        val rawPillW = 58f * density * effectiveScale
        val pillH = 26f * density * effectiveScale
        val pillGap = 14f * density * effectiveScale
        val pillW = min(rawPillW, ((availableWidth - pillGap) * 0.5f).coerceAtLeast(24f * density))

        return VirtualControllerMetrics(
            effectiveScale = effectiveScale,
            dpadCenterX = dpadCenterX,
            dpadCenterY = dpadCenterY,
            dpadRadius = dpadRadius,
            btnRadius = btnRadius,
            rightCenterX = rightCenterX,
            rightCenterY = rightCenterY,
            rightClusterLeftEdge = rightClusterLeftEdge,
            rightClusterRightEdge = rightClusterRightEdge,
            shoulderW = shoulderW,
            shoulderH = shoulderH,
            shoulderY = shoulderY,
            psShoulderW = psShoulderW,
            psShoulderH = psShoulderH,
            psShoulderY = psShoulderY,
            psLeftStartX = psLeftStartX,
            psRightEndX = psRightEndX,
            psShoulderGap = psShoulderGap,
            pillW = pillW,
            pillH = pillH,
            pillGap = pillGap,
            padMargin = padMargin,
        )
    }
}
