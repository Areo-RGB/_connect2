# Common Android Kotlin Crash Patterns

## NoClassDefFoundError / ClassNotFoundException

### Symptoms
```
java.lang.NoClassDefFoundError: Failed resolution of: Lio/ktor/client/plugins/HttpTimeout;
Caused by: java.lang.ClassNotFoundException: Didn't find class "..." on path: DexPathList
```

### Root Causes
1. **Missing dependency** - Library not included in build.gradle.kts
2. **Version mismatch** - Incompatible versions between libraries (e.g., Ktor client vs plugins)
3. **ProGuard/R8 issue** - Class stripped during minification
4. **Multidex issue** - Method count exceeds 65K limit

### Debugging Steps
1. Check `build.gradle.kts` dependencies - ensure all required modules are included
2. Verify version alignment - all related libraries should use the same version
3. Check ProGuard rules if `isMinifyEnabled = true`
4. Run `./gradlew app:dependencies` to see dependency tree
5. Look for BOM (Bill of Materials) usage for version management

### Common Fixes
```kotlin
// For Ktor - ensure all modules use same version
val ktorVersion = "3.0.1"
implementation("io.ktor:ktor-client-core:$ktorVersion")
implementation("io.ktor:ktor-client-okhttp:$ktorVersion")
// MISSING: Add this if HttpTimeout is used
implementation("io.ktor:ktor-client-plugins:$ktorVersion")

// For Supabase BOM usage
implementation(platform("io.github.jan-tennert.supabase:bom:$supabaseBomVersion"))
implementation("io.github.jan-tennert.supabase:postgrest-kt")
implementation("io.github.jan-tennert.supabase:realtime-kt")
```

## NullPointerException (NPE)

### Symptoms
```
java.lang.NullPointerException: Attempt to invoke virtual method '...' on a null object reference
kotlin.NullPointerException: null cannot be cast to non-null type
```

### Root Causes
1. **Late-init not initialized** - `lateinit var` accessed before initialization
2. **Nullable type misuse** - Force unwrap (`!!`) on null value
3. **Lifecycle issues** - Accessing views before `onCreate()` or after `onDestroy()`
4. **Async race condition** - Value not set yet when accessed

### Debugging Steps
1. Check the stack trace line number - exact location of NPE
2. Verify initialization order - especially `lateinit` properties
3. Check lifecycle - are you accessing views at the right time?
4. Add null checks or use safe calls (`?.`)
5. Use `::isInitialized` for lateinit properties

### Common Fixes
```kotlin
// Before: Crash if not initialized
private lateinit var binding: ActivityMainBinding
// Usage
binding.textView.text = "..." // NPE if onCreate() not called yet

// Fix 1: Check initialization
if (::binding.isInitialized) {
    binding.textView.text = "..."
}

// Fix 2: Use nullable type with safe call
private var binding: ActivityMainBinding? = null
binding?.textView?.text = "..."

// Fix 3: ViewBinding with lazy initialization
private val binding by lazy { ActivityMainBinding.inflate(layoutInflater) }
```

## CameraAccessException

### Symptoms
```
android.hardware.camera2.CameraAccessException: CAMERA_ERROR (3)
android.hardware.camera2.CameraAccessException: CAMERA_IN_USE (4)
```

### Root Causes
1. **Permission not granted** - CAMERA permission not requested/granted
2. **Camera already in use** - Previous session not closed
3. **Device limitation** - Camera hardware busy
4. **Improper cleanup** - Camera resources not released

### Debugging Steps
1. Check permission status - `ContextCompat.checkSelfPermission()`
2. Verify camera state - ensure previous sessions are closed
3. Check for multiple camera instances
4. Review lifecycle handling - camera should be released in `onPause()`
5. Add proper error callbacks to camera state

### Common Fixes
```kotlin
// Proper camera lifecycle management
override fun onPause() {
    super.onPause()
    cameraManager.releaseCamera() // Release camera resources
}

override fun onResume() {
    super.onResume()
    if (hasPermission()) {
        cameraManager.openCamera()
    }
}

// Proper session cleanup
captureSession?.close()
captureSession = null
cameraDevice?.close()
cameraDevice = null
```

## Coroutine CancellationException

### Symptoms
```
kotlinx.coroutines.JobCancellationException: Job was cancelled
```

### Root Causes
1. **Lifecycle scope cancelled** - CoroutineScope tied to destroyed lifecycle
2. **Parent job cancelled** - Cancellation propagated from parent
3. **Timeout exceeded** - `withTimeout()` expired
4. **Manual cancellation** - Job explicitly cancelled

### Debugging Steps
1. Check which scope is being used - `lifecycleScope`, `viewModelScope`, or custom
2. Verify lifecycle state - is the Activity/Fragment being destroyed?
3. Check for `withTimeout()` usage
4. Add proper exception handling for cancellation
5. Review job hierarchy - parent-child relationships

### Common Fixes
```kotlin
// Use lifecycle-aware scopes
lifecycleScope.launch {
    // This will auto-cancel when lifecycle is destroyed
    val data = fetchData()
}

// Handle cancellation gracefully
lifecycleScope.launch {
    try {
        val result = withTimeout(5000) {
            heavyOperation()
        }
    } catch (e: CancellationException) {
        // Expected cancellation - don't log as error
        throw e // Re-throw to maintain cancellation
    } catch (e: Exception) {
        // Actual error
        Log.e(TAG, "Error", e)
    }
}

// Use SupervisorJob for independent failures
val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
```

## Socket Exceptions

### Symptoms
```
java.net.SocketException: Connection reset
java.net.ConnectException: Connection refused
java.io.IOException: Broken pipe
```

### Root Causes
1. **Network permission missing** - INTERNET permission not declared
2. **Server not running** - Connection target unavailable
3. **Firewall/network issue** - Port blocked
4. **Improper socket cleanup** - Socket not closed properly
5. **Thread issue** - Network operation on main thread (older Android)

### Debugging Steps
1. Check AndroidManifest.xml for permissions
2. Verify server is running and reachable
3. Test with simple ping/curl to the same endpoint
4. Check if network operations are on background thread
5. Add proper error handling and retry logic

### Common Fixes
```kotlin
// Ensure background thread for network operations
scope.launch(Dispatchers.IO) {
    try {
        val socket = ServerSocket(port)
        // ... socket operations
    } catch (e: IOException) {
        withContext(Dispatchers.Main) {
            // Handle error on main thread
            Toast.makeText(context, "Connection error", Toast.LENGTH_SHORT).show()
        }
    }
}

// Proper socket cleanup
private fun cleanup() {
    try {
        socket?.close()
    } catch (e: IOException) {
        Log.e(TAG, "Error closing socket", e)
    } finally {
        socket = null
    }
}
```

## Resources$NotFoundException

### Symptoms
```
android.content.res.Resources$NotFoundException: Resource ID #0x7f...
```

### Root Causes
1. **Resource not found** - Drawable/string/layout doesn't exist
2. **Build issue** - R class not generated properly
3. **Wrong context** - Using wrong context for resource access
4. **Theme attribute missing** - Accessing theme attribute that doesn't exist

### Debugging Steps
1. Clean and rebuild project - `./gradlew clean build`
2. Check if resource file exists in correct directory
3. Verify resource ID in R class
4. Check if using correct context
5. Review theme definitions

### Common Fixes
```kotlin
// Use safe resource access
val resId = resources.getIdentifier("my_drawable", "drawable", packageName)
if (resId != 0) {
    val drawable = ContextCompat.getDrawable(context, resId)
}

// Clean and rebuild
./gradlew clean
./gradlew assembleDebug
```
