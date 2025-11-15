package com.motiondetector

import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.media.Image
import androidx.camera.core.ImageProxy
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * Motion detector using simple frame difference algorithm
 */
class MotionDetector(
    private var sensitivity: Int = 30,  // Difference threshold (0-255)
    private var motionThreshold: Double = 0.05  // Percentage of pixels that need to change
) {
    private var previousFrame: ByteArray? = null
    private var frameWidth: Int = 0
    private var frameHeight: Int = 0

    /**
     * Detects motion by comparing current frame with previous frame
     * @param imageProxy Current camera frame
     * @return true if motion detected, false otherwise
     */
    fun detectMotion(imageProxy: ImageProxy): Boolean {
        val currentFrame = imageProxyToGrayscale(imageProxy)

        if (previousFrame == null ||
            frameWidth != imageProxy.width ||
            frameHeight != imageProxy.height) {
            // First frame or dimension change - initialize
            previousFrame = currentFrame
            frameWidth = imageProxy.width
            frameHeight = imageProxy.height
            return false
        }

        val motionDetected = compareFrames(previousFrame!!, currentFrame)
        previousFrame = currentFrame

        return motionDetected
    }

    /**
     * Converts ImageProxy to grayscale byte array
     */
    private fun imageProxyToGrayscale(imageProxy: ImageProxy): ByteArray {
        val yBuffer = imageProxy.planes[0].buffer
        val ySize = yBuffer.remaining()
        val grayscale = ByteArray(ySize)
        yBuffer.get(grayscale)
        return grayscale
    }

    /**
     * Compares two frames and determines if motion occurred
     */
    private fun compareFrames(previous: ByteArray, current: ByteArray): Boolean {
        var changedPixels = 0
        val totalPixels = previous.size

        for (i in previous.indices step 4) {  // Sample every 4th pixel for performance
            if (i < current.size) {
                val diff = abs((previous[i].toInt() and 0xFF) - (current[i].toInt() and 0xFF))
                if (diff > sensitivity) {
                    changedPixels++
                }
            }
        }

        val sampledPixels = totalPixels / 4
        val changePercentage = changedPixels.toDouble() / sampledPixels

        return changePercentage > motionThreshold
    }

    /**
     * Reset the detector (clears previous frame)
     */
    fun reset() {
        previousFrame = null
    }

    /**
     * Update sensitivity threshold
     * @param newSensitivity New sensitivity value (0-255)
     */
    fun updateSensitivity(newSensitivity: Int) {
        sensitivity = newSensitivity.coerceIn(0, 255)
    }

    /**
     * Update motion threshold
     * @param newThreshold New threshold as percentage (0.0-1.0)
     */
    fun updateMotionThreshold(newThreshold: Float) {
        motionThreshold = newThreshold.toDouble().coerceIn(0.0, 1.0)
    }
}
