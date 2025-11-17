package com.motiondetector

import android.content.Context
import android.graphics.SurfaceTexture
import android.util.AttributeSet
import android.util.Log
import android.view.TextureView
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout

class CameraPreview @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : TextureView(context, attrs, defStyle), TextureView.SurfaceTextureListener {

    companion object {
        private const val TAG = "CameraPreview"
    }

    interface PreviewCallback {
        fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int)
        fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int)
        fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean
        fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture)
    }

    private var callback: PreviewCallback? = null
    private var isAvailable = false

    init {
        surfaceTextureListener = this
    }

    fun setCallback(callback: PreviewCallback) {
        this.callback = callback
    }

    /**
     * Set the actual camera resolution to prevent distortion by setting aspect ratio on layout params.
     */
    fun setCameraResolution(width: Int, height: Int) {
        if (width <= 0 || height <= 0) {
            Log.w(TAG, "Invalid camera resolution: ${width}x$height")
            return
        }

        // Must be run on UI thread
        post {
            val lp = layoutParams as? ConstraintLayout.LayoutParams
            if (lp != null) {
                // Set the dimension ratio. The layout is constrained by height percentage,
                // so width will be adjusted automatically.
                lp.dimensionRatio = "$width:$height"
                layoutParams = lp
            } else {
                Log.w(TAG, "Cannot set dimension ratio: LayoutParams are not for ConstraintLayout.")
            }
        }
    }

    // TextureView.SurfaceTextureListener implementation
    override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        Log.d(TAG, "Surface texture available: ${width}x$height")
        isAvailable = true
        callback?.onSurfaceTextureAvailable(surfaceTexture, width, height)
    }

    override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        Log.d(TAG, "Surface texture size changed: ${width}x$height")
        callback?.onSurfaceTextureSizeChanged(surfaceTexture, width, height)
    }

    override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
        Log.d(TAG, "Surface texture destroyed")
        isAvailable = false
        val result = callback?.onSurfaceTextureDestroyed(surfaceTexture) ?: true
        return result
    }

    override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) {
        callback?.onSurfaceTextureUpdated(surfaceTexture)
    }

    // Utility methods
    fun isSurfaceAvailable(): Boolean {
        return isAvailable
    }

    fun getSurfaceWidth(): Int {
        return if (isSurfaceAvailable()) width else 0
    }

    fun getSurfaceHeight(): Int {
        return if (isSurfaceAvailable()) height else 0
    }

    override fun getSurfaceTexture(): SurfaceTexture? {
        return if (isSurfaceAvailable()) super.getSurfaceTexture() else null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Log.d(TAG, "CameraPreview attached to window")
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        Log.d(TAG, "CameraPreview detached from window")
    }

    /**
     * Releases the surface texture
     */
    fun releaseSurfaceTexture() {
        if (isSurfaceAvailable()) {
            surfaceTexture?.release()
        }
    }

    /**
     * Check if the preview is currently visible and has a valid surface
     */
    fun isPreviewReady(): Boolean {
        return isSurfaceAvailable() && visibility == View.VISIBLE && width > 0 && height > 0
    }

    /**
     * Get the current preview resolution
     */
    fun getPreviewResolution(): android.util.Size {
        return android.util.Size(getSurfaceWidth(), getSurfaceHeight())
    }
}
