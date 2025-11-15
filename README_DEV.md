# Development setup (Windows) — Android Kotlin

This repo already contains an Android app in Kotlin. These notes help set up a Windows development environment and run the app quickly.

## Required software

- Java JDK 11+ (Temurin or OpenJDK). Set `JAVA_HOME` to your JDK installation.
- Android SDK (via Android Studio or command-line tools). Common path on Windows: `%LOCALAPPDATA%\\Android\\Sdk`.
- Platform-tools (adb) installed (included with Android SDK).
- Git and a code editor (VS Code recommended).

## Environment variables (PowerShell)

Set these in your user environment or in PowerShell before building:

```powershell
setx JAVA_HOME "C:\\Program Files\\Adoptium\\jdk-17.0.*"
setx ANDROID_HOME "$env:LOCALAPPDATA\\Android\\Sdk"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\\Android\\Sdk"
```

After setting `setx`, open a new terminal to pick up changes.

## Build and install (Gradle wrapper + adb)

The repository contains `gradlew.bat`. From repository root run:

```powershell
# Build debug APK
.\\gradlew.bat assembleDebug

# Or run the app (will build and install if device/emulator available)
.\\gradlew.bat installDebug
```

Or use the provided VS Code task to build and install via ADB (see `.vscode/tasks.json`).

## Quick adb commands

```powershell
# List devices
adb devices

# Install built APK (example path)
adb install -r app\\build\\outputs\\apk\\debug\\app-debug.apk
```

## Kotlin and Android docs (fallback links)

- Android developer docs: https://developer.android.com
- Kotlin language docs: https://kotlinlang.org/docs/home.html

Note: I attempted to fetch docs via Context7 MCP but the provided API key was unauthorized. If you want me to fetch and embed MCP docs directly, provide a valid Context7 API key (starts with `ctx7sk...`).

## VS Code recommendations

- Install the `Kotlin` extension and `Android iOS Support` or use Android Studio for deeper platform tooling.
- Use the tasks in `.vscode/tasks.json` for quick build/install cycles.

## Next steps you can ask me to do

- Run a build and install the APK to a connected device/emulator.
- Add a VS Code `launch.json` to enable debugging the app (requires Android debug bridge and device/emulator).
- Integrate Gradle Kotlin DSL improvements or add CI build workflow.
