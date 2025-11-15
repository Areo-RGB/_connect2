package com.motiondetector

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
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
    private lateinit var sensitivityText: TextView
    private lateinit var startStopButton: Button

    private lateinit var cameraExecutor: ExecutorService
    private lateinit var motionDetector: MotionDetector
    private lateinit var timerManager: TimerManager

    private var camera: Camera? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var isDetectionActive = false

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
        sensitivityText = findViewById(R.id.sensitivityText)
        startStopButton = findViewById(R.id.startStopButton)

        // Initialize camera executor
        cameraExecutor = Executors.newSingleThreadExecutor()

        // Set up start/stop button
        startStopButton.setOnClickListener {
            toggleDetection()
        }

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
