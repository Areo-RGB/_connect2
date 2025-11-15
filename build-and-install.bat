@echo off
REM Motion Detector - Build & Install Script for Windows

echo ========================================
echo Motion Detector - Build ^& Install
echo ========================================
echo.

REM Check if adb is available
where adb >nul 2>nul
if %errorlevel% neq 0 (
    echo Error: adb not found. Please install Android SDK platform-tools.
    exit /b 1
)

REM Clean previous build
echo Cleaning previous build...
call gradlew.bat clean

REM Build the APK
echo Building APK...
call gradlew.bat assembleDebug

if %errorlevel% neq 0 (
    echo Build failed!
    exit /b 1
)

echo Build successful!
echo.

REM Find the APK file
set APK_PATH=app\build\outputs\apk\debug\app-debug.apk

if not exist "%APK_PATH%" (
    echo APK not found at %APK_PATH%
    exit /b 1
)

echo APK Location: %APK_PATH%
echo.

REM Check for connected devices
echo Checking for connected devices...
adb devices -l
echo.

REM Get list of connected devices
adb devices | findstr "device$" > temp_devices.txt

REM Check if any devices are connected
for /f %%i in ('find /c /v "" ^< temp_devices.txt') do set DEVICE_COUNT=%%i

if %DEVICE_COUNT% equ 0 (
    echo No devices connected!
    echo Please connect an Android device or start an emulator.
    del temp_devices.txt
    exit /b 1
)

echo Found %DEVICE_COUNT% device(s)
echo.

REM Install on each device
for /f "tokens=1" %%D in (temp_devices.txt) do (
    echo Installing on device: %%D

    REM Uninstall previous version (ignore errors)
    adb -s %%D uninstall com.motiondetector 2>nul

    REM Install new version
    adb -s %%D install -r "%APK_PATH%"

    if %errorlevel% equ 0 (
        echo Successfully installed on %%D

        REM Launch the app
        echo Launching app on %%D...
        adb -s %%D shell am start -n com.motiondetector/.MainActivity

        echo App launched on %%D
    ) else (
        echo Failed to install on %%D
    )

    echo.
)

del temp_devices.txt

echo ========================================
echo Installation complete!
echo ========================================
pause
