package com.motiondetector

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

    // Tripwire properties
    private var tripwirePosition: Float = 0.5f // Center of the frame (0.0 to 1.0)
    private var tripwireWidth: Float = 0.1f // 10% of frame width (0.0 to 1.0)

    /**
     * Detects motion by comparing current frame with previous frame
     * @param imageProxy Current camera frame
     * @return true if motion detected, false otherwise
     */
    fun detectMotion(imageProxy: Any): Boolean {
        // This method is kept for backward compatibility but not used in Camera2
        return false
    }

    /**
     * Detects motion by comparing current byte array frame with previous frame
     * @param data Current camera frame as byte array (NV21 format)
     * @param width Frame width
     * @param height Frame height
     * @return true if motion detected, false otherwise
     */
    fun detectMotionFromByteArray(data: ByteArray, width: Int, height: Int): Boolean {
        val currentFrame = nv21ToGrayscale(data, width, height)

        if (previousFrame == null ||
            frameWidth != width ||
            frameHeight != height) {
            // First frame or dimension change - initialize
            previousFrame = currentFrame
            frameWidth = width
            frameHeight = height
            return false
        }

        val motionDetected = compareFrames(previousFrame!!, currentFrame)
        previousFrame = currentFrame

        return motionDetected
    }

    /**
     * Converts NV21 byte array to grayscale byte array
     */
    private fun nv21ToGrayscale(data: ByteArray, width: Int, height: Int): ByteArray {
        // NV21 format: Y plane followed by interleaved VU plane
        // We only need the Y plane for grayscale
        val ySize = width * height
        val grayscale = ByteArray(ySize)

        // Copy Y plane (first part of NV21 data)
        System.arraycopy(data, 0, grayscale, 0, ySize)

        return grayscale
    }

    
    /**
     * Compares two frames within the tripwire region and determines if motion occurred
     */
    private fun compareFrames(previous: ByteArray, current: ByteArray): Boolean {
        var changedPixels = 0
        var totalPixelsInTripwire = 0

        // Calculate the pixel coordinates for the tripwire
        val startX = (frameWidth * (tripwirePosition - tripwireWidth / 2)).toInt().coerceIn(0, frameWidth - 1)
        val endX = (frameWidth * (tripwirePosition + tripwireWidth / 2)).toInt().coerceIn(0, frameWidth - 1)

        // Ensure startX is less than endX to have a valid region
        if (startX >= endX) return false

        // Iterate only over the pixels within the tripwire zone
        // Process every pixel for maximum detection accuracy with native resolution
        for (y in 0 until frameHeight step 1) {
            for (x in startX until endX step 1) {
                val i = y * frameWidth + x
                if (i >= previous.size || i >= current.size) continue

                totalPixelsInTripwire++
                val diff = abs((previous[i].toInt() and 0xFF) - (current[i].toInt() and 0xFF))
                if (diff > sensitivity) {
                    changedPixels++
                }
            }
        }

        if (totalPixelsInTripwire == 0) return false

        val changePercentage = changedPixels.toDouble() / totalPixelsInTripwire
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

    /**
     * Update the virtual tripwire's position and width.
     * @param position The horizontal center of the tripwire (0.0 to 1.0 from left).
     * @param width The width of the tripwire as a fraction of the total frame width (0.0 to 1.0).
     */
    fun updateTripwire(position: Float, width: Float) {
        this.tripwirePosition = position.coerceIn(0f, 1f)
        this.tripwireWidth = width.coerceIn(0f, 1f)
    }
}
