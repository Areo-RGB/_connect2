# Debugging Guide

## Debugging Tools & Techniques

### 1. Android Studio Debugger

#### Setting Breakpoints
- Click left gutter in code editor
- Conditional breakpoints: Right-click → Add Condition
- Log breakpoints: Don't suspend, just log

#### Common Breakpoint Locations
```kotlin
// Camera2Manager - camera open
override fun onOpened(camera: CameraDevice) {
    // Break here to verify camera opens
}

// MotionDetector - frame processing
fun detectMotionFromByteArray(...): Boolean {
    // Break here to inspect frames
}

// LanSocketClient - connection
fun connect() {
    // Break here for network issues
}
```

#### Inspecting Variables
- **Watches**: Add expressions to watch
- **Evaluate Expression**: Alt+F8 (Windows) / Cmd+F8 (Mac)
- **View ByteArray**: Use Memory View for image data

### 2. Logcat Analysis

#### Filtering Logcat
```
// Show only app logs
tag:MotionDetector OR tag:Camera2Manager

// Find crashes
level:error OR level:assert

// Network debugging
tag:LanSocket OR tag:Supabase
```

#### Key Log Tags
- `Camera2Manager`: Camera operations
- `MotionDetector`: Motion detection events
- `LanSocketServer`: Host networking
- `LanSocketClient`: Client networking
- `LobbyRepository`: Supabase interactions

#### Interpreting Common Errors

**CameraAccessException**
```
E/Camera2Manager: Failed to open camera:
  android.hardware.camera2.CameraAccessException:
  CAMERA_ERROR (3): openCamera:123
```
- **Cause**: Permission denied or camera in use
- **Solution**: Check CAMERA permission, close other apps

**IllegalStateException: Session closed**
```
E/CaptureSessionManager: Capture failed: Session has been closed
```
- **Cause**: Camera session was closed during capture
- **Solution**: Check session lifecycle, ensure camera open

**SocketTimeoutException**
```
E/LanSocketClient: Connection timeout:
  java.net.SocketTimeoutException: connect timed out
```
- **Cause**: Host unreachable or not listening
- **Solution**: Verify IP, check firewall, ensure server started

### 3. Performance Profiling

#### CPU Profiler
1. Open Android Studio Profiler
2. Select CPU timeline
3. Record during motion detection
4. Look for:
   - Frame processing time
   - UI thread blocking
   - Excessive allocations

#### Memory Profiler
1. Monitor heap allocations
2. Watch for memory leaks:
   - Camera not released
   - ImageReader not closed
   - Socket connections not closed

#### Network Profiler
1. Monitor socket connections
2. Check data sent/received
3. Identify latency spikes

### 4. Crash Analysis

#### Reading Stack Traces
```
FATAL EXCEPTION: main
Process: com.motiondetector, PID: 12345
java.lang.NullPointerException:
  at MotionDetector.detectMotion(MotionDetector.kt:38)
  at MainActivity$2.onImageAvailable(MainActivity.kt:156)
```

**Key Information**:
- Thread: `main` (UI thread crash)
- Exception: `NullPointerException`
- Location: Line 38 in MotionDetector.kt
- Call stack: Shows how we got there

#### Common Crash Patterns

**NPE in Motion Detection**
```kotlin
// Problem: previousFrame is null
val motionDetected = compareFrames(previousFrame!!, currentFrame)

// Solution: Check for null
if (previousFrame == null) {
    previousFrame = currentFrame
    return false
}
```

**IllegalStateException in Camera**
```kotlin
// Problem: Capturing when session closed
captureSession.capture(request, callback, handler)

// Solution: Track session state
if (captureSession != null && !sessionClosed) {
    captureSession.capture(request, callback, handler)
}
```

### 5. Testing Strategies

#### Unit Testing
```kotlin
@Test
fun motionDetector_detectsMotion() {
    val detector = MotionDetector(sensitivity = 30)

    // Create test frames
    val frame1 = ByteArray(100*100) { 50 }
    val frame2 = ByteArray(100*100) { 100 }

    detector.detectMotionFromByteArray(frame1, 100, 100)
    val motion = detector.detectMotionFromByteArray(frame2, 100, 100)

    assertTrue(motion)
}
```

#### Integration Testing
- Test camera → detector pipeline
- Test network handshake
- Test timing synchronization

#### Manual Testing Checklist
- [ ] Camera preview displays correctly
- [ ] Motion detection triggers
- [ ] Timer starts on motion
- [ ] Role assignment works
- [ ] LAN connection establishes
- [ ] Timing events sync
- [ ] App handles rotation
- [ ] Permissions work correctly

### 6. Common Issues & Solutions

#### Issue: Camera Preview Black Screen
**Symptoms**: TextureView is black
**Debug**:
```kotlin
Log.d("Preview", "Surface available: ${textureView.isAvailable}")
Log.d("Preview", "Size: ${textureView.width}x${textureView.height}")
```
**Solutions**:
- Check camera permission granted
- Verify surface is available before opening camera
- Check preview size matches supported sizes

#### Issue: Motion Not Detected
**Symptoms**: No motion events despite movement
**Debug**:
```kotlin
Log.d("Motion", "Changed pixels: $changedPixels / $totalPixels")
Log.d("Motion", "Change %: $changePercentage, Threshold: $motionThreshold")
```
**Solutions**:
- Lower motion threshold
- Decrease sensitivity value
- Check tripwire position/width
- Verify frame data is valid

#### Issue: High CPU Usage
**Symptoms**: Device heats up, battery drains
**Debug**: Use CPU Profiler
**Solutions**:
- Reduce camera resolution
- Increase FPS limit interval
- Use pixel sampling
- Process on background thread

#### Issue: LAN Connection Fails
**Symptoms**: "LAN connection failed" message
**Debug**:
```kotlin
Log.d("LAN", "Host IP: $hostIp, Port: $port")
Log.d("LAN", "WiFi SSID: ${wifiManager.connectionInfo.ssid}")
```
**Solutions**:
- Verify both devices on same WiFi
- Check host started server before client connects
- Try pinging host IP from client device
- Disable firewall temporarily

### 7. Useful ADB Commands

```bash
# View realtime logs
adb logcat -v time | grep "MotionDetector\|Camera2"

# Clear logs
adb logcat -c

# Install APK
adb install -r app-debug.apk

# Force stop app
adb shell am force-stop com.motiondetector

# Check WiFi info
adb shell dumpsys wifi

# Simulate motion (for testing)
# Use adb to trigger events or inject test frames
```

### 8. Debugging Configuration

#### Build.gradle Debug Settings
```kotlin
android {
    buildTypes {
        debug {
            debuggable true
            minifyEnabled false
            // Enable logging
            buildConfigField "boolean", "DEBUG_LOGGING", "true"
        }
    }
}
```

#### Conditional Logging
```kotlin
object DebugLog {
    fun d(tag: String, message: String) {
        if (BuildConfig.DEBUG_LOGGING) {
            Log.d(tag, message)
        }
    }
}
```
