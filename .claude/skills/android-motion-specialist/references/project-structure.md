# Project Structure Reference

## Directory Layout

```
_connect/
├── app/
│   ├── build.gradle.kts              # App-level Gradle config
│   └── src/
│       └── main/
│           ├── AndroidManifest.xml   # App manifest
│           ├── java/com/motiondetector/
│           │   ├── MainActivity.kt              # Main camera screen
│           │   ├── LobbyActivity.kt             # Lobby/pairing screen
│           │   │
│           │   ├── Camera2Manager.kt            # Camera2 orchestrator
│           │   ├── CaptureSessionManager.kt     # Session management
│           │   ├── CameraPreview.kt             # TextureView preview
│           │   ├── CameraCharacteristicsHelper.kt
│           │   │
│           │   ├── MotionDetector.kt            # Frame diff algorithm
│           │   ├── TimerManager.kt              # Timing logic
│           │   │
│           │   ├── lobby/
│           │   │   ├── LobbyRepository.kt       # Supabase data layer
│           │   │   ├── LobbyModels.kt           # Data models
│           │   │   ├── ParticipantRoleAdapter.kt # RecyclerView adapter
│           │   │   ├── SupabaseClientProvider.kt # Supabase singleton
│           │   │   └── DeviceIdProvider.kt      # UUID generation
│           │   │
│           │   └── network/
│           │       ├── LanSocketServer.kt       # TCP server (host)
│           │       ├── LanSocketClient.kt       # TCP client
│           │       ├── LanMessageCodec.kt       # JSON serialization
│           │       └── LanInfoProvider.kt       # WiFi info
│           │
│           └── res/
│               ├── layout/
│               │   ├── activity_main.xml        # Camera UI
│               │   ├── activity_lobby.xml       # Lobby UI
│               │   └── item_participant_role.xml # Role list item
│               └── values/
│                   ├── colors.xml
│                   ├── strings.xml
│                   └── themes.xml
│
├── build.gradle.kts                  # Project-level Gradle
├── local.properties                  # Supabase credentials (gitignored)
├── gradle.properties
└── settings.gradle.kts
```

## Key Files

### MainActivity.kt
**Purpose**: Camera screen with motion detection
**Key Components**:
- Camera2Manager integration
- Motion detection pipeline
- Timer management
- Tripwire controls
- Resolution/FPS settings

**Main Methods**:
```kotlin
- onCreate()              // Initialize components
- setupCamera2Callbacks() // Wire camera events
- processFrame()          // Handle image data
- updateMotionStatus()    // UI updates
```

### LobbyActivity.kt
**Purpose**: Device pairing and role assignment
**Key Components**:
- Session code generation/joining
- Participant list with roles
- LAN handshake initiation
- Sync mode toggle (LAN/Supabase)

**Main Methods**:
```kotlin
- createLobby()     // Host: create session
- joinLobby()       // Client: join session
- startLanServer()  // Host: start TCP server
- connectToHost()   // Client: connect to host
```

### MotionDetector.kt
**Purpose**: Core motion detection algorithm
**Algorithm**: Frame difference with tripwire
**Parameters**: sensitivity, motionThreshold, tripwire

**Key Methods**:
```kotlin
- detectMotionFromByteArray() // Main detection
- compareFrames()             // Pixel comparison
- updateTripwire()            // Configure region
```

### Camera2Manager.kt
**Purpose**: Camera2 API wrapper
**Responsibilities**: Device management, session creation

**Key Methods**:
```kotlin
- openCamera()        // Initialize camera
- createCaptureSession() // Start preview/capture
- closeCamera()       // Cleanup
```

### LobbyRepository.kt
**Purpose**: Supabase data access
**Tables**: `lobbies`, `participants`, `timing_events`

**Key Methods**:
```kotlin
- createLobby()       // Insert lobby row
- joinLobby()         // Insert participant
- updateRole()        // Assign START/SPLIT/FINISH
- publishTimingEvent() // Record timestamp
```

### LanSocketServer.kt
**Purpose**: Host TCP server
**Port**: 9898
**Protocol**: JSON over TCP

**Flow**:
1. Start server
2. Accept client connections
3. Receive timing events
4. Broadcast to all clients

### LanSocketClient.kt
**Purpose**: Client TCP connection
**Flow**:
1. Connect to host IP:port
2. Send timing events
3. Receive broadcasts

## Data Flow

### Camera → Motion Detection
```
Camera2 (YUV_420_888)
    ↓
ImageReader.onImageAvailable()
    ↓
Extract Y plane (grayscale ByteArray)
    ↓
MotionDetector.detectMotionFromByteArray()
    ↓
Compare with previous frame
    ↓
Motion detected? → Start timer
```

### Lobby → LAN Handshake
```
Host creates lobby → Supabase
    ↓
Host starts LAN server (port 9898)
    ↓
Host broadcasts LAN offer via Realtime
    ↓
Client subscribes to channel
    ↓
Client receives IP:port
    ↓
Client connects socket
    ↓
Both use LAN for timing
```

### Timing Event Flow
```
Device detects motion at tripwire
    ↓
Check assigned role (START/SPLIT/FINISH)
    ↓
Create TimingEvent with timestamp
    ↓
If LAN mode:
    Send via LanSocket
Else:
    Broadcast via Supabase Realtime
    ↓
All devices receive event
    ↓
Update UI / Calculate splits
```

## Configuration Files

### local.properties
```properties
# Supabase credentials (REQUIRED)
supabase.url=https://xxxxx.supabase.co
supabase.anon.key=your-anon-key

# SDK paths (auto-generated)
sdk.dir=/path/to/Android/sdk
```

### build.gradle.kts (app)
```kotlin
// Inject Supabase credentials into BuildConfig
buildConfigField("String", "SUPABASE_URL", ...)
buildConfigField("String", "SUPABASE_ANON_KEY", ...)
```

### AndroidManifest.xml
**Permissions**:
- `CAMERA`: Required
- `INTERNET`: For Supabase
- `ACCESS_NETWORK_STATE`: Network detection
- `ACCESS_WIFI_STATE`: WiFi info
- `ACCESS_FINE_LOCATION`: WiFi SSID (Android 9+)

**Activities**:
- `LobbyActivity`: LAUNCHER (entry point)
- `MainActivity`: Standard camera screen

## Build Variants

### Debug
- Debuggable
- Logging enabled
- No minification
- Fast builds

### Release
- ProGuard/R8
- Minified
- Optimized
- Signed APK

## Dependencies

### Core Android
- `androidx.appcompat`
- `androidx.constraintlayout`
- `androidx.core:core-ktx`
- `com.google.android.material`

### Supabase
- `io.github.jan-tennert.supabase:postgrest-kt`
- `io.github.jan-tennert.supabase:realtime-kt`
- `io.ktor:ktor-client-*`

### Utilities
- Kotlin stdlib
- Coroutines
