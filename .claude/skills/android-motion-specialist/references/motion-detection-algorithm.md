# Motion Detection Algorithm Reference

## MotionDetector.kt Architecture

### Core Algorithm: Frame Difference

**Principle**: Compare consecutive frames pixel-by-pixel to detect changes.

```kotlin
class MotionDetector(
    private var sensitivity: Int = 30,        // Pixel diff threshold (0-255)
    private var motionThreshold: Double = 0.05 // 5% pixels must change
)
```

### Processing Pipeline

1. **Frame Capture**
   - Camera2 provides NV21 or YUV_420_888 format
   - Extract Y plane (grayscale)
   - Size: width × height bytes

2. **Grayscale Conversion**
   ```kotlin
   // NV21 format: Y plane is first width*height bytes
   val ySize = width * height
   val grayscale = ByteArray(ySize)
   System.arraycopy(data, 0, grayscale, 0, ySize)
   ```

3. **Frame Comparison**
   ```kotlin
   for (y in 0 until height) {
       for (x in 0 until width) {
           val diff = abs(previous[i] - current[i])
           if (diff > sensitivity) {
               changedPixels++
           }
       }
   }
   ```

4. **Motion Detection**
   ```kotlin
   val changePercentage = changedPixels.toDouble() / totalPixels
   return changePercentage > motionThreshold
   ```

## Tripwire Feature

### Concept
Virtual line across frame that only detects motion within a specific region.

### Implementation
```kotlin
// Tripwire properties
private var tripwirePosition: Float = 0.5f  // Horizontal center (0-1)
private var tripwireWidth: Float = 0.1f     // Width as fraction (0-1)

// Calculate pixel coordinates
val startX = (frameWidth * (position - width/2)).toInt()
val endX = (frameWidth * (position + width/2)).toInt()

// Only compare pixels in tripwire region
for (y in 0 until frameHeight) {
    for (x in startX until endX) {
        // Process pixel at (x, y)
    }
}
```

### Benefits
- Reduce false positives from background movement
- Focus on specific area (e.g., finish line)
- Improved performance (fewer pixels to process)

## Performance Optimization

### 1. Pixel Sampling
Instead of every pixel, sample subset:
```kotlin
// Sample every 4th pixel (faster, less accurate)
for (y in 0 until height step 4) {
    for (x in 0 until width step 4) {
        // Process
    }
}
```

### 2. Resolution Control
- Lower resolution = faster processing
- Trade-off: accuracy vs speed
- Typical: 640×480 for real-time

### 3. FPS Limiting
```kotlin
val currentTime = System.currentTimeMillis()
if (currentTime - lastFrameTime < frameInterval) {
    return // Skip this frame
}
```

## Parameter Tuning

### Sensitivity (0-255)
- **Low (10-20)**: Detect subtle movements
- **Medium (30-50)**: Normal motion
- **High (60+)**: Only major changes
- **Effect**: Pixel difference threshold

### Motion Threshold (0.0-1.0)
- **Low (0.01-0.03)**: Very sensitive
- **Medium (0.05-0.10)**: Balanced
- **High (0.15+)**: Only significant motion
- **Effect**: % of pixels that must change

### Tripwire Position (0.0-1.0)
- **0.0**: Left edge
- **0.5**: Center
- **1.0**: Right edge

### Tripwire Width (0.0-1.0)
- **0.05**: Thin line
- **0.1**: Normal
- **0.2+**: Wide zone

## Common Issues

### False Positives
- **Cause**: Lighting changes, camera shake
- **Solution**: Increase sensitivity threshold

### Missed Motion
- **Cause**: Too high thresholds
- **Solution**: Decrease sensitivity or motion threshold

### Performance
- **Cause**: High resolution, low FPS limit
- **Solution**: Reduce resolution, increase sampling

### Memory
- **Cause**: Large frame buffers
- **Solution**: Process immediately, don't accumulate frames
