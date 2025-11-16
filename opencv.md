Of course. Here is a step-by-step guide on how to integrate the latest OpenCV for Android SDK into your Motion Detector application to replace the existing detection logic with a more powerful, robust solution.

This guide is based on the modern approach of adding OpenCV as a Gradle dependency, which is much simpler than the older manual methods.

### Step 1: Add the OpenCV Dependency to Your Project

First, we need to add the OpenCV library to your app's Gradle build file. This will automatically download and link the library with your project.

I am proposing an update to `app/build.gradle.kts` to include the OpenCV dependency.

```markdown
# app/build.gradle.kts
import com.android.build.gradle.internal.cxx.configure.gradleLocalProperties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
}

val localProperties = gradleLocalProperties(rootDir)
val supabaseUrl = (localProperties.getProperty("supabase.url") ?: "").ifBlank { "" }
val supabaseAnonKey = (localProperties.getProperty("supabase.anon.key") ?: "").ifBlank { "" }
val supabaseBomVersion = "3.0.2"
val ktorVersion = "3.0.1"

if (supabaseUrl.isBlank() || supabaseAnonKey.isBlank()) {
    logger.warn("Supabase credentials are missing in local.properties (supabase.url / supabase.anon.key)")
}

android {
    namespace = "com.motiondetector"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.motiondetector"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"

        buildConfigField("String", "SUPABASE_URL", "\"$supabaseUrl\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"$supabaseAnonKey\"")
    }

    buildTypes {
        debug {
            isDebuggable = true
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            // Optimize for hot reload
            isMinifyEnabled = false
            isJniDebuggable = true
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlinOptions {
        jvmTarget = "11"
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true  // Required for buildConfigField usage
    }

    // Optimizations for development builds
    androidComponents {
        beforeVariants(selector().withBuildType("debug")) { variantBuilder ->
            variantBuilder.enableAndroidTest = false
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.10.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.6.2")

    // OpenCV Android Dependency
    implementation("com.quickbirdstudios:opencv:4.5.3")


    implementation(platform("io.github.jan-tennert.supabase:bom:$supabaseBomVersion"))
    implementation("io.github.jan-tennert.supabase:postgrest-kt")
    implementation("io.github.jan-tennert.supabase:realtime-kt")
    implementation("io.github.jan-tennert.supabase:auth-kt")

    implementation("io.ktor:ktor-client-core:$ktorVersion")
    implementation("io.ktor:ktor-client-okhttp:$ktorVersion")
    implementation("io.ktor:ktor-client-plugins:$ktorVersion")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.2")
}
```

After adding this, **sync your project with the Gradle files**. Android Studio will download the library.

### Step 2: Initialize OpenCV in Your Application

OpenCV's native libraries need to be loaded when the app starts. The easiest way to do this is inside your `MainActivity`.

I will update `MainActivity.kt` to load the OpenCV library on startup.

