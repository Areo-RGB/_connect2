package com.motiondetector

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.*
import android.util.Log
import android.util.Range
import android.util.Size

class CameraCharacteristicsHelper(private val context: Context) {

    companion object {
        private const val TAG = "CameraCharacteristicsHelper"

        // Hardware level constants
        const val HARDWARE_LEVEL_LEGACY = CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY
        const val HARDWARE_LEVEL_LIMITED = CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED
        const val HARDWARE_LEVEL_FULL = CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL
        const val HARDWARE_LEVEL_3 = CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3
        const val HARDWARE_LEVEL_EXTERNAL = CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL
    }

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    data class CameraInfo(
        val cameraId: String,
        val lensFacing: Int,
        val hardwareLevel: Int,
        val capabilities: CameraCapabilities
    )

    data class CameraCapabilities(
        val supportedFpsRanges: List<Range<Int>>,
        val maxFps: Int,
        val supportedResolutions: List<Size>,
        val maxResolution: Size,
        val minResolution: Size,
        val supportedFormats: List<Int>,
        val hasAutoFocus: Boolean,
        val hasFlash: Boolean,
        val hasManualSensor: Boolean,
        val hasManualPostProcessing: Boolean,
        val fov: Float,
        val sensorSize: Size
    )

    /**
     * Gets all available cameras with their capabilities
     */
    fun getAllCameras(): List<CameraInfo> {
        return try {
            val cameraIds = cameraManager.cameraIdList
            cameraIds.mapNotNull { cameraId ->
                getCameraInfo(cameraId)
            }
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to get camera list", e)
            emptyList()
        }
    }

