package com.supportlauncher.mobile.emulator

import android.content.Context
import android.graphics.PixelFormat
import android.util.Log
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

class DuckStationSurfaceView(context: Context) : SurfaceView(context), SurfaceHolder.Callback, DefaultLifecycleObserver {

    private var hasRomLoaded = false
    @Volatile
    var isUserPaused = false
    private var onSurfaceReadyCallback: (() -> Unit)? = null
    private var aspectRatio: String = PsRendererLogic.DEFAULT_ASPECT_RATIO

    init {
        setZOrderMediaOverlay(true)
        holder.setFormat(PixelFormat.RGBA_8888)
        holder.addCallback(this)
    }

    fun setAspectRatio(ratio: String) {
        val normalized = PsRendererLogic.normalizeAspectRatio(ratio)
        if (aspectRatio != normalized) {
            aspectRatio = normalized
            requestLayout()
        }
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

        val rect = PsRendererLogic.calculateDisplayRect(availWidth, availHeight, aspectRatio)
        setMeasuredDimension(rect.width, rect.height)
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val frame = holder.surfaceFrame
        Log.i(TAG, "surfaceCreated: frame=${frame.width()}x${frame.height()} aspect=$aspectRatio")
        DuckStationNative.nativeSetSurface(holder.surface, frame.width(), frame.height())
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        val rect = PsRendererLogic.calculateDisplayRect(width, height, aspectRatio)
        Log.i(
            TAG,
            "surfaceChanged: surface=${width}x${height} aspect=$aspectRatio displayRect=(${rect.x},${rect.y},${rect.width},${rect.height})",
        )
        DuckStationNative.nativeSetSurface(holder.surface, width, height)
        if (width > 0 && height > 0 && holder.surface.isValid) {
            val callback = onSurfaceReadyCallback
            onSurfaceReadyCallback = null
            callback?.invoke()
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        Log.i(TAG, "surfaceDestroyed")
        DuckStationNative.nativeSetSurface(null, 0, 0)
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

    companion object {
        private const val TAG = "DuckStationSurface"
    }
}
