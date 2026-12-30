package com.supportlauncher.mobile.emulator

import android.content.Context
import android.graphics.PixelFormat
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlin.math.roundToInt

class Mesen2SurfaceView(context: Context) : SurfaceView(context), SurfaceHolder.Callback, DefaultLifecycleObserver {

    private var hasRomLoaded = false

    init {
        setZOrderMediaOverlay(true)
        holder.setFormat(PixelFormat.RGBA_8888)
        holder.addCallback(this)
    }

    fun markRomLoaded() {
        hasRomLoaded = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availWidth = MeasureSpec.getSize(widthMeasureSpec)
        val availHeight = MeasureSpec.getSize(heightMeasureSpec)
        if (availWidth <= 0 || availHeight <= 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }

        // Standard 4:3 NTSC NES aspect ratio
        val targetAspect = 4f / 3f
        val viewAspect = availWidth.toFloat() / availHeight.toFloat()
        val (measuredW, measuredH) = if (viewAspect > targetAspect) {
            (availHeight * targetAspect).roundToInt() to availHeight
        } else {
            availWidth to (availWidth / targetAspect).roundToInt()
        }
        setMeasuredDimension(measuredW, measuredH)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        Mesen2Native.nativeSetSurface(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        Mesen2Native.nativeSetSurface(holder.surface)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        Mesen2Native.nativeSetSurface(null)
    }

    override fun onPause(owner: LifecycleOwner) {
        if (hasRomLoaded) {
            Mesen2Native.nativePause()
        }
    }

    override fun onResume(owner: LifecycleOwner) {
        if (hasRomLoaded) {
            Mesen2Native.nativeResume()
        }
    }
}