    /**
     * Gets camera info for a specific camera ID
     */
    fun getCameraInfo(cameraId: String): CameraInfo? {
        return try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            val lensFacing = characteristics.get(CameraCharacteristics.LENS_FACING)
                ?: return null

            val capabilities = extractCameraCapabilities(characteristics)

            CameraInfo(
                cameraId = cameraId,
                lensFacing = lensFacing,
                hardwareLevel = characteristics.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
                    ?: HARDWARE_LEVEL_LEGACY,
                capabilities = capabilities
            )
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to get camera info for $cameraId", e)
            null
        }
    }

    /**
     * Finds the best camera ID for the specified lens facing
     */
    fun findBestCamera(lensFacing: Int): String? {
        return try {
            val cameraIds = cameraManager.cameraIdList

            // Filter cameras by lens facing
            val matchingCameras = cameraIds.filter { cameraId ->
                val characteristics = cameraManager.getCameraCharacteristics(cameraId)
                characteristics.get(CameraCharacteristics.LENS_FACING) == lensFacing
            }

            if (matchingCameras.isEmpty()) {
                return null
            }

            // Score cameras based on capabilities
            val scoredCameras = matchingCameras.map { cameraId ->
                val characteristics = cameraManager.getCameraCharacteristics(cameraId)
                val score = calculateCameraScore(characteristics)
                Pair(cameraId, score)
            }

            // Return camera with highest score
            scoredCameras.maxByOrNull { it.second }?.first

        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to find best camera", e)
            null
        }
    }

    /**
     * Gets available FPS ranges for a camera
     */
    fun getFpsRanges(cameraId: String): List<Range<Int>> {
        return try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            val ranges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ranges?.toList() ?: emptyList()
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to get FPS ranges for $cameraId", e)
            emptyList()
        }
    }

    /**
     * Gets supported resolutions for a specific format
     */
    fun getSupportedResolutions(cameraId: String, format: Int): List<Size> {
        return try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            val streamConfigurationMap = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            streamConfigurationMap?.getOutputSizes(format)?.toList() ?: emptyList()
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to get supported resolutions for $cameraId", e)
            emptyList()
        }
    }

    /**
     * Gets the maximum FPS for a camera
     */
    fun getMaxFps(cameraId: String): Int {
        return try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            val fpsRanges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            fpsRanges?.maxOfOrNull { it.upper } ?: 30
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to get max FPS for $cameraId", e)
            30
        }
    }

    /**
     * Gets the maximum FPS for a specific resolution
     * Different resolutions support different max FPS ranges
     */
    fun getMaxFpsForResolution(cameraId: String, resolution: Size): Int {
        return try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            val streamConfigurationMap = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?: return 30

            // Get minimum frame duration for this resolution
            // Smaller duration = higher FPS
            val minFrameDuration = streamConfigurationMap.getOutputMinFrameDuration(
                ImageFormat.YUV_420_888,
                resolution
            )

            if (minFrameDuration == 0L) {
                // No restriction, use general max FPS
                return getMaxFps(cameraId)
            }

            // Convert nanoseconds to FPS: FPS = 1,000,000,000 / minFrameDuration
            val maxFps = (1_000_000_000.0 / minFrameDuration).toInt()

            // Clamp to reasonable range
            maxFps.coerceIn(1, 240)

        } catch (e: Exception) {
            Log.e(TAG, "Failed to get max FPS for resolution $resolution on $cameraId", e)
            30
        }
    }

    /**
     * Gets the optimal resolution for motion detection
     */
    fun getOptimalResolution(cameraId: String): Size? {
        return try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            val streamConfigurationMap = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val resolutions = streamConfigurationMap?.getOutputSizes(ImageFormat.YUV_420_888)

            if (resolutions == null || resolutions.isEmpty()) {
                return null
            }

            getOptimalResolutionFromList(resolutions)

        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to get optimal resolution for $cameraId", e)
            null
        }
    }

    fun getOptimalResolution(cameraId: String, availableResolutions: Array<Size>): Size? {
        return try {
            if (availableResolutions.isEmpty()) {
                return null
            }

            getOptimalResolutionFromList(availableResolutions)

        } catch (e: Exception) {
            Log.e(TAG, "Failed to get optimal resolution for $cameraId", e)
            null
        }
    }

    private fun getOptimalResolutionFromList(resolutions: Array<Size>): Size? {
        // Select the highest resolution for better motion detection quality
        // Native resolution provides more detail in the detection zone
        return resolutions.maxByOrNull { it.width * it.height }
    }

    // --- HIGH-SPEED VIDEO SUPPORT ---

    /**
     * Checks if a camera supports constrained high-speed video recording.
     */
    fun supportsHighSpeedVideo(cameraId: String): Boolean {
        return try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            val capabilities = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            capabilities?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO) == true
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to check high-speed video support for $cameraId", e)
            false
        }
    }

    /**
     * Gets supported resolutions specifically for high-speed video.
     */
    fun getHighSpeedVideoResolutions(cameraId: String): Array<Size> {
        return try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            val streamConfigurationMap = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            streamConfigurationMap?.highSpeedVideoSizes ?: emptyArray()
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to get high-speed video resolutions for $cameraId", e)
            emptyArray()
        }
    }
    
    /**
     * Gets supported FPS ranges for a specific high-speed video resolution.
     */
    fun getHighSpeedVideoFpsRangesForResolution(cameraId: String, resolution: Size): List<Range<Int>> {
        return try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            val streamConfigurationMap = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            streamConfigurationMap?.getHighSpeedVideoFpsRangesFor(resolution)?.toList() ?: emptyList()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get high-speed FPS ranges for $cameraId", e)
            emptyList()
        }
    }

    /**
     * Gets the maximum supported FPS for a given high-speed resolution.
     */
    fun getMaxHighSpeedFpsForResolution(cameraId: String, resolution: Size): Int {
        return try {
            val ranges = getHighSpeedVideoFpsRangesForResolution(cameraId, resolution)
            ranges.maxOfOrNull { it.upper } ?: 30 // Fallback to 30 if no ranges found
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get max high-speed FPS for $resolution on $cameraId", e)
            30
        }
    }

    // --- END HIGH-SPEED VIDEO SUPPORT ---

    /**
     * Checks if a camera supports manual focus
     */
    fun supportsManualFocus(cameraId: String): Boolean {
        return try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            val availableAfModes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
            availableAfModes?.contains(CameraCharacteristics.CONTROL_AF_MODE_OFF) == true
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to check manual focus support for $cameraId", e)
            false
        }
    }

    /**
     * Checks if a camera supports manual exposure
     */
    fun supportsManualExposure(cameraId: String): Boolean {
        return try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            val availableAeModes = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)
            availableAeModes?.contains(CameraCharacteristics.CONTROL_AE_MODE_OFF) == true
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to check manual exposure support for $cameraId", e)
            false
        }
    }

    /**
     * Gets the field of view for a camera
     */
    fun getFieldOfView(cameraId: String): Float {
        return try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.getOrNull(0) ?: 0f
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to get field of view for $cameraId", e)
            0f
        }
    }

    /**
     * Gets sensor size for a camera
     */
    fun getSensorSize(cameraId: String): Size {
        return try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            characteristics.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE) ?: Size(0, 0)
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to get sensor size for $cameraId", e)
            Size(0, 0)
        }
    }

    /**
     * Checks if a camera has flash
     */
    fun hasFlash(cameraId: String): Boolean {
        return try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } catch (e: CameraAccessException) {
            Log.e(TAG, "Failed to check flash support for $cameraId", e)
            false
        }
    }

    /**
     * Gets hardware level description
     */
    fun getHardwareLevelDescription(hardwareLevel: Int): String {
        return when (hardwareLevel) {
            HARDWARE_LEVEL_LEGACY -> "Legacy"
            HARDWARE_LEVEL_LIMITED -> "Limited"
            HARDWARE_LEVEL_FULL -> "Full"
            HARDWARE_LEVEL_3 -> "Level 3"
            HARDWARE_LEVEL_EXTERNAL -> "External"
            else -> "Unknown"
        }
    }

    private fun extractCameraCapabilities(characteristics: CameraCharacteristics): CameraCapabilities {
        val streamConfigurationMap = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)

        val fpsRanges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.toList() ?: emptyList()
        val maxFps = fpsRanges.maxOfOrNull { it.upper } ?: 30

        val resolutions = streamConfigurationMap?.getOutputSizes(ImageFormat.YUV_420_888)?.toList()
            ?: emptyList()
        val maxResolution = resolutions.maxByOrNull { it.width * it.height } ?: Size(0, 0)
        val minResolution = resolutions.minByOrNull { it.width * it.height } ?: Size(0, 0)

        val supportedFormats = streamConfigurationMap?.outputFormats?.toList() ?: emptyList()

        val afModes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
        val hasAutoFocus = afModes?.contains(CameraCharacteristics.CONTROL_AF_MODE_AUTO) == true

        val hasFlash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true

        val hasManualSensor = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) == true

        val hasManualPostProcessing = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING) == true

        val fov = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.getOrNull(0) ?: 0f
        val sensorSize = characteristics.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE) ?: Size(0, 0)

        return CameraCapabilities(
            supportedFpsRanges = fpsRanges,
            maxFps = maxFps,
            supportedResolutions = resolutions,
            maxResolution = maxResolution,
            minResolution = minResolution,
            supportedFormats = supportedFormats,
            hasAutoFocus = hasAutoFocus,
            hasFlash = hasFlash,
            hasManualSensor = hasManualSensor,
            hasManualPostProcessing = hasManualPostProcessing,
            fov = fov,
            sensorSize = sensorSize
        )
    }

    private fun calculateCameraScore(characteristics: CameraCharacteristics): Int {
        var score = 0

        // Prefer higher hardware level
        val hardwareLevel = characteristics.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
            ?: HARDWARE_LEVEL_LEGACY
        score += when (hardwareLevel) {
            HARDWARE_LEVEL_3 -> 100
            HARDWARE_LEVEL_FULL -> 80
            HARDWARE_LEVEL_LIMITED -> 40
            HARDWARE_LEVEL_LEGACY -> 10
            else -> 0
        }

        // Prefer cameras with higher max FPS
        val fpsRanges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
        val maxFps = fpsRanges?.maxOfOrNull { it.upper } ?: 30
        score += (maxFps / 10)

        // Prefer cameras with auto focus
        val afModes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
        if (afModes?.contains(CameraCharacteristics.CONTROL_AF_MODE_AUTO) == true) {
            score += 20
        }

        // Prefer cameras with flash
        if (characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true) {
            score += 10
        }

        // Prefer back cameras for motion detection
        val lensFacing = characteristics.get(CameraCharacteristics.LENS_FACING)
        if (lensFacing == CameraCharacteristics.LENS_FACING_BACK) {
            score += 30
        }

        return score
    }
}
