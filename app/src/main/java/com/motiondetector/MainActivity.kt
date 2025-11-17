package com.motiondetector

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.util.Size
import com.motiondetector.lobby.DeviceRole
import com.motiondetector.lobby.LobbySessionManager
import com.motiondetector.lobby.TimingEventPayload
import com.motiondetector.lobby.TimingEventType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader

class MainActivity : AppCompatActivity() {

    // UI Views
    private lateinit var previewView: CameraPreview
    private lateinit var motionStatus: TextView
    private lateinit var timerText: TextView
    private lateinit var sensitivityValueText: TextView
    private lateinit var fpsValueText: TextView
    private lateinit var fpsOverlayText: TextView
    private lateinit var cpuOverlayText: TextView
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
    private lateinit var settingsHeader: View
    private lateinit var settingsContent: LinearLayout
    private lateinit var settingsToggleIcon: ImageView
    private lateinit var historySection: LinearLayout
    private lateinit var historyListContainer: LinearLayout
    private lateinit var historyEmptyText: TextView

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

    @Volatile private var isDetectionActive = false
    private var timerStarted = false
    private var firstMotionDetected = false
    private var selectedCameraLensFacing = CameraCharacteristics.LENS_FACING_BACK
    private var maxHardwareFps = 30
    private var currentResolution = ""
    private var availableResolutions: List<Size> = emptyList()
    private var selectedResolutionIndex = 0

