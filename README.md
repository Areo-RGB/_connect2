# Motion Detector - Android App

An Android native application built with Kotlin that uses the camera to detect motion and automatically starts a timer when motion is detected.

## Features

- **Real-time Motion Detection**: Uses simple frame difference algorithm to detect movement
- **Start/Stop Control**: Manual button to start and stop motion detection
- **Automatic Timer**: Starts counting automatically when motion is detected
- **Camera Preview**: Live camera feed display
- **Runtime Permissions**: Handles camera permissions properly
- **Efficient Processing**: Uses YUV image format and pixel sampling for optimal performance

## Technical Details

### Motion Detection Algorithm
The app uses a simple but effective frame difference algorithm:
1. Converts camera frames to grayscale (YUV format)
2. Compares current frame with previous frame pixel by pixel
3. Counts pixels with significant difference (threshold: 30)
4. Triggers motion when >5% of sampled pixels change

### Components

- **MainActivity.kt**: Main activity handling camera setup, permissions, and UI updates
- **MotionDetector.kt**: Core motion detection logic using frame difference
- **TimerManager.kt**: Timer functionality with formatted output (MM:SS)
- **activity_main.xml**: UI layout with camera preview and status display

### Requirements

- Android SDK 24+ (Android 7.0 Nougat)
- Camera hardware
- Camera permission

## Building the App

### Quick Build & Install (Recommended)

Use the provided scripts to build and install on all connected devices automatically:

**Linux/Mac:**
```bash
./build-and-install.sh
```

**Windows:**
```bash
build-and-install.bat
```

The script will:
- Clean and build the APK
- Detect all connected Android devices/emulators
- Uninstall previous version (if exists)
- Install the new APK on all devices
- Launch the app automatically

**Requirements:**
- Android SDK with `adb` in PATH
- At least one device connected or emulator running
- USB debugging enabled on physical devices

### Manual Build

Alternatively, build manually:

1. Open the project in Android Studio
2. Sync Gradle files
3. Build and run on an Android device or emulator

```bash
./gradlew build
./gradlew installDebug
```

Or build without installing:
```bash
./gradlew assembleDebug
# APK will be at: app/build/outputs/apk/debug/app-debug.apk
```

## Permissions

The app requires the following permission:
- `android.permission.CAMERA` - For accessing device camera

## How It Works

1. App launches and requests camera permission
2. Camera preview starts showing live feed
3. Tap **"Start Detection"** button to begin motion detection
4. Motion detector analyzes frames when active
5. When motion is detected, timer starts automatically
6. Timer continues running even after motion stops
7. Tap **"Stop Detection"** button to stop detection and reset timer
8. Status updates show current state (stopped/waiting/detected/running)

## Configuration

You can adjust motion sensitivity in `MainActivity.kt`:

```kotlin
motionDetector = MotionDetector(
    sensitivity = 30,        // Pixel difference threshold (0-255)
    motionThreshold = 0.05   // Percentage of pixels that need to change (5%)
)
```

## License

Open source - feel free to use and modify.