package com.motiondetector

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var motionStatus: TextView
    private lateinit var timerText: TextView
    private lateinit var sensitivityValueText: TextView
    private lateinit var fpsValueText: TextView
    private lateinit var currentFpsText: TextView
    private lateinit var thresholdValueText: TextView
    private lateinit var startStopButton: Button
    private lateinit var sensitivitySlider: SeekBar
    private lateinit var fpsSlider: SeekBar
    private lateinit var thresholdSlider: SeekBar

    private lateinit var cameraExecutor: ExecutorService
    private lateinit var motionDetector: MotionDetector
    private lateinit var timerManager: TimerManager
    private lateinit var mainHandler: Handler

    private var camera: Camera? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var isDetectionActive = false

    // FPS limiting variables
    private var targetFps = 15
    private var lastFrameTime = 0L
    private var frameInterval = 1000L / 15 // Default for 15 FPS
    private var actualFpsCounter = 0
    private var lastFpsUpdateTime = 0L

    companion object {
        private const val REQUEST_CODE_PERMISSIONS = 10
        private val REQUIRED_PERMISSIONS = arrayOf(Manifest.permission.CAMERA)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Initialize views
        previewView = findViewById(R.id.previewView)
        motionStatus = findViewById(R.id.motionStatus)
        timerText = findViewById(R.id.timerText)
        sensitivityValueText = findViewById(R.id.sensitivityValueText)
        fpsValueText = findViewById(R.id.fpsValueText)
        currentFpsText = findViewById(R.id.currentFpsText)
        thresholdValueText = findViewById(R.id.thresholdValueText)
        startStopButton = findViewById(R.id.startStopButton)
        sensitivitySlider = findViewById(R.id.sensitivitySlider)
        fpsSlider = findViewById(R.id.fpsSlider)
        thresholdSlider = findViewById(R.id.thresholdSlider)

        // Initialize camera executor and main handler
        cameraExecutor = Executors.newSingleThreadExecutor()
        mainHandler = Handler(Looper.getMainLooper())

        // Set up start/stop button
        startStopButton.setOnClickListener {
            toggleDetection()
        }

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

        // Initialize motion detector
        motionDetector = MotionDetector(
            sensitivity = 30,
            motionThreshold = 0.05
        )

        // Initialize timer manager
        timerManager = TimerManager { timeString ->
            runOnUiThread {
                timerText.text = "Timer: $timeString"
            }
        }

        // Check camera permissions
        if (allPermissionsGranted()) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(
                this,
                REQUIRED_PERMISSIONS,
                REQUEST_CODE_PERMISSIONS
            )
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)

        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            // Preview use case
            val preview = Preview.Builder()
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

            // Select back camera
            val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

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
            motionStatus.text = "Waiting for motion..."
            motionStatus.setTextColor(
                ContextCompat.getColor(this, android.R.color.white)
            )
        } else {
            // Stop detection
            startStopButton.text = "Start Detection"
            timerManager.reset()
            motionStatus.text = "Detection stopped"
            motionStatus.setTextColor(
                ContextCompat.getColor(this, android.R.color.darker_gray)
            )
        }
    }

    private fun processFrame(imageProxy: ImageProxy) {
        try {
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
                    currentFpsText.text = "Current FPS: $actualFps"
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
                    // Motion detected - start timer if not already running
                    if (!timerManager.isTimerRunning()) {
                        timerManager.start()
                        motionStatus.text = "Motion Detected!"
                        motionStatus.setTextColor(
                            ContextCompat.getColor(this, android.R.color.holo_green_light)
                        )
                    }
                } else {
                    // No motion - update status but keep timer running
                    if (!timerManager.isTimerRunning()) {
                        motionStatus.text = "Waiting for motion..."
                        motionStatus.setTextColor(
                            ContextCompat.getColor(this, android.R.color.white)
                        )
                    } else {
                        motionStatus.text = "Timer Running..."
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
                startCamera()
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