    // Single Device Mode
    private var isSingleDeviceMode = false
    private var lapCount = 0
    private val lapTimes = mutableListOf<Long>()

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
    private var isSettingsExpanded = false
    private val historyEntries = mutableListOf<HistoryEntry>()
    private val historyTimeFormatter = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())
    private var currentSessionStartTime: Long? = null

    // CPU usage
    private var cpuUsageUpdaterJob: kotlinx.coroutines.Job? = null
    private var lastCpuTime: Long = 0
    private var lastIdleTime: Long = 0

    // Tripwire state
    private var tripwirePosition: Float = 0.5f // 50%
    private var tripwireWidth: Float = 0.03f // 3%

    companion object {
        private const val REQUEST_CODE_PERMISSIONS = 10
        private val REQUIRED_PERMISSIONS = arrayOf(Manifest.permission.CAMERA)

        init {
            if (OpenCVLoader.initDebug()) {
                Log.d("OpenCV", "OpenCV library found inside package. Using it!")
            } else {
                Log.e("OpenCV", "Internal OpenCV library not found.")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Check if launched in single device mode
        isSingleDeviceMode = intent.getBooleanExtra("SINGLE_DEVICE_MODE", false)

        // Initialize views
        initializeViews()
        setupSettingsCard()
        renderHistoryEntries()

        // Hide lobby button in single device mode
        if (isSingleDeviceMode) {
            openLobbyButton.visibility = View.GONE
        }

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
            // setupResolutionSelector() is called inside setupCameraSelector()
            setupCameraSelector()
            startCpuUsageUpdater()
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

    private suspend fun readCpuUsage(): Float? = withContext(Dispatchers.IO) {
        try {
            val content = java.io.File("/proc/stat").readText()
            val lines = content.lines()
            val cpuLine = lines.firstOrNull { it.startsWith("cpu ") } ?: return@withContext null
            val stats = cpuLine.split("\\s+".toRegex())
            
            android.util.Log.d("CpuUsage", "Stats: ${stats.joinToString()}")

            if (stats.size < 8) {
                android.util.Log.e("CpuUsage", "Unexpected /proc/stat format")
                return@withContext null
            }

            val user = stats[1].toLong()
            val nice = stats[2].toLong()
            val system = stats[3].toLong()
            val idle = stats[4].toLong()
            val iowait = stats[5].toLong()
            val irq = stats[6].toLong()
            val softirq = stats[7].toLong()

            val cpuTime = user + nice + system + idle + iowait + irq + softirq
            val currentIdleTime = idle

            val deltaCpuTime = cpuTime - lastCpuTime
            val deltaIdleTime = currentIdleTime - lastIdleTime

            lastCpuTime = cpuTime
            lastIdleTime = currentIdleTime

            if (deltaCpuTime > 0) {
                100.0f * (deltaCpuTime - deltaIdleTime) / deltaCpuTime
            } else {
                null
            }
        } catch (e: Exception) {
            android.util.Log.e("CpuUsage", "Error reading CPU usage", e)
            null
        }
    }

    private fun startCpuUsageUpdater() {
        cpuUsageUpdaterJob?.cancel()
        cpuUsageUpdaterJob = CoroutineScope(Dispatchers.Main).launch {
            while (true) {
                val cpuUsage = readCpuUsage()
                cpuUsage?.let {
                    cpuOverlayText.text = "CPU: ${"%.1f".format(it)}%"
                }
                kotlinx.coroutines.delay(3000)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        LobbySessionManager.timingEventListener = timingEventListener
        LobbySessionManager.detectionStateListener = detectionStateListener
        renderHistoryEntries()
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

            override fun onFpsStats(cameraFps: Int, processedFps: Int, droppedFrames: Int) {
                // Not used in this implementation, FPS is calculated differently
            }
        })
    }

    private fun initializeViews() {
        previewView = findViewById(R.id.previewView)
        motionStatus = findViewById(R.id.motionStatus)
        timerText = findViewById(R.id.timerText)
        sensitivityValueText = findViewById(R.id.sensitivityValueText)
        fpsValueText = findViewById(R.id.fpsValueText)
        fpsOverlayText = findViewById(R.id.fpsOverlayText)
        cpuOverlayText = findViewById(R.id.cpuOverlayText)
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
        settingsHeader = findViewById(R.id.settingsHeader)
        settingsContent = findViewById(R.id.settingsContent)
        settingsToggleIcon = findViewById(R.id.settingsToggleIcon)
        historySection = findViewById(R.id.resultsHistorySection)
        historyListContainer = findViewById(R.id.resultsHistoryList)
        historyEmptyText = findViewById(R.id.resultsHistoryEmpty)

        // Tripwire views
        tripwireView = findViewById(R.id.tripwireView)
        tripwirePositionSlider = findViewById(R.id.tripwirePositionSlider)
        tripwireWidthSlider = findViewById(R.id.tripwireWidthSlider)
        tripwirePositionValueText = findViewById(R.id.tripwirePositionValueText)
        tripwireWidthValueText = findViewById(R.id.tripwireWidthValueText)
    }

    private fun setupSettingsCard() {
        settingsContent.visibility = View.GONE
        settingsHeader.setOnClickListener {
            toggleSettingsCard()
        }
    }

    private fun toggleSettingsCard() {
        isSettingsExpanded = !isSettingsExpanded
        settingsContent.visibility = if (isSettingsExpanded) View.VISIBLE else View.GONE
        val rotation = if (isSettingsExpanded) 180f else 0f
        settingsToggleIcon.animate().rotation(rotation).setDuration(150).start()
    }

    private fun renderHistoryEntries() {
        val isHost = isHostDevice()
        // Show history in single device mode or if user is host
        historySection.visibility = if (isHost || isSingleDeviceMode) View.VISIBLE else View.GONE
        if (!isHost && !isSingleDeviceMode) return
        historyEmptyText.visibility = if (historyEntries.isEmpty()) View.VISIBLE else View.GONE
        historyListContainer.visibility = if (historyEntries.isEmpty()) View.GONE else View.VISIBLE
        historyListContainer.removeAllViews()
        historyEntries.forEach { entry ->
            val itemView = layoutInflater.inflate(R.layout.item_timing_history, historyListContainer, false)
            val title = itemView.findViewById<TextView>(R.id.historyEventTitle)
            val subtitle = itemView.findViewById<TextView>(R.id.historyEventSubtitle)
            title.text = formatHistoryTitle(entry)
            subtitle.text = formatHistoryDetail(entry)
            historyListContainer.addView(itemView)
        }
    }

    private fun recordHistoryEntry(event: TimingEventPayload) {
        val controller = LobbySessionManager.timingController ?: return
        if (!controller.isHost()) return
        
        when (event.eventType) {
            TimingEventType.START -> {
                // Start event doesn't need history entry, just reset for next run
                currentSessionStartTime = System.currentTimeMillis()
            }
            TimingEventType.FINISH, TimingEventType.SPLIT -> {
                // Use the actual elapsed time from TimerManager to match what user sees on screen
                val elapsedMillis = timerManager.getElapsedTime()
                
                android.util.Log.d("MainActivity", "Creating history entry - event speed: ${event.speedMetersPerSecond}, distance: ${event.distanceMeters}, elapsed: ${elapsedMillis}ms")
                val entry = HistoryEntry(
                    timestamp = System.currentTimeMillis(),
                    elapsedMillis = elapsedMillis,
                    deviceId = event.deviceId,
                    eventType = event.eventType,
                    distanceMeters = event.distanceMeters,
                    speedMetersPerSecond = event.speedMetersPerSecond
                )
                android.util.Log.d("MainActivity", "History entry created - speed: ${entry.speedMetersPerSecond}")
                historyEntries.add(0, entry)
                if (historyEntries.size > 20) {
                    historyEntries.removeAt(historyEntries.lastIndex)
                }
                if (event.eventType == TimingEventType.FINISH) {
                    currentSessionStartTime = null // Reset for next session
                }
                runOnUiThread { renderHistoryEntries() }
            }
        }
    }

    private fun formatHistoryTitle(entry: HistoryEntry): String {
        val elapsedSeconds = entry.elapsedMillis / 1000f
        val timeStr = String.format(Locale.getDefault(), "%.3f s", elapsedSeconds)

        // Add speed if available
        android.util.Log.d("MainActivity", "Formatting history - speed: ${entry.speedMetersPerSecond}")
        val speedStr = entry.speedMetersPerSecond?.let { speed ->
            String.format(Locale.getDefault(), " • %.2f m/s", speed)
        } ?: ""

        val result = timeStr + speedStr
        android.util.Log.d("MainActivity", "Formatted history title: '$result'")
        return result
    }

    private fun formatHistoryDetail(entry: HistoryEntry): String {
        val timestamp = historyTimeFormatter.format(Date(entry.timestamp))
        val deviceTail = entry.deviceId.takeLast(4)
        val eventTypeStr = when (entry.eventType) {
            TimingEventType.SPLIT -> "Split"
            TimingEventType.FINISH -> "Finish"
            else -> ""
        }
        val distanceStr = entry.distanceMeters?.let { " • ${it}m" } ?: ""
        return "$timestamp • $eventTypeStr • Device $deviceTail$distanceStr"
    }

    private fun isHostDevice(): Boolean = LobbySessionManager.timingController?.isHost() == true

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
        
        // Start camera with default selection (this will trigger onItemSelected)
        // But also explicitly start it to ensure it opens even if listener doesn't fire
        if (availableCameras.isNotEmpty()) {
            selectedCameraLensFacing = availableCameras[defaultIndex]
            setupResolutionSelector()
            startCamera()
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

        // Set default selection to resolution with width closest to 640 (480p), or highest available if none found
        val targetWidth = 640
        selectedResolutionIndex = if (filteredResolutions.isNotEmpty()) {
            // Find resolution with width closest to 640
            val closestResolution = filteredResolutions.minByOrNull {
                kotlin.math.abs(it.width - targetWidth)
            } ?: filteredResolutions[0]
            filteredResolutions.indexOf(closestResolution)
        } else 0
        resolutionSelectorSpinner.setSelection(selectedResolutionIndex)

        // Set default resolution in camera manager
        if (filteredResolutions.isNotEmpty()) {
            val defaultResolution = filteredResolutions[selectedResolutionIndex]
            camera2Manager.setTargetResolution(defaultResolution)
            android.util.Log.d("MainActivity", "Setting default resolution to: ${defaultResolution.width}x${defaultResolution.height} (closest to 480p)")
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
        if (fpsSlider.progress > maxHardwareFps) {
            fpsSlider.progress = maxHardwareFps
        }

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
        if (isDetectionActive == active) return

        if (active) {
            // Reset all detection-related state synchronously before activating.
            // This prevents the background processing thread from using stale state.
            motionDetector.reset()
            timerManager.reset()
            timerStarted = false
            firstMotionDetected = false
            lastDetectionTimestamp = 0L
            startEventSent = false
            splitEventSent = false
            finishEventSent = false
            triggeredSplitMarkers.clear()

            isDetectionActive = true // Activate after state is clean

            runOnUiThread {
                startStopButton.text = "Stop Detection"
                motionStatus.text = "Waiting for first motion..."
                motionStatus.setTextColor(
                    ContextCompat.getColor(this, android.R.color.white)
                )
            }
        } else {
            isDetectionActive = false // Deactivate first

            runOnUiThread {
                startStopButton.text = "Start Detection"
                timerManager.stop()
                timerManager.reset()
                timerStarted = false
                firstMotionDetected = false
                motionStatus.text = "Detection stopped"
                motionStatus.setTextColor(
                    ContextCompat.getColor(this, android.R.color.darker_gray)
                )
            }
        }

        if (!triggeredByRemote) {
            LobbySessionManager.timingController?.let { controller ->
                if (controller.isHost()) {
                    LobbySessionManager.requestDetectionState(active)
                }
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
            if (isSingleDeviceMode) {
                // Single device laps mode
                if (motionDetected) {
                    if (!timerStarted) {
                        // First lap starts
                        timerManager.start()
                        timerStarted = true
                        lapCount = 0
                        lapTimes.clear()
                        motionStatus.text = "Lap tracking started!"
                        motionStatus.setTextColor(
                            ContextCompat.getColor(this, android.R.color.holo_green_light)
                        )
                    } else {
                        // New lap detected
                        val lapTime = timerManager.getElapsedTime()
                        lapCount++
                        lapTimes.add(lapTime)

                        // Add lap to history
                        val entry = HistoryEntry(
                            timestamp = System.currentTimeMillis(),
                            elapsedMillis = lapTime,
                            deviceId = "single-device",
                            eventType = TimingEventType.SPLIT,
                            distanceMeters = null,
                            speedMetersPerSecond = null
                        )
                        historyEntries.add(0, entry)
                        if (historyEntries.size > 20) {
                            historyEntries.removeAt(historyEntries.lastIndex)
                        }
                        renderHistoryEntries()

                        motionStatus.text = "Lap $lapCount: ${formatLapTime(lapTime)}"
                        motionStatus.setTextColor(
                            ContextCompat.getColor(this, android.R.color.holo_orange_light)
                        )

                        // Reset timer for next lap
                        timerManager.reset()
                        timerManager.start()
                    }
                } else {
                    if (timerStarted) {
                        motionStatus.text = if (lapCount == 0) {
                            "Running... waiting for lap"
                        } else {
                            "Lap $lapCount complete - waiting for next"
                        }
                        motionStatus.setTextColor(
                            ContextCompat.getColor(this, android.R.color.white)
                        )
                    } else {
                        motionStatus.text = "Waiting for first motion..."
                        motionStatus.setTextColor(
                            ContextCompat.getColor(this, android.R.color.white)
                        )
                    }
                }
            } else {
                // Original two-motion mode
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
    }

    private fun formatLapTime(millis: Long): String {
        val seconds = millis / 1000f
        return String.format(Locale.getDefault(), "%.3f s", seconds)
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
                // Record start time for history
                recordHistoryEntry(event)
            }
            TimingEventType.SPLIT -> {
                splitEventSent = true
                event.markerLabel?.let { triggeredSplitMarkers.add(it) }
                recordHistoryEntry(event)
            }
            TimingEventType.FINISH -> {
                if (timerStarted) {
                    timerManager.stop()
                    timerStarted = false
                }
                finishEventSent = true
                // Record finish time and create history entry
                recordHistoryEntry(event)
            }
        }
        LobbySessionManager.currentRole()?.let { updateDistributedStatus(it) }
    }

    private data class HistoryEntry(
        val timestamp: Long,
        val elapsedMillis: Long,
        val deviceId: String,
        val eventType: TimingEventType,
        val distanceMeters: Float? = null,
        val speedMetersPerSecond: Float? = null
    )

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
                // setupResolutionSelector() is called inside setupCameraSelector()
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
        cpuUsageUpdaterJob?.cancel()
        camera2Manager.cleanup()
        timerManager.cleanup()
    }
}
