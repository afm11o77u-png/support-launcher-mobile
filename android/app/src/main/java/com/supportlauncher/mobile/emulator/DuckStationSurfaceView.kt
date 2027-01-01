package com.supportlauncher.mobile.emulator

import android.content.Context
import android.graphics.PixelFormat
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlin.math.roundToInt

class DuckStationSurfaceView(context: Context) : SurfaceView(context), SurfaceHolder.Callback, DefaultLifecycleObserver {

    private var hasRomLoaded = false
    @Volatile
    var isUserPaused = false
    private var onSurfaceReadyCallback: (() -> Unit)? = null

    init {
        setZOrderMediaOverlay(true)
        holder.setFormat(PixelFormat.RGBA_8888)
        holder.addCallback(this)
    }

    fun setOnSurfaceReadyListener(listener: () -> Unit) {
        onSurfaceReadyCallback = listener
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

        // Standard 4:3 PlayStation aspect ratio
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
        DuckStationNative.nativeSetSurface(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        DuckStationNative.nativeSetSurface(holder.surface)
        if (width > 0 && height > 0 && holder.surface.isValid) {
            val callback = onSurfaceReadyCallback
            onSurfaceReadyCallback = null
            callback?.invoke()
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        DuckStationNative.nativeSetSurface(null)
    }

    override fun onPause(owner: LifecycleOwner) {
        if (hasRomLoaded) {
            DuckStationNative.nativePause()
        }
    }

    override fun onResume(owner: LifecycleOwner) {
        if (hasRomLoaded && !isUserPaused) {
            DuckStationNative.nativeResume()
        }
    }
}
