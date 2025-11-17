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
    private var lastFrameTime = 0L
    private var frameInterval = 1000L / 15

    // Callback interface
    interface CaptureSessionCallback {
        fun onSessionConfigured()
        fun onSessionConfigurationFailed(error: String)
        fun onSessionClosed()
        fun onFrameAvailable(data: ByteArray, width: Int, height: Int, timestamp: Long)
        fun onError(error: String)
    }

    private var callback: CaptureSessionCallback? = null

    fun setCallback(callback: CaptureSessionCallback) {
        this.callback = callback
    }

    fun setTargetFps(fps: Int) {
        targetFps = fps
        frameInterval = 1000L / fps
        updateCaptureRequestFps()
    }

    fun createCaptureSession(
        previewSurface: Surface,
        resolution: Size,
        fps: Int
    ) {
        this.previewSurface = previewSurface
        this.targetFps = fps
        this.frameInterval = 1000L / fps

        try {
            Log.d(TAG, "Creating ImageReader: ${resolution.width}x${resolution.height}, format: $YUV_FORMAT, maxImages: $MAX_IMAGES")

            // Create ImageReader for frame analysis
            imageReader = ImageReader.newInstance(
                resolution.width,
                resolution.height,
                YUV_FORMAT,
                MAX_IMAGES
            ).apply {
                setOnImageAvailableListener(imageAvailableListener, backgroundHandler)
                Log.d(TAG, "ImageReader created and listener set")
            }

            // Store the analysis surface
            analysisSurface = imageReader!!.surface
            Log.d(TAG, "Analysis surface stored")

            // Create capture session with preview and analysis surfaces
            val surfaces = listOf(previewSurface, imageReader!!.surface)
            Log.d(TAG, "Creating capture session with ${surfaces.size} surfaces: preview + analysis")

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

                // Add analysis surface for frame processing
                if (analysisSurface != null) {
                    addTarget(analysisSurface!!)
                    Log.d(TAG, "Added analysis surface to capture request")
                } else {
                    Log.w(TAG, "Analysis surface is null - frame processing will not work")
                }

                // Set auto focus mode - use most compatible option
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)

                // Set auto exposure mode - use most compatible option
                set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)

                // Set FPS range
                val fpsRange = Range(targetFps, targetFps)
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)

                // Set white balance - use most compatible option
                set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
            }

            Log.d(TAG, "Starting repeating request with ${if (analysisSurface != null) "preview + analysis" else "preview only"} targets")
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

    private fun updateCaptureRequestFps() {
        val session = captureSession ?: return
        val request = previewRequestBuilder ?: return
        try {
            val fpsRange = Range(targetFps, targetFps)
            request.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)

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
            Log.d(TAG, "Capture session configured successfully")
            callback?.onSessionConfigured()
            updatePreviewRequest()
        }

        override fun onConfigureFailed(session: CameraCaptureSession) {
            Log.e(TAG, "Capture session configuration failed")
            callback?.onSessionConfigurationFailed("Capture session configuration failed")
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
        Log.d(TAG, "Image available - processing frame")
        if (!isProcessingFrame.compareAndSet(false, true)) {
            // Skip frame if still processing previous one
            Log.d(TAG, "Skipping frame - still processing previous one")
            reader.acquireLatestImage()?.close()
            return@OnImageAvailableListener
        }

        val currentTime = System.currentTimeMillis()

        // FPS limiting
        if (currentTime - lastFrameTime < frameInterval) {
            Log.d(TAG, "Skipping frame - FPS limiting")
            reader.acquireLatestImage()?.close()
            isProcessingFrame.set(false)
            return@OnImageAvailableListener
        }

        lastFrameTime = currentTime

        try {
            val image = reader.acquireLatestImage()
            if (image == null) {
                Log.d(TAG, "No image available from reader")
                isProcessingFrame.set(false)
                return@OnImageAvailableListener
            }

            Log.d(TAG, "Processing image: ${image.width}x${image.height}, format: ${image.format}")

            if (image.format == YUV_FORMAT) {
                processYuvImage(image)
            } else {
                Log.w(TAG, "Unexpected image format: ${image.format}, expected: $YUV_FORMAT")
            }

            image.close()

        } catch (e: Exception) {
            Log.e(TAG, "Error processing image", e)
        } finally {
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

            Log.d(TAG, "YUV image processed successfully, sending callback with ${nv21.size} bytes")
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