package com.motiondetector

import android.content.Context
import android.graphics.SurfaceTexture
import android.util.AttributeSet
import android.util.Log
import android.view.TextureView
import android.view.View
import kotlin.math.max
import kotlin.math.min

class CameraPreview @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : TextureView(context, attrs, defStyle), TextureView.SurfaceTextureListener {

    companion object {
        private const val TAG = "CameraPreview"
        private const val RATIO_4_3_VALUE = 4.0 / 3.0
        private const val RATIO_16_9_VALUE = 16.0 / 9.0

        // Aspect ratio constants
        const val RATIO_4_3 = 0
        const val RATIO_16_9 = 1
    }

    interface PreviewCallback {
        fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int)
        fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int)
        fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean
        fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture)
    }

    private var callback: PreviewCallback? = null
    private var aspectRatio: Int = RATIO_16_9
    private var isAvailable = false

    init {
        surfaceTextureListener = this
    }

    fun setCallback(callback: PreviewCallback) {
        this.callback = callback
    }

    fun setAspectRatio(ratio: Int) {
        aspectRatio = ratio
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)

        val width = measuredWidth
        val height = measuredHeight

        if (width == 0 || height == 0) {
            return
        }

        val targetRatio = when (aspectRatio) {
            RATIO_4_3 -> RATIO_4_3_VALUE
            RATIO_16_9 -> RATIO_16_9_VALUE
            else -> RATIO_16_9_VALUE
        }

        val viewRatio = width.toFloat() / height.toFloat()
        val excessHorizontalSpace = width - (height * targetRatio).toInt()
        val excessVerticalSpace = height - (width / targetRatio).toInt()

        val finalWidth: Int
        val finalHeight: Int

        when {
            excessHorizontalSpace > 0 -> {
                // View is too wide - reduce width
                finalWidth = (height * targetRatio).toInt()
                finalHeight = height
            }
            excessVerticalSpace > 0 -> {
                // View is too tall - reduce height
                finalWidth = width
                finalHeight = (width / targetRatio).toInt()
            }
            else -> {
                // View dimensions match the ratio
                finalWidth = width
                finalHeight = height
            }
        }

        setMeasuredDimension(finalWidth, finalHeight)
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
     * Sets the scale type for the preview.
     * Similar to PreviewView.ScaleType behavior.
     */
    fun setScaleType(scaleType: ScaleType) {
        when (scaleType) {
            ScaleType.FIT_CENTER -> {
                // Default behavior - center the preview
                setTranslationX(0f)
                setTranslationY(0f)
            }
            ScaleType.FIT_START -> {
                // Implement top-left alignment
                setTranslationX(0f)
                setTranslationY(0f)
            }
            ScaleType.FIT_END -> {
                // Implement bottom-right alignment would require additional logic
                setTranslationX(0f)
                setTranslationY(0f)
            }
        }
        requestLayout()
    }

    enum class ScaleType {
        FIT_CENTER,
        FIT_START,
        FIT_END
    }

    /**
     * Gets the current display rotation to properly orient the preview
     */
    @Suppress("DEPRECATION")
    fun getDisplayRotation(): Int {
        return try {
            val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
            val display = windowManager.defaultDisplay
            android.view.Surface.ROTATION_0 // Simplified for now - can be expanded based on requirements
        } catch (e: Exception) {
            Log.w(TAG, "Failed to get display rotation", e)
            android.view.Surface.ROTATION_0
        }
    }

    /**
     * Calculates the appropriate preview size based on available camera sizes
     */
    fun getOptimalPreviewSize(
        availableSizes: Array<android.util.Size>,
        targetWidth: Int,
        targetHeight: Int,
        aspectRatio: Int
    ): android.util.Size? {
        if (availableSizes.isEmpty()) return null

        val targetRatio: Float = when (aspectRatio) {
            RATIO_4_3 -> RATIO_4_3_VALUE.toFloat()
            RATIO_16_9 -> RATIO_16_9_VALUE.toFloat()
            else -> targetWidth.toFloat() / targetHeight.toFloat()
        }

        // Find the size with the closest aspect ratio
        var bestSize: android.util.Size? = null
        var minAspectRatioDiff = Float.MAX_VALUE

        for (size in availableSizes) {
            val sizeRatio = size.width.toFloat() / size.height.toFloat()
            val aspectRatioDiff = kotlin.math.abs(sizeRatio - targetRatio)

            if (aspectRatioDiff < minAspectRatioDiff) {
                minAspectRatioDiff = aspectRatioDiff
                bestSize = size
            }
        }

        return bestSize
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
