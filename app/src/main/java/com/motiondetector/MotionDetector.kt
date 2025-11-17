package com.motiondetector

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/**
 * Motion detector using OpenCV frame difference algorithm (Core.absdiff)
 */
class MotionDetector(
    private var sensitivity: Int = 30,  // Difference threshold (0-255) for absdiff
    private var motionThreshold: Double = 0.05  // Percentage of pixels that need to change
) {
    private var previousFrame: Mat = Mat()
    private var frameWidth: Int = 0
    private var frameHeight: Int = 0

    // Reusable Mat objects to avoid memory allocation on every frame
    private val blurredMat = Mat()
    private val diffFrame = Mat()
    private val thresholdFrame = Mat()
    private val yuvMat = Mat()
    private val currentGrayMat = Mat()

    // Tripwire properties
    private var tripwirePosition: Float = 0.5f // Center of the frame (0.0 to 1.0)
    private var tripwireWidth: Float = 0.1f // 10% of frame width (0.0 to 1.0)

    // Frame skipping for stabilization
    private var framesToSkip = 0
    private val STABILIZATION_FRAME_COUNT = 5 // Skip 5 frames to allow camera to stabilize

    /**
     * Detects motion by comparing current frame with previous frame using OpenCV.
     * This method is kept for backward compatibility but is not used in the Camera2 implementation.
     * @param imageProxy Current camera frame
     * @return true if motion detected, false otherwise
     */
    fun detectMotion(imageProxy: Any): Boolean {
        // This method is not used in the Camera2 implementation.
        return false
    }

    /**
     * Detects motion by comparing current byte array frame with previous frame using OpenCV.
     * @param data Current camera frame as byte array (NV21 format)
     * @param width Frame width
     * @param height Frame height
     * @return true if motion detected, false otherwise
     */
    fun detectMotionFromByteArray(data: ByteArray, width: Int, height: Int): Boolean {
        if (frameWidth != width || frameHeight != height) {
            frameWidth = width
            frameHeight = height
            // Initialize Mats with the correct size and type
            yuvMat.create(height + height / 2, width, CvType.CV_8UC1)
            previousFrame.release()
            previousFrame = Mat(height, width, CvType.CV_8UC1)
        }

        // Wrap the NV21 byte array into a Mat without copying.
        yuvMat.put(0, 0, data)
        val currentGrayMat = yuvMat.submat(0, height, 0, width)

        // Apply Gaussian blur to reduce noise. This is a standard step in motion detection.
        Imgproc.GaussianBlur(currentGrayMat, blurredMat, Size(5.0, 5.0), 0.0)

        if (previousFrame.empty()) {
            // This is the first frame after a reset.
            // Initialize previousFrame with the current blurred frame.
            blurredMat.copyTo(previousFrame)
            return false
        }

        // Skip a few frames to allow the camera's auto-exposure and focus to stabilize.
        if (framesToSkip > 0) {
            framesToSkip--
            // Keep updating the previous frame so the first comparison is against a recent frame.
            blurredMat.copyTo(previousFrame)
            return false
        }

        val motionDetected = compareFrames(previousFrame, blurredMat)

        // Update the previous frame for the next comparison.
        blurredMat.copyTo(previousFrame)

        return motionDetected
    }

    /**
     * Compares two frames within the tripwire region using OpenCV and determines if motion occurred.
     */
    private fun compareFrames(previous: Mat, current: Mat): Boolean {
        // Calculate the pixel coordinates for the tripwire Region of Interest (ROI)
        val startX = (frameWidth * (tripwirePosition - tripwireWidth / 2)).toInt().coerceIn(0, frameWidth - 1)
        val endX = (frameWidth * (tripwirePosition + tripwireWidth / 2)).toInt().coerceIn(0, frameWidth - 1)

        val roiWidth = endX - startX
        if (roiWidth <= 0) return false

        val tripwireRect = Rect(startX, 0, roiWidth, frameHeight)
        val tripwirePixelCount = tripwireRect.area()
        if (tripwirePixelCount <= 0.0) return false

        // Get submatrices for the region of interest (tripwire). This does not copy data.
        val prevRoi = previous.submat(tripwireRect)
        val currentRoi = current.submat(tripwireRect)

        // Calculate absolute difference between the two frames' ROIs.
        // This is the core of the motion detection.
        Core.absdiff(prevRoi, currentRoi, diffFrame)

        // Apply a binary threshold to the difference image.
        // Pixels with a difference greater than 'sensitivity' will be set to 255 (white).
        Imgproc.threshold(diffFrame, thresholdFrame, sensitivity.toDouble(), 255.0, Imgproc.THRESH_BINARY)

        // Count the number of white pixels (changed pixels).
        val changedPixels = Core.countNonZero(thresholdFrame)

        // Release the ROI submatrices to free up their headers.
        prevRoi.release()
        currentRoi.release()

        val changePercentage = changedPixels.toDouble() / tripwirePixelCount
        return changePercentage > motionThreshold
    }

    /**
     * Reset the detector (clears previous frame)
     */
    fun reset() {
        previousFrame.release()
        previousFrame = Mat()
        framesToSkip = STABILIZATION_FRAME_COUNT
    }

    /**
     * Update sensitivity threshold for Core.absdiff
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
