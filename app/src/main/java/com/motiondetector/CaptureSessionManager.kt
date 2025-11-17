package com.motiondetector

import android.annotation.SuppressLint
import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

class CaptureSessionManager(
    private val cameraDevice: CameraDevice,
    private val cameraHandler: Handler,
    private val backgroundHandler: Handler
) {

    companion object {
        private const val TAG = "CaptureSessionManager"
        private const val MAX_IMAGES = 3
        private const val YUV_FORMAT = ImageFormat.YUV_420_888
    }

    private var captureSession: CameraCaptureSession? = null
    private var previewRequestBuilder: CaptureRequest.Builder? = null
    private var imageReader: ImageReader? = null
    private var previewSurface: Surface? = null
    private var analysisSurface: Surface? = null

    // Frame processing
    private val isProcessingFrame = AtomicBoolean(false)
    private var targetFps = 15
    private var availableFpsRanges: List<Range<Int>> = emptyList()

    // FPS tracking
    private var cameraFpsCounter = 0
    private var processedFpsCounter = 0
    private var droppedFramesCounter = 0
    private var lastFpsReportTime = 0L

    // Callback interface
    interface CaptureSessionCallback {
        fun onSessionConfigured()
        fun onSessionConfigurationFailed(error: String)
        fun onSessionClosed()
        fun onFrameAvailable(data: ByteArray, width: Int, height: Int, timestamp: Long)
        fun onError(error: String)

        fun onFpsStats(cameraFps: Int, processedFps: Int, droppedFrames: Int)
    }

    private var callback: CaptureSessionCallback? = null

    fun setCallback(callback: CaptureSessionCallback) {
        this.callback = callback
    }

    fun setTargetFps(fps: Int) {
        targetFps = fps
        // The update logic will be handled within the specific session type's update method
        (captureSession as? CameraConstrainedHighSpeedCaptureSession)?.let {
            updateHighSpeedPreviewRequest()
        } ?: run {
            updateCaptureRequestFps()
        }
    }

    fun createCaptureSession(
        previewSurface: Surface,
        resolution: Size,
        fps: Int,
        fpsRanges: List<Range<Int>>
    ) {
        this.previewSurface = previewSurface
        this.targetFps = fps
        this.availableFpsRanges = fpsRanges

        try {
            setupImageReader(resolution)
            
            // Create a standard capture session
            val surfaces = listOf(previewSurface, imageReader!!.surface)
            Log.d(TAG, "Creating STANDARD capture session with ${surfaces.size} surfaces.")
            
            cameraDevice.createCaptureSession(
                surfaces,
                sessionStateCallback,
                cameraHandler
            )

        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to create capture session", e)
            callback?.onSessionConfigurationFailed("Failed to create capture session: ${e.message}")
        }
    }

    fun createHighSpeedCaptureSession(
        previewSurface: Surface,
        resolution: Size,
        fps: Int,
        fpsRanges: List<Range<Int>>
    ) {
        this.previewSurface = previewSurface
        this.targetFps = fps
        this.availableFpsRanges = fpsRanges

        try {
            setupImageReader(resolution)

            // Create a high-speed capture session
            val surfaces = listOf(previewSurface, imageReader!!.surface)
            Log.d(TAG, "Creating HIGH-SPEED capture session with ${surfaces.size} surfaces.")

            cameraDevice.createConstrainedHighSpeedCaptureSession(
                surfaces,
                highSpeedSessionStateCallback,
                cameraHandler
            )
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to create high-speed capture session", e)
            callback?.onSessionConfigurationFailed("Failed to create high-speed capture session: ${e.message}")
        }
    }
    
    private fun setupImageReader(resolution: Size) {
        Log.d(TAG, "Creating ImageReader: ${resolution.width}x${resolution.height}, format: $YUV_FORMAT, maxImages: $MAX_IMAGES")
        imageReader = ImageReader.newInstance(
            resolution.width,
            resolution.height,
            YUV_FORMAT,
            MAX_IMAGES
        ).apply {
            setOnImageAvailableListener(imageAvailableListener, backgroundHandler)
            Log.d(TAG, "ImageReader created and listener set")
        }
        analysisSurface = imageReader!!.surface
        Log.d(TAG, "Analysis surface stored")
    }

    fun updatePreviewRequest() {
        val session = captureSession
        val preview = previewSurface
        if (session == null || preview == null) {
            Log.w(TAG, "Cannot update preview request. Session or preview surface null.")
            return
        }
        try {
            previewRequestBuilder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(preview)
                if (analysisSurface != null) addTarget(analysisSurface!!)
                
                // Configure standard preview settings
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                val fpsRange = findBestFpsRange(targetFps)
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                Log.d(TAG, "Using flexible FPS range: $fpsRange")
            }

            Log.d(TAG, "Starting repeating request for STANDARD session.")
            session.setRepeatingRequest(
                previewRequestBuilder!!.build(),
                captureCallback,
                cameraHandler
            )

        } catch (e: IllegalStateException) {
            Log.w(TAG, "Capture session already closed when updating preview.", e)
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to update preview request", e)
            callback?.onError("Failed to update preview request: ${e.message}")
        }
    }
    
    private fun updateHighSpeedPreviewRequest() {
        val session = captureSession as? CameraConstrainedHighSpeedCaptureSession
        val preview = previewSurface
        if (session == null || preview == null) {
            Log.w(TAG, "Cannot update high-speed preview request. Session or preview surface null.")
            return
        }
        try {
            // High-speed sessions use TEMPLATE_RECORD
            previewRequestBuilder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(preview)
                if (analysisSurface != null) addTarget(analysisSurface!!)

                // Set the FPS range, which is crucial for high-speed
                val fpsRange = findBestFpsRange(targetFps)
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
                Log.i(TAG, "Setting high-speed FPS range to: $fpsRange")
            }

            // High-speed sessions use a repeating burst of requests
            val requestList = session.createHighSpeedRequestList(previewRequestBuilder!!.build())
            Log.d(TAG, "Starting repeating burst for HIGH-SPEED session.")
            session.setRepeatingBurst(requestList, captureCallback, cameraHandler)

        } catch (e: IllegalStateException) {
            Log.w(TAG, "High-speed session already closed when updating preview.", e)
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to update high-speed preview request", e)
            callback?.onError("Failed to update high-speed preview request: ${e.message}")
        }
    }


    fun stopRepeatingRequest() {
        try {
            captureSession?.stopRepeating()
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to stop repeating request", e)
        }
    }

    fun closeSession() {
        try {
            captureSession?.close()
            captureSession = null
        } catch (e: Exception) {
            Log.e(TAG, "Failed to close capture session", e)
        }

        imageReader?.close()
        imageReader = null
    }

    private fun findBestFpsRange(targetFps: Int): Range<Int> {
        // If no available ranges, fallback to a fixed range
        if (availableFpsRanges.isEmpty()) {
            Log.w(TAG, "No available FPS ranges, falling back to fixed range for target $targetFps")
            return Range(targetFps, targetFps)
        }
        
        // High-speed ranges often have identical lower and upper bounds (e.g., [60, 60]).
        // Find the range that is the best match for our target.
        // 1. Prefer ranges where lower and upper bounds are equal to the target (perfect match for high-speed).
        val perfectMatch = availableFpsRanges.find { it.lower == targetFps && it.upper == targetFps }
        if (perfectMatch != null) {
            Log.d(TAG, "Found perfect high-speed FPS range match: $perfectMatch")
            return perfectMatch
        }

        // 2. Find all ranges that can contain our target FPS
        val suitableRanges = availableFpsRanges.filter { it.contains(targetFps) }
        
        // 3. From suitable ranges, find the one with the smallest width. This is often better for stability.
        val bestSuitableRange = suitableRanges.minByOrNull { it.upper - it.lower }
        if (bestSuitableRange != null) {
            Log.d(TAG, "Found best suitable FPS range: $bestSuitableRange")
            return bestSuitableRange
        }

        // 4. If no range contains the target, find the range closest to the target.
        return availableFpsRanges.minByOrNull {
            Math.min(abs(it.lower - targetFps), abs(it.upper - targetFps))
        } ?: Range(targetFps, targetFps)
    }


    private fun updateCaptureRequestFps() {
        val session = captureSession ?: return
        val request = previewRequestBuilder ?: return
        try {
            val fpsRange = findBestFpsRange(targetFps)
            request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
            Log.d(TAG, "Updating FPS range to: $fpsRange")


            session.setRepeatingRequest(
                request.build(),
                captureCallback,
                cameraHandler
            )

        } catch (e: IllegalStateException) {
            Log.w(TAG, "Capture session closed while updating FPS", e)
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to update FPS in capture request", e)
        }
    }

    private val sessionStateCallback = object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(session: CameraCaptureSession) {
            captureSession = session
            Log.d(TAG, "STANDARD capture session configured successfully")
            callback?.onSessionConfigured()
            updatePreviewRequest()
        }

        override fun onConfigureFailed(session: CameraCaptureSession) {
            Log.e(TAG, "STANDARD capture session configuration failed")
            callback?.onSessionConfigurationFailed("Capture session configuration failed")
        }

        override fun onClosed(session: CameraCaptureSession) {
            super.onClosed(session)
            Log.d(TAG, "Capture session closed")
            callback?.onSessionClosed()
        }
    }
    
    private val highSpeedSessionStateCallback = object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(session: CameraCaptureSession) {
            captureSession = session
            Log.d(TAG, "HIGH-SPEED capture session configured successfully")
            callback?.onSessionConfigured()
            updateHighSpeedPreviewRequest()
        }

        override fun onConfigureFailed(session: CameraCaptureSession) {
            Log.e(TAG, "HIGH-SPEED capture session configuration failed")
            callback?.onSessionConfigurationFailed("High-speed capture session configuration failed")
        }

        override fun onClosed(session: CameraCaptureSession) {
            super.onClosed(session)
            Log.d(TAG, "Capture session closed")
            callback?.onSessionClosed()
        }
    }


    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            super.onCaptureCompleted(session, request, result)
            // Handle capture completion if needed
        }

        override fun onCaptureFailed(
            session: CameraCaptureSession,
            request: CaptureRequest,
            failure: CaptureFailure
        ) {
            super.onCaptureFailed(session, request, failure)
            Log.e(TAG, "Capture failed: ${failure.reason}")
            callback?.onError("Capture failed: reason ${failure.reason}")
        }

        override fun onCaptureSequenceCompleted(
            session: CameraCaptureSession,
            sequenceId: Int,
            frameNumber: Long
        ) {
            super.onCaptureSequenceCompleted(session, sequenceId, frameNumber)
            // Handle sequence completion if needed
        }
    }

    private val imageAvailableListener = ImageReader.OnImageAvailableListener { reader ->
        // Track camera FPS - count every frame offered by camera
        cameraFpsCounter++
        
        // Report FPS stats every second
        val currentTime = System.currentTimeMillis()
        if (lastFpsReportTime == 0L) {
            lastFpsReportTime = currentTime
        }
        
        if (currentTime - lastFpsReportTime >= 1000) {
            callback?.onFpsStats(cameraFpsCounter, processedFpsCounter, droppedFramesCounter)
            cameraFpsCounter = 0
            processedFpsCounter = 0
            droppedFramesCounter = 0
            lastFpsReportTime = currentTime
        }
        
        val image = reader.acquireLatestImage()
        if (image == null) {
            // No image available, just return.
            droppedFramesCounter++
            return@OnImageAvailableListener
        }

        // If we are already processing a frame, skip this one.
        if (!isProcessingFrame.compareAndSet(false, true)) {
            droppedFramesCounter++
            image.close()
            return@OnImageAvailableListener
        }

        try {
            // Count processed frames
            processedFpsCounter++
            // Log.d(TAG, "Processing image: ${image.width}x${image.height}, format: ${image.format}")

            if (image.format == YUV_FORMAT) {
                processYuvImage(image)
            } else {
                Log.w(TAG, "Unexpected image format: ${image.format}, expected: $YUV_FORMAT")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error processing image", e)
        } finally {
            // VERY IMPORTANT: Always close the image and release the processing lock.
            image.close()
            isProcessingFrame.set(false)
        }
    }

    private fun processYuvImage(image: Image) {
        try {
            val planes = image.planes
            if (planes.size < 3) {
                Log.w(TAG, "Unexpected number of planes: ${planes.size}")
                return
            }

            val yPlane = planes[0]
            val uPlane = planes[1]
            val vPlane = planes[2]

            val yBuffer = yPlane.buffer
            val uBuffer = uPlane.buffer
            val vBuffer = vPlane.buffer

            val ySize = yBuffer.remaining()

            // NV21 format: Y plane + interleaved VU plane
            val nv21 = ByteArray(ySize + ySize / 2)

            // Bulk copy Y plane (most efficient)
            yBuffer.get(nv21, 0, ySize)

            // Optimize UV interleaving based on pixel stride
            val uvPixelStride = uPlane.pixelStride
            val uvHeight = image.height / 2
            val uvWidth = image.width / 2

            if (uvPixelStride == 1) {
                // Planes are separate - interleave row by row for better cache locality
                var uvPos = ySize
                val uArray = ByteArray(uvWidth)
                val vArray = ByteArray(uvWidth)

                for (row in 0 until uvHeight) {
                    // Position at start of row
                    uBuffer.position(row * uPlane.rowStride)
                    vBuffer.position(row * vPlane.rowStride)

                    // Bulk read row
                    uBuffer.get(uArray, 0, uvWidth)
                    vBuffer.get(vArray, 0, uvWidth)

                    // Interleave into NV21 (VU order)
                    for (col in 0 until uvWidth) {
                        nv21[uvPos++] = vArray[col]
                        nv21[uvPos++] = uArray[col]
                    }
                }
            } else {
                // Fallback - use original main branch logic for pixelStride==2
                val uSize = uBuffer.remaining()
                val vSize = vBuffer.remaining()
                val uvPixelStrideInt = uPlane.pixelStride
                val uvRowStride = uPlane.rowStride
                var uvPosition = ySize

                for (row in 0 until uvHeight) {
                    for (col in 0 until uvWidth) {
                        val uPos = row * uvRowStride + col * uvPixelStrideInt
                        val vPos = row * uvRowStride + col * uvPixelStrideInt

                        if (uPos < uSize && vPos < vSize) {
                            nv21[uvPosition++] = vBuffer.get(vPos)
                            nv21[uvPosition++] = uBuffer.get(uPos)
                        }
                    }
                }
            }

            // Log.d(TAG, "YUV image processed successfully, sending callback with ${nv21.size} bytes")
            // Send processed frame to callback
            callback?.onFrameAvailable(
                nv21,
                image.width,
                image.height,
                image.timestamp
            )

        } catch (e: Exception) {
            Log.e(TAG, "Error processing YUV image", e)
        }
    }

    /**
     * Gets the current session state
     */
    fun isSessionActive(): Boolean {
        return captureSession != null
    }

    /**
     * Pause the capture session without closing it
     */
    fun pause() {
        stopRepeatingRequest()
    }

    /**
     * Resume the capture session
     */
    fun resume() {
        updatePreviewRequest()
    }

    /**
     * Update camera parameters like focus, exposure, etc.
     */
    fun updateCameraParameters() {
        updatePreviewRequest()
    }

    /**
     * Set auto focus region
     */
    fun setAutoFocusRegion(x: Int, y: Int, width: Int, height: Int) {
        try {
            val meteringRectangle = android.hardware.camera2.params.MeteringRectangle(
                x, y, width, height,
                android.hardware.camera2.params.MeteringRectangle.METERING_WEIGHT_MAX
            )

            previewRequestBuilder?.apply {
                set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(meteringRectangle))
                set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(meteringRectangle))
            }

            // Apply the updated request
            captureSession?.setRepeatingRequest(
                previewRequestBuilder!!.build(),
                captureCallback,
                cameraHandler
            )

        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to set auto focus region", e)
        }
    }

    /**
     * Lock or unlock auto exposure
     */
    fun setAutoExposureLock(locked: Boolean) {
        try {
            previewRequestBuilder?.apply {
                set(
                    CaptureRequest.CONTROL_AE_LOCK,
                    locked
                )
            }

            captureSession?.setRepeatingRequest(
                previewRequestBuilder!!.build(),
                captureCallback,
                cameraHandler
            )

        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to set auto exposure lock", e)
        }
    }
}
