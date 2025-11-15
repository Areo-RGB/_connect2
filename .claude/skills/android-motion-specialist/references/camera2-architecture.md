# Camera2 Architecture Reference

## Project Camera2 Components

### Camera2Manager.kt
- **Purpose**: Main Camera2 API orchestrator
- **Key Responsibilities**:
  - Opens and closes camera devices
  - Creates and manages capture sessions
  - Handles camera state callbacks
  - Manages camera configuration changes
- **Common Issues**:
  - Camera state transitions
  - Resource cleanup
  - Permission handling

### CaptureSessionManager.kt
- **Purpose**: Manages Camera2 capture sessions
- **Key Responsibilities**:
  - Creates capture requests
  - Configures capture surfaces
  - Handles session state changes
- **Common Issues**:
  - Surface configuration
  - Session recreation

### CameraCharacteristicsHelper.kt
- **Purpose**: Queries camera capabilities
- **Key Responsibilities**:
  - Retrieves camera characteristics
  - Determines supported resolutions
  - Checks hardware capabilities
  - Identifies available cameras

### CameraPreview.kt
- **Purpose**: Custom TextureView for camera preview
- **Key Responsibilities**:
  - Displays camera feed
  - Manages Surface lifecycle
  - Handles view transformations

## Camera2 Workflow

1. **Initialization**:
   - Request CAMERA permission
   - Get CameraManager
   - Query camera characteristics
   - Select camera (front/back)

2. **Open Camera**:
   - Open camera device
   - Wait for onOpened callback
   - Create capture session

3. **Start Preview**:
   - Configure preview surface
   - Create preview request
   - Set repeating request

4. **Capture Images**:
   - Create image reader
   - Configure YUV format
   - Set up image available listener

5. **Close Camera**:
   - Stop repeating request
   - Close capture session
   - Close camera device
   - Release resources

## Common Camera2 Patterns

### Resolution Selection
```kotlin
// Query supported sizes
val characteristics = cameraManager.getCameraCharacteristics(cameraId)
val streamConfigMap = characteristics.get(
    CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP
)
val sizes = streamConfigMap?.getOutputSizes(ImageFormat.YUV_420_888)
```

### FPS Control
```kotlin
// Set FPS range
val fpsRange = Range(targetFps, targetFps)
captureRequestBuilder.set(
    CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE,
    fpsRange
)
```

### Image Processing
- Format: NV21 or YUV_420_888
- Y plane: Grayscale data
- UV planes: Color information
- For motion detection, only Y plane needed

## Threading Model
- **Main Thread**: UI updates
- **Camera Thread**: Camera operations (HandlerThread)
- **Image Processing**: Separate thread or coroutine
- **Handler**: Post callbacks to UI thread

## Debugging Tips
- Check logcat for Camera2 errors
- Monitor camera state transitions
- Verify surface configuration
- Check memory usage for ImageReader
- Ensure proper resource cleanup
