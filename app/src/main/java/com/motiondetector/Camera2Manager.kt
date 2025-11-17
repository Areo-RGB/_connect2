package com.motiondetector

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import android.view.TextureView
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

class Camera2Manager(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner
) : CameraDevice.StateCallback() {

    companion object {
        private const val TAG = "Camera2Manager"
        private const val CAMERA_THREAD_NAME = "CameraThread"
        private const val MAX_CAMERA_OPEN_TIMEOUT_MS = 5000L
    }

    // Camera components
    private lateinit var cameraManager: CameraManager
    private var cameraDevice: CameraDevice? = null
    private var captureSessionManager: CaptureSessionManager? = null

    // Threading
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var backgroundThread: HandlerThread? = null
    private var backgroundHandler: Handler? = null

    // State management
    private val cameraOpenCloseLock = Semaphore(1)
    private var isCameraOpened = false
    private var isInitialized = false
    private var currentCameraId: String? = null
    private var selectedLensFacing = CameraCharacteristics.LENS_FACING_BACK

    // UI and configuration
    private var textureView: TextureView? = null
    private var targetFps = 15
    private var targetResolution: Size? = Size(1280, 720) // Default to 720p for optimal quality with low latency
    private var maxHardwareFps = 30
    private var useHighSpeedSession = false
    private var currentResolution = Size(1280, 720)
    private var fpsRanges: List<android.util.Range<Int>> = emptyList()
    private val characteristicsHelper = CameraCharacteristicsHelper(context)

    // Callbacks
    interface Camera2ManagerCallback {
        fun onCameraOpened()
        fun onCameraClosed()
        fun onCameraError(error: String)
        fun onFrameAvailable(data: ByteArray, width: Int, height: Int, timestamp: Long)
        fun onResolutionChanged(resolution: String)
        fun onFpsCapabilitiesChanged(maxFps: Int)
        fun onFpsStats(cameraFps: Int, processedFps: Int, droppedFrames: Int)
    }

    private var callback: Camera2ManagerCallback? = null

    fun setCallback(callback: Camera2ManagerCallback) {
        this.callback = callback
    }

    fun setTargetFps(fps: Int) {
        targetFps = fps
        captureSessionManager?.setTargetFps(fps)
    }

    fun setTargetResolution(resolution: Size) {
        targetResolution = resolution
        // Restart camera with new resolution if already running
        if (currentCameraId != null) {
            // Close and reopen camera to apply new resolution
            closeCamera()
            configureCameraCapabilities()
            openCamera()
        }
    }

    fun initialize() {
        if (isInitialized) return

        cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        startBackgroundThreads()
        isInitialized = true
        Log.d(TAG, "Camera2Manager initialized")
    }

    fun setTextureView(textureView: TextureView) {
        this.textureView = textureView
        // Set camera resolution if already configured
        val preview = textureView as? CameraPreview
        preview?.setCameraResolution(currentResolution.width, currentResolution.height)
    }

    fun switchCamera(lensFacing: Int) {
        Log.d(TAG, "switchCamera called with lensFacing: $lensFacing, current: $selectedLensFacing")

        val wasSameCamera = selectedLensFacing == lensFacing
        selectedLensFacing = lensFacing

        if (!wasSameCamera) {
            Log.d(TAG, "Closing existing camera and opening new one")
            closeCamera()
        } else if (!isCameraOpened) {
            Log.d(TAG, "Same camera selected but camera not opened, opening camera")
        } else {
            Log.d(TAG, "Camera already selected with same lens facing, skipping")
            return
        }

        openCamera()
    }

    @SuppressLint("MissingPermission")
    fun openCamera() {
        try {
            if (!cameraOpenCloseLock.tryAcquire(MAX_CAMERA_OPEN_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                throw RuntimeException("Time out waiting to lock camera opening.")
            }

            currentCameraId = findCameraId(selectedLensFacing)
            if (currentCameraId == null) {
                callback?.onCameraError("No camera found for lens facing: $selectedLensFacing")
                return
            }

            // Configure camera characteristics
            configureCameraCapabilities()

            // Open camera device
            cameraManager.openCamera(currentCameraId!!, this, cameraHandler)

        } catch (e: CameraAccessException) {
            Log.e(TAG, "Cannot access camera", e)
            callback?.onCameraError("Cannot access camera: ${e.message}")
        } catch (e: InterruptedException) {
            Log.e(TAG, "Interrupted while trying to lock camera opening", e)
            callback?.onCameraError("Interrupted while opening camera")
        }
    }

    fun closeCamera() {
        try {
            cameraOpenCloseLock.acquire()

            captureSessionManager?.closeSession()
            captureSessionManager = null
            cameraDevice?.close()
            cameraDevice = null

            isCameraOpened = false
            callback?.onCameraClosed()

        } catch (e: InterruptedException) {
            throw RuntimeException("Interrupted while closing camera", e)
        } finally {
            cameraOpenCloseLock.release()
        }
    }

    fun startPreview() {
        if (cameraDevice == null || textureView == null) {
            Log.e(TAG, "Cannot start preview: cameraDevice=${cameraDevice != null}, textureView=${textureView != null}")
            return
        }

        if (textureView!!.surfaceTexture == null) {
            Log.e(TAG, "Cannot start preview: surfaceTexture is null")
            return
        }

        try {
            Log.d(TAG, "Starting preview with resolution: ${currentResolution.width}x${currentResolution.height}")

            // Create preview surface
            val texture = textureView!!.surfaceTexture!!
            texture.setDefaultBufferSize(currentResolution.width, currentResolution.height)
            val previewSurface = Surface(texture)

            // Create capture session manager
            captureSessionManager = CaptureSessionManager(
                cameraDevice!!,
                cameraHandler!!,
                backgroundHandler!!
            )

            // Set up capture session manager callback
            captureSessionManager?.setCallback(object : CaptureSessionManager.CaptureSessionCallback {
                override fun onSessionConfigured() {
                    Log.d(TAG, "Capture session configured successfully")
                    // Preview started successfully
                }

                override fun onSessionConfigurationFailed(error: String) {
                    Log.e(TAG, "Capture session configuration failed: $error")
                    callback?.onCameraError("Camera configuration failed: $error")
                }

                override fun onSessionClosed() {
                    Log.d(TAG, "Capture session closed")
                }

                override fun onFrameAvailable(data: ByteArray, width: Int, height: Int, timestamp: Long) {
                    callback?.onFrameAvailable(data, width, height, timestamp)
                }

                override fun onError(error: String) {
                    Log.e(TAG, "Capture session error: $error")
                    callback?.onCameraError(error)
                }

                override fun onFpsStats(cameraFps: Int, processedFps: Int, droppedFrames: Int) {
                    callback?.onFpsStats(cameraFps, processedFps, droppedFrames)
                }
            })

            // Create capture session, choosing high-speed if available and requested
            if (useHighSpeedSession && targetFps >= 60) {
                Log.i(TAG, "Creating HIGH-SPEED capture session for target FPS $targetFps.")
                captureSessionManager?.createHighSpeedCaptureSession(
                    previewSurface,
                    currentResolution,
                    targetFps,
                    fpsRanges
                )
            } else {
                Log.i(TAG, "Creating STANDARD capture session for target FPS $targetFps.")
                captureSessionManager?.createCaptureSession(
                    previewSurface,
                    currentResolution,
                    targetFps,
                    fpsRanges
                )
            }

        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to start preview", e)
            callback?.onCameraError("Failed to start preview: ${e.message}")
        }
    }

    
    override fun onOpened(camera: CameraDevice) {
        cameraOpenCloseLock.release()
        cameraDevice = camera
        isCameraOpened = true
        callback?.onCameraOpened()
        Log.d(TAG, "Camera opened successfully")
    }

    override fun onDisconnected(camera: CameraDevice) {
        cameraOpenCloseLock.release()
        camera.close()
        cameraDevice = null
        isCameraOpened = false
        callback?.onCameraClosed()
        Log.d(TAG, "Camera disconnected")
    }

    override fun onError(camera: CameraDevice, error: Int) {
        cameraOpenCloseLock.release()
        camera.close()
        cameraDevice = null
        isCameraOpened = false
        val errorMsg = when (error) {
            CameraDevice.StateCallback.ERROR_CAMERA_IN_USE -> "Camera in use"
            CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE -> "Max cameras in use"
            CameraDevice.StateCallback.ERROR_CAMERA_DISABLED -> "Camera disabled"
            CameraDevice.StateCallback.ERROR_CAMERA_DEVICE -> "Camera device error"
            CameraDevice.StateCallback.ERROR_CAMERA_SERVICE -> "Camera service error"
            else -> "Unknown camera error: $error"
        }
        callback?.onCameraError(errorMsg)
        Log.e(TAG, "Camera error: $errorMsg")
    }

    private fun findCameraId(lensFacing: Int): String? {
        try {
            val cameraIds = cameraManager.cameraIdList
            for (cameraId in cameraIds) {
                val characteristics = cameraManager.getCameraCharacteristics(cameraId)
                if (characteristics.get(CameraCharacteristics.LENS_FACING) == lensFacing) {
                    return cameraId
                }
            }
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to get camera list", e)
        }
        return null
    }

    private fun configureCameraCapabilities() {
        try {
            val characteristics = cameraManager.getCameraCharacteristics(currentCameraId!!)

            // Get supported resolutions
            val outputSizes = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(android.graphics.ImageFormat.YUV_420_888)

            if (outputSizes != null && outputSizes.isNotEmpty()) {
                // Use target resolution if set, otherwise find optimal resolution
                if (targetResolution != null && outputSizes.contains(targetResolution)) {
                    currentResolution = targetResolution!!
                    Log.d(TAG, "Using target resolution: ${currentResolution.width}x${currentResolution.height}")
                } else {
                    currentResolution = characteristicsHelper.getOptimalResolution(currentCameraId!!, outputSizes)
                        ?: outputSizes.first()

                    if (targetResolution != null) {
                        Log.w(TAG, "Target resolution ${targetResolution!!.width}x${targetResolution!!.height} not supported, using: ${currentResolution.width}x${currentResolution.height}")
                    }
                }

                // Update preview with actual camera resolution to prevent distortion
                val preview = textureView as? CameraPreview
                preview?.setCameraResolution(currentResolution.width, currentResolution.height)

                callback?.onResolutionChanged("${currentResolution.width}x${currentResolution.height}")

                // Get max FPS, preferring high-speed capabilities if available and suitable
                val highSpeedRanges = characteristicsHelper.getHighSpeedVideoFpsRangesForResolution(currentCameraId!!, currentResolution)
                val maxHighSpeedFps = highSpeedRanges.maxOfOrNull { it.upper } ?: 0
                val supportsHighSpeedCapability = characteristicsHelper.supportsHighSpeedVideo(currentCameraId!!)

                if (supportsHighSpeedCapability && maxHighSpeedFps >= 60) {
                    maxHardwareFps = maxHighSpeedFps
                    fpsRanges = highSpeedRanges
                    useHighSpeedSession = true
                    Log.d(TAG, "High-speed mode is available. Max FPS for resolution ${currentResolution.width}x${currentResolution.height}: $maxHardwareFps")
                } else {
                    maxHardwareFps = characteristicsHelper.getMaxFpsForResolution(currentCameraId!!, currentResolution)
                    fpsRanges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.toList() ?: emptyList()
                    useHighSpeedSession = false
                    Log.d(TAG, "Using standard mode. Max FPS for resolution ${currentResolution.width}x${currentResolution.height}: $maxHardwareFps")
                }
                callback?.onFpsCapabilitiesChanged(maxHardwareFps)
            }

        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to configure camera capabilities", e)
        }
    }

    
    
    private fun startBackgroundThreads() {
        cameraThread = HandlerThread(CAMERA_THREAD_NAME).apply { start() }
        cameraHandler = Handler(cameraThread!!.looper)

        backgroundThread = HandlerThread("BackgroundThread").apply { start() }
        backgroundHandler = Handler(backgroundThread!!.looper)
    }

    private fun stopBackgroundThreads() {
        cameraThread?.quitSafely()
        try {
            cameraThread?.join()
            cameraThread = null
            cameraHandler = null
        } catch (e: InterruptedException) {
            Log.e(TAG, "Failed to stop camera thread", e)
        }

        backgroundThread?.quitSafely()
        try {
            backgroundThread?.join()
            backgroundThread = null
            backgroundHandler = null
        } catch (e: InterruptedException) {
            Log.e(TAG, "Failed to stop background thread", e)
        }
    }

    fun cleanup() {
        closeCamera()
        stopBackgroundThreads()
        isInitialized = false
        Log.d(TAG, "Camera2Manager cleaned up")
    }

    fun getCameraCount(): Int {
        return try {
            cameraManager.cameraIdList.size
        } catch (e: Exception) {
            0
        }
    }

    fun hasFrontCamera(): Boolean {
        return findCameraId(CameraCharacteristics.LENS_FACING_FRONT) != null
    }

    fun hasBackCamera(): Boolean {
        return findCameraId(CameraCharacteristics.LENS_FACING_BACK) != null
    }
}