```markdown
# app/src/main/java/com/motiondetector/MainActivity.kt
package com.motiondetector

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import android.hardware.camera2.CameraCharacteristics
import android.util.Log
import android.widget.LinearLayout
import android.util.Size
import com.motiondetector.lobby.DeviceRole
import com.motiondetector.lobby.LobbySessionManager
import com.motiondetector.lobby.TimingEventPayload
import com.motiondetector.lobby.TimingEventType
import org.opencv.android.OpenCVLoader

class MainActivity : AppCompatActivity() {

    // UI Views
    private lateinit var previewView: CameraPreview
    private lateinit var motionStatus: TextView
    private lateinit var timerText: TextView
    private lateinit var sensitivityValueText: TextView
    private lateinit var fpsValueText: TextView
    private lateinit var fpsOverlayText: TextView
    private lateinit var resolutionOverlayText: TextView
    private lateinit var thresholdValueText: TextView
    private lateinit var delayValueText: TextView
    private lateinit var startStopButton: Button
    private lateinit var openLobbyButton: Button
    private lateinit var sensitivitySlider: SeekBar
    private lateinit var fpsSlider: SeekBar
    private lateinit var thresholdSlider: SeekBar
    private lateinit var delaySlider: SeekBar
    private lateinit var cameraSelectorSpinner: Spinner
    private lateinit var resolutionSelectorSpinner: Spinner

    // Tripwire UI Views
    private lateinit var tripwireView: View
    private lateinit var tripwirePositionSlider: SeekBar
    private lateinit var tripwireWidthSlider: SeekBar
    private lateinit var tripwirePositionValueText: TextView
    private lateinit var tripwireWidthValueText: TextView

    // Camera and processing
    private lateinit var camera2Manager: Camera2Manager
    private lateinit var characteristicsHelper: CameraCharacteristicsHelper
    private lateinit var motionDetector: MotionDetector
    private lateinit var timerManager: TimerManager
    private lateinit var mainHandler: Handler
    private val timingEventListener = object : LobbySessionManager.TimingEventListener {
        override fun onTimingEvent(event: TimingEventPayload) {
            handleRemoteTimingEvent(event)
        }
    }
    private val detectionStateListener = object : LobbySessionManager.DetectionStateListener {
        override fun onDetectionStateChanged(active: Boolean) {
            setDetectionActive(active, triggeredByRemote = true)
        }
    }

    private var isDetectionActive = false
    private var timerStarted = false
    private var firstMotionDetected = false
    private var selectedCameraLensFacing = CameraCharacteristics.LENS_FACING_BACK
    private var maxHardwareFps = 30
    private var currentResolution = ""
    private var availableResolutions: List<Size> = emptyList()
    private var selectedResolutionIndex = 0

    // FPS limiting
    private var targetFps = 15
    private var lastFrameTime = 0L
    private var frameInterval = 1000L / 15
    private var actualFpsCounter = 0
    private var lastFpsUpdateTime = 0L
    private var minDetectionDelayMs = 500L
    private var lastDetectionTimestamp = 0L
    private var startEventSent = false
    private var splitEventSent = false
    private var finishEventSent = false
    private val triggeredSplitMarkers = mutableSetOf<String>()
    private var roleWarningShown = false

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

        // Initialize OpenCV
        if (OpenCVLoader.initDebug()) {
            Log.d("OpenCV", "OpenCV initialized successfully")
        } else {
            Log.e("OpenCV", "OpenCV initialization failed")
        }

        // Initialize views
        initializeViews()

        // Initialize Camera2 components and main handler
        characteristicsHelper = CameraCharacteristicsHelper(this)
        camera2Manager = Camera2Manager(this, this)
        mainHandler = Handler(Looper.getMainLooper())

        // Set up Camera2 callbacks
        setupCamera2Callbacks()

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

        // Initialize Camera2Manager
        camera2Manager.initialize()

        // Check camera permissions
        if (allPermissionsGranted()) {
            setupCameraSelector()
            setupResolutionSelector()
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

    override fun onResume() {
        super.onResume()
        LobbySessionManager.timingEventListener = timingEventListener
        LobbySessionManager.detectionStateListener = detectionStateListener
    }

    override fun onPause() {
        super.onPause()
        if (LobbySessionManager.timingEventListener === timingEventListener) {
            LobbySessionManager.timingEventListener = null
        }
        if (LobbySessionManager.detectionStateListener === detectionStateListener) {
            LobbySessionManager.detectionStateListener = null
        }
    }

    private fun setupCamera2Callbacks() {
        camera2Manager.setCallback(object : Camera2Manager.Camera2ManagerCallback {
            override fun onCameraOpened() {
                android.util.Log.d("MainActivity", "Camera opened callback received")
                mainHandler.post {
                    android.util.Log.d("MainActivity", "Setting texture view and starting preview")
                    camera2Manager.setTextureView(previewView)

                    // The preview's callback needs to be set up to handle surface creation.
                    previewView.setCallback(object : CameraPreview.PreviewCallback {
                        override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                            android.util.Log.d("MainActivity", "SurfaceTexture is available. Starting preview.")
                            camera2Manager.startPreview()
                        }

                        override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                            android.util.Log.d("MainActivity", "SurfaceTexture size changed.")
                        }

                        override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                            android.util.Log.d("MainActivity", "SurfaceTexture destroyed.")
                            return true
                        }

                        override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) {}
                    })
                    
                    // If the surface is already available (e.g. when switching cameras),
                    // onSurfaceTextureAvailable will not be called again. We must start the preview manually.
                    if (previewView.isSurfaceAvailable()) {
                        android.util.Log.d("MainActivity", "Surface was already available. Starting preview manually.")
                        camera2Manager.startPreview()
                    }
                }
            }

            override fun onCameraClosed() {
                android.util.Log.d("MainActivity", "Camera closed callback received")
                // Handle camera closure
            }

            override fun onCameraError(error: String) {
                android.util.Log.e("MainActivity", "Camera error: $error")
                mainHandler.post {
                    Toast.makeText(this@MainActivity, "Camera error: $error", Toast.LENGTH_SHORT).show()
                }
            }

            override fun onFrameAvailable(data: ByteArray, width: Int, height: Int, timestamp: Long) {
                processCameraFrame(data, width, height, timestamp)
            }

            override fun onResolutionChanged(resolution: String) {
                android.util.Log.d("MainActivity", "Resolution changed: $resolution")
                mainHandler.post {
                    currentResolution = resolution
                    resolutionOverlayText.text = currentResolution
                }
            }

            override fun onFpsCapabilitiesChanged(maxFps: Int) {
                android.util.Log.d("MainActivity", "FPS capabilities changed: maxFps=$maxFps")
                mainHandler.post {
                    maxHardwareFps = maxFps
                    updateFpsSliderMax()
                }
            }
        })
    }

    private fun initializeViews() {
        previewView = findViewById(R.id.previewView)
        previewView.setScaleType(CameraPreview.ScaleType.FIT_CENTER)
        motionStatus = findViewById(R.id.motionStatus)
        timerText = findViewById(R.id.timerText)
        sensitivityValueText = findViewById(R.id.sensitivityValueText)
        fpsValueText = findViewById(R.id.fpsValueText)
        fpsOverlayText = findViewById(R.id.fpsOverlayText)
        resolutionOverlayText = findViewById(R.id.resolutionOverlayText)
        thresholdValueText = findViewById(R.id.thresholdValueText)
        delayValueText = findViewById(R.id.delayValueText)
        startStopButton = findViewById(R.id.startStopButton)
        openLobbyButton = findViewById(R.id.openLobbyButton)
        sensitivitySlider = findViewById(R.id.sensitivitySlider)
        fpsSlider = findViewById(R.id.fpsSlider)
        thresholdSlider = findViewById(R.id.thresholdSlider)
        delaySlider = findViewById(R.id.delaySlider)
        cameraSelectorSpinner = findViewById(R.id.cameraSelector)
        resolutionSelectorSpinner = findViewById(R.id.resolutionSelector)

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

        openLobbyButton.setOnClickListener {
            startActivity(Intent(this@MainActivity, LobbyActivity::class.java))
            finish()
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
                    camera2Manager.setTargetFps(progress)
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

        delayValueText.text = "Delay: ${minDetectionDelayMs} ms"
        delaySlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                minDetectionDelayMs = progress.toLong()
                delayValueText.text = "Delay: ${progress} ms"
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
        android.util.Log.d("MainActivity", "Setting up camera selector")
        val cameraOptions = mutableListOf<String>()
        val availableCameras = mutableListOf<Int>()

        // Check available cameras using CameraCharacteristicsHelper
        val cameras = characteristicsHelper.getAllCameras()
        android.util.Log.d("MainActivity", "Found ${cameras.size} cameras")

        for (cameraInfo in cameras) {
            android.util.Log.d("MainActivity", "Camera: ${cameraInfo.cameraId}, lensFacing: ${cameraInfo.lensFacing}")
            when (cameraInfo.lensFacing) {
                CameraCharacteristics.LENS_FACING_BACK -> {
                    cameraOptions.add("Back Camera")
                    availableCameras.add(CameraCharacteristics.LENS_FACING_BACK)
                    android.util.Log.d("MainActivity", "Added Back Camera option")
                }
                CameraCharacteristics.LENS_FACING_FRONT -> {
                    cameraOptions.add("Front Camera")
                    availableCameras.add(CameraCharacteristics.LENS_FACING_FRONT)
                    android.util.Log.d("MainActivity", "Added Front Camera option")
                }
            }
        }

        if (cameraOptions.isEmpty()) {
            android.util.Log.e("MainActivity", "No cameras available!")
            Toast.makeText(this, "No cameras available", Toast.LENGTH_SHORT).show()
            return
        }

        android.util.Log.d("MainActivity", "Camera options: $cameraOptions")
        android.util.Log.d("MainActivity", "Available cameras: $availableCameras")

        // Set up spinner adapter
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, cameraOptions)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        cameraSelectorSpinner.adapter = adapter

        // Set default selection
        val defaultIndex = if (selectedCameraLensFacing == CameraCharacteristics.LENS_FACING_FRONT &&
                              cameraOptions.contains("Front Camera")) 1 else 0
        android.util.Log.d("MainActivity", "Setting default selection to index: $defaultIndex")
        cameraSelectorSpinner.setSelection(defaultIndex)

        // Set up selection listener
        cameraSelectorSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                android.util.Log.d("MainActivity", "Spinner item selected: position=$position, camera=${availableCameras[position]}")
                selectedCameraLensFacing = availableCameras[position]

                // Update resolution selector for new camera
                setupResolutionSelector()

                // Restart camera with new selection
                startCamera()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {
                android.util.Log.d("MainActivity", "Nothing selected in camera spinner")
            }
        }
    }

    private fun setupResolutionSelector() {
        android.util.Log.d("MainActivity", "Setting up resolution selector")

        // Get available resolutions for the currently selected camera
        availableResolutions = getAvailableResolutions()

        if (availableResolutions.isEmpty()) {
            android.util.Log.e("MainActivity", "No resolutions available!")
            Toast.makeText(this, "No resolutions available", Toast.LENGTH_SHORT).show()
            return
        }

        // Filter resolutions with max limit of 1920x1080 (and vertical equivalent)
        val maxResolution = 1920 * 1080 // 2,073,600 pixels
        val filteredResolutions = availableResolutions.filter { resolution ->
            val resolutionPixels = resolution.width * resolution.height
            // Only include resolutions that don't exceed 1920x1080 (2,073,600 pixels)
            // This includes both horizontal (1920x1080) and vertical (1080x1920) orientations
            resolutionPixels <= maxResolution
        }.sortedByDescending { it.width * it.height }

        val resolutionOptions = filteredResolutions.map { "${it.width}x${it.height}" }
        android.util.Log.d("MainActivity", "Resolution options: $resolutionOptions")

        // Set up spinner adapter
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, resolutionOptions)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        resolutionSelectorSpinner.adapter = adapter

        // Set default selection to highest resolution that supports 60fps, or highest available
        selectedResolutionIndex = if (filteredResolutions.isNotEmpty()) 0 else 0
        resolutionSelectorSpinner.setSelection(selectedResolutionIndex)

        // Set default resolution in camera manager
        if (filteredResolutions.isNotEmpty()) {
            val defaultResolution = filteredResolutions[0]
            camera2Manager.setTargetResolution(defaultResolution)
            android.util.Log.d("MainActivity", "Setting default resolution to: ${defaultResolution.width}x${defaultResolution.height}")
        }

        // Set up selection listener
        resolutionSelectorSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                android.util.Log.d("MainActivity", "Resolution selected: position=$position, resolution=${filteredResolutions[position]}")
                selectedResolutionIndex = position

                val selectedResolution = filteredResolutions[position]

                // Set target resolution in camera manager
                camera2Manager.setTargetResolution(selectedResolution)

                // Set target FPS to 60 for smooth motion detection
                targetFps = 60
                fpsSlider.progress = 60
                fpsValueText.text = "Target FPS: 60"
                camera2Manager.setTargetFps(60)

                // Camera restart is handled automatically by setTargetResolution
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {
                android.util.Log.d("MainActivity", "Nothing selected in resolution spinner")
            }
        }
    }

    private fun getAvailableResolutions(): List<Size> {
        val cameraId = characteristicsHelper.findBestCamera(selectedCameraLensFacing)
        return cameraId?.let { id ->
            characteristicsHelper.getSupportedResolutions(id, android.graphics.ImageFormat.YUV_420_888)
                .sortedByDescending { it.width * it.height }
        } ?: emptyList()
    }

    private fun detectHardwareFps() {
        // FPS capabilities are now detected automatically via Camera2Manager callbacks
        // This method is kept for compatibility but functionality moved to Camera2Manager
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
        android.util.Log.d("MainActivity", "Starting camera with lens facing: $selectedCameraLensFacing")
        camera2Manager.switchCamera(selectedCameraLensFacing)
    }

    private fun toggleDetection() {
        setDetectionActive(!isDetectionActive, triggeredByRemote = false)
    }

    private fun setDetectionActive(active: Boolean, triggeredByRemote: Boolean) {
        if (isDetectionActive == active && triggeredByRemote) return
        if (isDetectionActive == active && !triggeredByRemote) return

        isDetectionActive = active

        triggeredSplitMarkers.clear()
        runOnUiThread {
            if (isDetectionActive) {
                startStopButton.text = "Stop Detection"
                motionDetector.reset()
                timerManager.reset()
                timerStarted = false
                firstMotionDetected = false
                lastDetectionTimestamp = 0L
                startEventSent = false
                splitEventSent = false
                finishEventSent = false
                motionStatus.text = "Waiting for first motion..."
                motionStatus.setTextColor(
                    ContextCompat.getColor(this, android.R.color.white)
                )
            } else {
                startStopButton.text = "Start Detection"
                timerManager.reset()
                timerStarted = false
                firstMotionDetected = false
                lastDetectionTimestamp = 0L
                startEventSent = false
                splitEventSent = false
                finishEventSent = false
                motionStatus.text = "Detection stopped"
                motionStatus.setTextColor(
                    ContextCompat.getColor(this, android.R.color.darker_gray)
                )
            }
        }

        if (!triggeredByRemote) {
            val controller = LobbySessionManager.timingController
            if (controller?.isHost() == true) {
                LobbySessionManager.requestDetectionState(active)
            }
        }
    }

    private fun processCameraFrame(data: ByteArray, width: Int, height: Int, timestamp: Long) {
        val currentTime = System.currentTimeMillis()

        // Update FPS display every second
        actualFpsCounter++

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
            return
        }

        // Convert byte array to ImageProxy compatible format for MotionDetector
        // For now, we'll need to modify MotionDetector to accept byte arrays directly
        var motionDetected = motionDetector.detectMotionFromByteArray(data, width, height)
        if (motionDetected) {
            val elapsed = currentTime - lastDetectionTimestamp
            if (lastDetectionTimestamp != 0L && elapsed < minDetectionDelayMs) {
                motionDetected = false
            } else {
                lastDetectionTimestamp = currentTime
            }
        }

        val controller = LobbySessionManager.timingController
        val role = controller?.currentRole()
        if (controller == null) {
            handleStandaloneMotion(motionDetected)
            return
        }

        if (role == null) {
            maybeShowMissingRoleToast()
            handleStandaloneMotion(motionDetected)
            return
        } else {
            roleWarningShown = false
            handleDistributedMotion(motionDetected, role)
        }
    }

    private fun updateImageAnalysisFps() {
        // FPS is now handled directly by Camera2Manager
        // This method is kept for compatibility
    }

    private fun handleStandaloneMotion(motionDetected: Boolean) {
        runOnUiThread {
            if (motionDetected) {
                if (!timerStarted) {
                    timerManager.start()
                    timerStarted = true
                    firstMotionDetected = true
                    motionStatus.text = "Timer Started - First Motion!"
                    motionStatus.setTextColor(
                        ContextCompat.getColor(this, android.R.color.holo_green_light)
                    )
                } else if (firstMotionDetected) {
                    timerManager.stop()
                    timerStarted = false
                    firstMotionDetected = false
                    motionStatus.text = "Timer Stopped - Second Motion!"
                    motionStatus.setTextColor(
                        ContextCompat.getColor(this, android.R.color.holo_red_light)
                    )
                }
            } else {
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
    }

    private fun handleDistributedMotion(motionDetected: Boolean, role: DeviceRole) {
        if (!isDetectionActive) return

        updateDistributedStatus(role)

        if (!motionDetected) return

        when {
            role == DeviceRole.START -> {
                if (!startEventSent) {
                    startEventSent = true
                    triggeredSplitMarkers.clear()
                    if (!timerStarted) {
                        timerManager.start()
                        timerStarted = true
                    }
                    LobbySessionManager.requestTimingEvent(TimingEventType.START, role.markerLabel)
                }
            }
            role.isSplitRole() -> {
                val marker = role.markerLabel ?: "split"
                if (triggeredSplitMarkers.add(marker)) {
                    splitEventSent = true
                    LobbySessionManager.requestTimingEvent(TimingEventType.SPLIT, marker)
                }
            }
            role == DeviceRole.FINISH -> {
                if (!finishEventSent) {
                    finishEventSent = true
                    if (timerStarted) {
                        timerManager.stop()
                        timerStarted = false
                    }
                    LobbySessionManager.requestTimingEvent(TimingEventType.FINISH, role.markerLabel)
                }
            }
        }

        updateDistributedStatus(role)
    }

    private fun maybeShowMissingRoleToast() {
        if (roleWarningShown) return
        roleWarningShown = true
        runOnUiThread {
            Toast.makeText(
                this,
                getString(R.string.role_missing_warning),
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun updateDistributedStatus(role: DeviceRole) {
        runOnUiThread {
            val (status, color) = when {
                role == DeviceRole.START -> {
                    if (startEventSent) {
                        if (timerStarted) "Start signal sent - timer running" to android.R.color.holo_green_light
                        else "Start signal sent" to android.R.color.holo_green_light
                    } else {
                        "Start role armed..." to android.R.color.white
                    }
                }
                role.isSplitRole() -> {
                    val marker = role.markerLabel ?: "split"
                    val armedText = "Split ${marker.uppercase()} armed..."
                    if (triggeredSplitMarkers.contains(marker)) {
                        "Split ${marker.uppercase()} signal sent" to android.R.color.holo_orange_light
                    } else {
                        armedText to android.R.color.white
                    }
                }
                role == DeviceRole.FINISH -> {
                    if (finishEventSent) "Finish signal sent" to android.R.color.holo_red_light
                    else "Finish role armed..." to android.R.color.white
                }
                else -> "Role armed..." to android.R.color.white
            }
            motionStatus.text = status
            motionStatus.setTextColor(ContextCompat.getColor(this, color))
        }
    }

    private fun handleRemoteTimingEvent(event: TimingEventPayload) {
        when (event.eventType) {
            TimingEventType.START -> {
                if (!timerStarted) {
                    timerManager.reset()
                    timerManager.start()
                    timerStarted = true
                }
                startEventSent = true
                splitEventSent = false
                finishEventSent = false
                triggeredSplitMarkers.clear()
            }
            TimingEventType.SPLIT -> {
                splitEventSent = true
                event.markerLabel?.let { triggeredSplitMarkers.add(it) }
            }
            TimingEventType.FINISH -> {
                if (timerStarted) {
                    timerManager.stop()
                    timerStarted = false
                }
                finishEventSent = true
            }
        }
        showGlobalTimingStatus(event)
        LobbySessionManager.currentRole()?.let { updateDistributedStatus(it) }
    }

    private fun showGlobalTimingStatus(event: TimingEventPayload) {
        val markerSuffix = event.markerLabel?.let { " [${it.uppercase()}]" } ?: ""
        val (text, color) = when (event.eventType) {
            TimingEventType.START -> "Start signal$markerSuffix (${event.deviceId.take(6)})" to android.R.color.holo_green_light
            TimingEventType.SPLIT -> "Split signal$markerSuffix (${event.deviceId.take(6)})" to android.R.color.holo_orange_light
            TimingEventType.FINISH -> "Finish signal$markerSuffix (${event.deviceId.take(6)})" to android.R.color.holo_red_light
        }
        runOnUiThread {
            motionStatus.text = text
            motionStatus.setTextColor(ContextCompat.getColor(this, color))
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
                setupResolutionSelector()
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
        camera2Manager.cleanup()
        timerManager.cleanup()
    }
}
```

