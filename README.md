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

## Supabase-powered Lobby Handshake

The app now starts in `LobbyActivity`, which handles peer discovery for up to five phones before switching traffic to the local Wi-Fi router. Discovery relies on [supabase-kt Realtime](https://github.com/supabase-community/supabase-kt#realtime) and requires a Supabase project.

### 1. Configure credentials
Create `local.properties` entries (kept out of Git):

```
supabase.url=https://<project>.supabase.co
supabase.anon.key=<anon-key>
```

These values are injected into `BuildConfig` via Gradle and consumed by `SupabaseClientProvider`.

### 2. Host flow
1. Connect the designated host phone to the mobile router Wi-Fi (no internet required after discovery).
2. Launch the app → **Act as Host**.
3. Share the 4-digit code shown under “Session Code”.
4. The host broadcasts LAN details to each joining client through Supabase Realtime, then starts a TCP server on port `9898`.

### 3. Client flow
1. Connect to the same router.
2. Enter the 4-digit session ID → **Join Lobby**.
3. The client subscribes to the Supabase channel, receives the host’s LAN IP/port via `lan_offer`, and automatically opens a LAN socket to the host for subsequent communication.

### 4. Switching to LAN
Once the LAN socket succeeds, both sides log a “LAN connection established” message. Realtime stays available for fallbacks, but normal data exchange now rides the local network only unless you explicitly choose Supabase mode.

### Role Assignment & Timing Sync

The lobby now supports sprint-style timing with three dedicated roles:

- `START` – triggers the initial gate
- `SPLIT` – optional mid-course check
- `FINISH` – captures the final timestamp

**Host workflow**

1. After a device joins, it appears in the *Role assignments* list.
2. Use the role dropdown beside each device to assign `START`, `SPLIT`, or `FINISH`. Assignments stream to every client over Supabase Realtime and are persisted in the `participants.role` column.
3. Pick the sync transport via the **Sync mode** toggle:
   - **Local LAN** (default) keeps timing traffic on the router after discovery.
   - **Supabase Realtime** broadcasts start/split/finish messages through Supabase so you can operate without the LAN socket.
4. Tap **Trigger Start/Split/Finish** on the device that owns the relevant role to emit a timing event. Events are written to the `timing_events` table together with the chosen transport (`LAN` or `SUPABASE`).

**Client devices**

- See their assigned role and whether the LAN handshake is complete.
- Trigger buttons only enable when the device has the matching role, preventing accidental submissions.
- Switching to Supabase mode automatically disconnects the LAN socket and relies exclusively on Realtime broadcasts so all timestamps stay in sync.

Use the **Open Motion Detector** button to access the original camera screen once pairing and role assignment succeed.

## License

Open source - feel free to use and modify.