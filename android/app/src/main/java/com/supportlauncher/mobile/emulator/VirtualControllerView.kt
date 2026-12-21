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
        if (w <= 0f || h <= 0f) return

        val isLandscape = w > h
        val density = resources.displayMetrics.density
        val padMargin = 20f * density

        val baseSize = min(w, h)
        dpadRadius = (if (isLandscape) baseSize * 0.19f else w * 0.17f).coerceIn(56f * density, 104f * density)

        val dpadX = padMargin + dpadRadius
        val dpadY = h - padMargin - dpadRadius - (if (isLandscape) 12f * density else 32f * density)
        dpadCenter[0] = dpadX
        dpadCenter[1] = dpadY

        val btnRadius = (dpadRadius * 0.38f).coerceIn(22f * density, 38f * density)
        val rightCenterX = w - padMargin - btnRadius * 2.2f
        val rightCenterY = dpadY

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
            val shoulderW = btnRadius * 2.3f
            val shoulderH = btnRadius * 1.05f
            val shoulderY = (dpadY - dpadRadius - shoulderH - 18f * density).coerceAtLeast(12f * density)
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
        val pillW = 58f * density
        val pillH = 26f * density
        val pillGap = 14f * density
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
            val pressed = btn.keyCode in activeKeys
            val r = Color.red(btn.accentColor)
            val g = Color.green(btn.accentColor)
            val b = Color.blue(btn.accentColor)
            fillPaint.color = if (pressed) {
                Color.argb(activeFillAlpha, r, g, b)
            } else {
                Color.argb(baseFillAlpha, 26, 36, 33)
            }
            strokePaint.color = Color.argb(strokeAlpha, r, g, b)

            if (btn.isCircle) {
                val br = btn.rect.width() * 0.5f
                canvas.drawCircle(btn.rect.centerX(), btn.rect.centerY(), br, fillPaint)
                canvas.drawCircle(btn.rect.centerX(), btn.rect.centerY(), br, strokePaint)
            } else {
                val corner = btn.rect.height() * 0.38f
                canvas.drawRoundRect(btn.rect, corner, corner, fillPaint)
                canvas.drawRoundRect(btn.rect, corner, corner, strokePaint)
            }

            textPaint.color = Color.argb(strokeAlpha, 240, 248, 245)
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

        val nextKeys = mutableSetOf<Int>()
        if (upIndex != -1) {
            for (i in 0 until event.pointerCount) {
                if (i == upIndex) continue
                collectKeysForPoint(event.getX(i), event.getY(i), nextKeys)
            }
        }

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

    private fun collectKeysForPoint(x: Float, y: Float, out: MutableSet<Int>) {
        // Check D-pad (with generous outer margin for thumb sliding)
        val dx = x - dpadCenter[0]
        val dy = y - dpadCenter[1]
        val dist = hypot(dx, dy)
        if (dpadRadius > 0f && dist <= dpadRadius * 1.45f) {
            val deadzone = dpadRadius * 0.2f
            if (dx <= -deadzone) out.add(KeyEvent.KEYCODE_DPAD_LEFT)
            else if (dx >= deadzone) out.add(KeyEvent.KEYCODE_DPAD_RIGHT)
            if (dy <= -deadzone) out.add(KeyEvent.KEYCODE_DPAD_UP)
            else if (dy >= deadzone) out.add(KeyEvent.KEYCODE_DPAD_DOWN)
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

    fun releaseAll() {
        if (activeKeys.isEmpty()) return
        val copy = activeKeys.toList()
        activeKeys.clear()
        for (key in copy) onKeyStateChanged?.invoke(key, false)
        invalidate()
    }
}