### Step 3: Create a New Motion Detector Class Using OpenCV

Now, let's create a new motion detector that uses OpenCV's powerful `BackgroundSubtractorMOG2`. This algorithm is excellent at learning the background of a scene and isolating moving objects, making it far more reliable.

Create a new file named `OpenCvMotionDetector.kt` and add the following code.

```markdown
# app/src/main/java/com/motiondetector/OpenCvMotionDetector.kt
package com.motiondetector

import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.video.Video
import kotlin.math.abs

class OpenCvMotionDetector(
    private var motionThreshold: Double = 25.0 // Threshold for foreground detection
) {
    // Background subtractor algorithm
    private var backgroundSubtractor = Video.createBackgroundSubtractorMOG2()

    // Mats to store different stages of image processing
    private lateinit var yuvMat: Mat
    private lateinit var grayMat: Mat
    private lateinit var blurredMat: Mat
    private lateinit var fgMask: Mat

    private var frameWidth: Int = 0
    private var frameHeight: Int = 0

    // Tripwire properties
    private var tripwirePosition: Float = 0.5f
    private var tripwireWidth: Float = 0.1f

    fun detectMotionFromByteArray(data: ByteArray, width: Int, height: Int): Boolean {
        if (!::yuvMat.isInitialized || frameWidth != width || frameHeight != height) {
            initializeMats(width, height)
        }

        // Put the YUV camera data into an OpenCV Mat
        yuvMat.put(0, 0, data)
        // Convert YUV to Grayscale
        Imgproc.cvtColor(yuvMat, grayMat, Imgproc.COLOR_YUV2GRAY_NV21)
        // Apply a blur to reduce noise
        Imgproc.GaussianBlur(grayMat, blurredMat, Size(21.0, 21.0), 0.0)

        // Apply the background subtractor to get the foreground mask
        backgroundSubtractor.apply(blurredMat, fgMask, 0.01)

        // Define the tripwire region of interest (ROI)
        val startX = (width * (tripwirePosition - tripwireWidth / 2)).toInt().coerceIn(0, width - 1)
        val endX = (width * (tripwirePosition + tripwireWidth / 2)).toInt().coerceIn(0, width - 1)
        if (startX >= endX) return false

        val tripwireROI = fgMask.submat(0, height, startX, endX)

        // Count the number of non-zero (white) pixels in the tripwire ROI
        val motionPixelCount = Core.countNonZero(tripwireROI)

        // Calculate the total number of pixels in the tripwire
        val totalPixelsInTripwire = tripwireROI.rows() * tripwireROI.cols()
        if (totalPixelsInTripwire == 0) return false

        // Calculate the percentage of motion pixels
        val motionPercentage = (motionPixelCount.toDouble() / totalPixelsInTripwire) * 100

        return motionPercentage > motionThreshold
    }

    private fun initializeMats(width: Int, height: Int) {
        frameWidth = width
        frameHeight = height
        // The camera provides data in YUV format (NV21), which is 1.5 times the height of the frame
        yuvMat = Mat(height + height / 2, width, org.opencv.core.CvType.CV_8UC1)
        grayMat = Mat()
        blurredMat = Mat()
        fgMask = Mat()
    }

    fun reset() {
        // Re-create the background subtractor to clear its history
        backgroundSubtractor = Video.createBackgroundSubtractorMOG2()
    }

    fun updateMotionThreshold(newThreshold: Float) {
        // The slider gives 0-20, let's map it to a reasonable percentage for detection
        motionThreshold = newThreshold.toDouble().coerceIn(0.0, 100.0)
    }

    fun updateTripwire(position: Float, width: Float) {
        this.tripwirePosition = position.coerceIn(0f, 1f)
        this.tripwireWidth = width.coerceIn(0f, 1f)
    }
    
    // The sensitivity slider is no longer directly used as MOG2 handles this adaptively.
    // We keep the method for compatibility.
    fun updateSensitivity(newSensitivity: Int) {
       // This can be used to adjust MOG2 parameters in the future if needed
    }
}```

### Step 4: Update `MainActivity` to Use the New `OpenCvMotionDetector`

Finally, modify `MainActivity.kt` one last time to use your new `OpenCvMotionDetector` class instead of the old one. This is a simple one-line change.

Find this line in `MainActivity.kt`:
```kotlin
private lateinit var motionDetector: MotionDetector
```
And replace it with:
```kotlin
private lateinit var motionDetector: OpenCvMotionDetector
```

Then, find the `motionDetector` initialization inside `onCreate`:
```kotlin
// Initialize motion detector
motionDetector = MotionDetector(
    sensitivity = 30,
    motionThreshold = 0.05
)
```
And replace it with the initialization for the new OpenCV detector:
```kotlin
// Initialize motion detector
motionDetector = OpenCvMotionDetector(
    motionThreshold = 5.0 // Start with a 5% motion threshold
)
```

Now, your application is using the much more advanced OpenCV library for motion detection. The `sensitivity` slider is no longer needed as the MOG2 algorithm handles this adaptively, but the `threshold` slider will now control what percentage of the tripwire needs to show motion before an event is triggered. This should result in a far more accurate and reliable motion detector.