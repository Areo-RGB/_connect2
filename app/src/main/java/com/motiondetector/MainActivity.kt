package com.motiondetector

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import android.widget.LinearLayout
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    // UI Views
    private lateinit var previewView: PreviewView
    private lateinit var motionStatus: TextView
    private lateinit var timerText: TextView
    private lateinit var sensitivityValueText: TextView
    private lateinit var fpsValueText: TextView
    private lateinit var fpsOverlayText: TextView
    private lateinit var resolutionOverlayText: TextView
    private lateinit var thresholdValueText: TextView
    private lateinit var startStopButton: Button
    private lateinit var sensitivitySlider: SeekBar
    private lateinit var fpsSlider: SeekBar
    private lateinit var thresholdSlider: SeekBar
    private lateinit var cameraSelectorSpinner: Spinner

    // Tripwire UI Views
    private lateinit var tripwireView: View
    private lateinit var tripwirePositionSlider: SeekBar
    private lateinit var tripwireWidthSlider: SeekBar
    private lateinit var tripwirePositionValueText: TextView
    private lateinit var tripwireWidthValueText: TextView

    // Camera and processing
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var motionDetector: MotionDetector
    private lateinit var timerManager: TimerManager
    private lateinit var mainHandler: Handler

    private var camera: Camera? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var isDetectionActive = false
    private var timerStarted = false
    private var firstMotionDetected = false
    private var selectedCameraLensFacing = CameraSelector.LENS_FACING_BACK
    private var maxHardwareFps = 30
    private var currentResolution = ""

    // FPS limiting
    private var targetFps = 15
    private var lastFrameTime = 0L
    private var frameInterval = 1000L / 15
    private var actualFpsCounter = 0
    private var lastFpsUpdateTime = 0L

    // Tripwire state
    private var tripwirePosition: Float = 0.5f // 50%
    private var tripwireWidth: Float = 0.1f // 10%

    companion object {
        private const val REQUEST_CODE_PERMISSIONS = 10
        private val REQUIRED_PERMISSIONS = arrayOf(Manifest.permission.CAMERA)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Initialize views
        initializeViews()

        // Initialize camera executor and main handler
        cameraExecutor = Executors.newSingleThreadExecutor()
        mainHandler = Handler(Looper.getMainLooper())

        // Setup UI listeners
        setupListeners()

        // Initialize motion detector
        motionDetector = MotionDetector(
            sensitivity = 30,
            motionThreshold = 0.05
        )
        motionDetector.updateTripwire(tripwirePosition, tripwireWidth)

        // Initialize timer manager
        timerManager = TimerManager { timeString ->
            runOnUiThread {
                timerText.text = "Timer: $timeString"
            }
        }

        // Check camera permissions
        if (allPermissionsGranted()) {
            setupCameraSelector()
            // Set initial tripwire view state
            previewView.post { updateTripwireView() }
        } else {
            ActivityCompat.requestPermissions(
                this,
                REQUIRED_PERMISSIONS,
                REQUEST_CODE_PERMISSIONS
            )
        }
    }

    private fun initializeViews() {
        previewView = findViewById(R.id.previewView)
        previewView.scaleType = PreviewView.ScaleType.FIT_CENTER
        motionStatus = findViewById(R.id.motionStatus)
        timerText = findViewById(R.id.timerText)
        sensitivityValueText = findViewById(R.id.sensitivityValueText)
        fpsValueText = findViewById(R.id.fpsValueText)
        fpsOverlayText = findViewById(R.id.fpsOverlayText)
        resolutionOverlayText = findViewById(R.id.resolutionOverlayText)
        thresholdValueText = findViewById(R.id.thresholdValueText)
        startStopButton = findViewById(R.id.startStopButton)
        sensitivitySlider = findViewById(R.id.sensitivitySlider)
        fpsSlider = findViewById(R.id.fpsSlider)
        thresholdSlider = findViewById(R.id.thresholdSlider)
        cameraSelectorSpinner = findViewById(R.id.cameraSelector)

        // Tripwire views
        tripwireView = findViewById(R.id.tripwireView)
        tripwirePositionSlider = findViewById(R.id.tripwirePositionSlider)
        tripwireWidthSlider = findViewById(R.id.tripwireWidthSlider)
        tripwirePositionValueText = findViewById(R.id.tripwirePositionValueText)
        tripwireWidthValueText = findViewById(R.id.tripwireWidthValueText)
    }

    private fun setupListeners() {
        // Set up start/stop button
        startStopButton.setOnClickListener {
            toggleDetection()
        }

        // Set up tripwire position slider
        tripwirePositionSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                tripwirePosition = progress / 100f
                tripwirePositionValueText.text = "Position: $progress%"
                if (fromUser) {
                    motionDetector.updateTripwire(tripwirePosition, tripwireWidth)
                    updateTripwireView()
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // Set up tripwire width slider
        tripwireWidthSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                // Min value is 1, so progress is never 0
                tripwireWidth = progress / 100f
                tripwireWidthValueText.text = "Width: $progress%"
                if (fromUser) {
                    motionDetector.updateTripwire(tripwirePosition, tripwireWidth)
                    updateTripwireView()
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // Set up sensitivity slider
        sensitivitySlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                sensitivityValueText.text = "Sensitivity: $progress"
                if (fromUser) {
                    motionDetector.updateSensitivity(progress)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // Set up FPS slider
        fpsSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (progress == 0) return // Avoid division by zero
                targetFps = progress
                frameInterval = 1000L / progress
                fpsValueText.text = "Target FPS: $progress"
                if (fromUser) {
                    updateImageAnalysisFps()
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // Set up threshold slider
        thresholdSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val threshold = progress / 100f
                thresholdValueText.text = "Threshold: ${progress}%"
                if (fromUser) {
                    motionDetector.updateMotionThreshold(threshold)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    private fun updateTripwireView() {
        val previewWidth = previewView.width
        if (previewWidth == 0) {
            // View not laid out yet, retry
            previewView.post { updateTripwireView() }
            return
        }

        val viewWidth = (previewWidth * tripwireWidth).toInt()
        val viewMarginStart = (previewWidth * (tripwirePosition - tripwireWidth / 2)).toInt()

        val params = tripwireView.layoutParams as ConstraintLayout.LayoutParams
        params.width = viewWidth.coerceAtLeast(1)
        params.marginStart = viewMarginStart.coerceAtLeast(0)
        tripwireView.layoutParams = params
    }

    private fun setupCameraSelector() {
        val cameraOptions = mutableListOf<String>()

        // Check available cameras
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            // Check for back camera
            if (cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                cameraOptions.add("Back Camera")
            }

            // Check for front camera
            if (cameraProvider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                cameraOptions.add("Front Camera")
            }

            // Set up spinner adapter
            val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, cameraOptions)
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            cameraSelectorSpinner.adapter = adapter

            // Set default selection
            val defaultIndex = if (selectedCameraLensFacing == CameraSelector.LENS_FACING_FRONT &&
                                  cameraOptions.contains("Front Camera")) 1 else 0
            cameraSelectorSpinner.setSelection(defaultIndex)

            // Set up selection listener
            cameraSelectorSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                    val selectedOption = cameraOptions[position]
                    selectedCameraLensFacing = if (selectedOption == "Front Camera") {
                        CameraSelector.LENS_FACING_FRONT
                    } else {
                        CameraSelector.LENS_FACING_BACK
                    }

                    // Restart camera with new selection
                    startCamera()
                    // Detect FPS capabilities after camera is started
                    detectHardwareFps()
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }

            // Start camera initially and then detect FPS capabilities
            startCamera()
            detectHardwareFps()

        }, ContextCompat.getMainExecutor(this))
    }

    private fun detectHardwareFps() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            try {
                val cameraSelector = if (selectedCameraLensFacing == CameraSelector.LENS_FACING_FRONT) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }

                // Get camera info to determine FPS capabilities
                val preview = Preview.Builder()
                    .setTargetAspectRatio(androidx.camera.core.AspectRatio.RATIO_16_9)
                    .build()
                val imageAnalysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .build()

                val camera = cameraProvider.bindToLifecycle(
                    this, cameraSelector, preview, imageAnalysis
                )

                // Get camera characteristics to determine max FPS
                val cameraInfo = camera.cameraInfo

                // Find the maximum FPS
                // For now, use reasonable defaults for FPS
                maxHardwareFps = if (selectedCameraLensFacing == CameraSelector.LENS_FACING_FRONT) {
                    30  // Front cameras usually support up to 30 FPS
                } else {
                    60  // Back cameras often support up to 60 FPS
                }

                // Update FPS slider max value
                updateFpsSliderMax()

                // Re-bind the camera properly after FPS detection
                startCamera()

            } catch (e: Exception) {
                // Use default values if detection fails
                maxHardwareFps = 30
                updateFpsSliderMax()
                // Make sure camera is started even if FPS detection fails
                startCamera()
            }

        }, ContextCompat.getMainExecutor(this))
    }

    private fun updateFpsSliderMax() {
        fpsSlider.max = maxHardwareFps

        // Update the FPS range labels
        val fpsText = fpsValueText.text.toString().split(": ")[0]
        fpsValueText.text = "$fpsText: $targetFps (max: $maxHardwareFps)"

        // Adjust layout for FPS range display
        val rootView = findViewById<LinearLayout>(R.id.scroll_view_content) ?: return

        // Find and update the FPS range text views
        for (i in 0 until rootView.childCount) {
            val child = rootView.getChildAt(i)
            if (child is LinearLayout && child.tag == "fps_range_layout") {
                val minText = child.getChildAt(0) as TextView
                val maxText = child.getChildAt(1) as TextView
                minText.text = "1 FPS"
                maxText.text = "$maxHardwareFps FPS"
                return
            }
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            // Preview use case
            val preview = Preview.Builder()
                .setTargetAspectRatio(androidx.camera.core.AspectRatio.RATIO_16_9)
                .build()
                .also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

            // Image analysis use case for motion detection
            imageAnalysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor) { imageProxy ->
                        processFrame(imageProxy)
                    }
                }

            // Select camera based on user selection
            val cameraSelector = if (selectedCameraLensFacing == CameraSelector.LENS_FACING_FRONT) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }

            try {
                // Unbind all use cases before rebinding
                cameraProvider.unbindAll()

                // Bind use cases to camera
                camera = cameraProvider.bindToLifecycle(
                    this,
                    cameraSelector,
                    preview,
                    imageAnalysis
                )

            } catch (exc: Exception) {
                Toast.makeText(
                    this,
                    "Failed to bind camera: ${exc.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }

        }, ContextCompat.getMainExecutor(this))
    }

    private fun toggleDetection() {
        isDetectionActive = !isDetectionActive

        if (isDetectionActive) {
            // Start detection
            startStopButton.text = "Stop Detection"
            motionDetector.reset()
            timerManager.reset()
            timerStarted = false
            firstMotionDetected = false
            motionStatus.text = "Waiting for first motion..."
            motionStatus.setTextColor(
                ContextCompat.getColor(this, android.R.color.white)
            )
        } else {
            // Stop detection
            startStopButton.text = "Start Detection"
            timerManager.reset()
            timerStarted = false
            firstMotionDetected = false
            motionStatus.text = "Detection stopped"
            motionStatus.setTextColor(
                ContextCompat.getColor(this, android.R.color.darker_gray)
            )
        }
    }

    private fun processFrame(imageProxy: ImageProxy) {
        try {
            // Check for resolution change and update UI
            val newResolution = "${imageProxy.width}x${imageProxy.height}"
            if (newResolution != currentResolution) {
                currentResolution = newResolution
                mainHandler.post {
                    resolutionOverlayText.text = currentResolution
                }
            }

            val currentTime = System.currentTimeMillis()

            // FPS limiting - only process frames at the target rate
            if (currentTime - lastFrameTime < frameInterval) {
                imageProxy.close()
                return
            }

            lastFrameTime = currentTime
            actualFpsCounter++

            // Update FPS display every second
            if (currentTime - lastFpsUpdateTime >= 1000) {
                val actualFps = actualFpsCounter
                actualFpsCounter = 0
                lastFpsUpdateTime = currentTime

                mainHandler.post {
                    fpsOverlayText.text = "FPS: $actualFps"
                }
            }

            // Only process motion if detection is active
            if (!isDetectionActive) {
                imageProxy.close()
                return
            }

            val motionDetected = motionDetector.detectMotion(imageProxy)

            runOnUiThread {
                if (motionDetected) {
                    if (!timerStarted) {
                        // First motion detection - start timer
                        timerManager.start()
                        timerStarted = true
                        firstMotionDetected = true
                        motionStatus.text = "Timer Started - First Motion!"
                        motionStatus.setTextColor(
                            ContextCompat.getColor(this, android.R.color.holo_green_light)
                        )
                    } else if (firstMotionDetected) {
                        // Second motion detection - stop timer
                        timerManager.stop()
                        timerStarted = false
                        firstMotionDetected = false
                        motionStatus.text = "Timer Stopped - Second Motion!"
                        motionStatus.setTextColor(
                            ContextCompat.getColor(this, android.R.color.holo_red_light)
                        )
                    }
                } else {
                    // No motion detected
                    if (!timerStarted) {
                        if (firstMotionDetected) {
                            motionStatus.text = "Waiting for second motion..."
                            motionStatus.setTextColor(
                                ContextCompat.getColor(this, android.R.color.holo_orange_light)
                            )
                        } else {
                            motionStatus.text = "Waiting for first motion..."
                            motionStatus.setTextColor(
                                ContextCompat.getColor(this, android.R.color.white)
                            )
                        }
                    } else {
                        motionStatus.text = "Timer running - waiting for second motion..."
                        motionStatus.setTextColor(
                            ContextCompat.getColor(this, android.R.color.holo_orange_light)
                        )
                    }
                }
            }
        } finally {
            imageProxy.close()
        }
    }

    private fun updateImageAnalysisFps() {
        // Restart camera with new FPS settings
        if (camera != null) {
            startCamera()
        }
    }

    private fun allPermissionsGranted() = REQUIRED_PERMISSIONS.all {
        ContextCompat.checkSelfPermission(baseContext, it) == PackageManager.PERMISSION_GRANTED
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            if (allPermissionsGranted()) {
                // Set up camera selector after permissions are granted
                setupCameraSelector()
                // Set initial tripwire view state
                previewView.post { updateTripwireView() }
            } else {
                Toast.makeText(
                    this,
                    "Camera permission is required to use this app",
                    Toast.LENGTH_SHORT
                ).show()
                finish()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        timerManager.cleanup()
    }
}
