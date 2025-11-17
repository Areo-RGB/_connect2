@echo off
echo ========================================
echo LAN Lobby Test Script
echo ========================================
echo.
echo This script will help you test the LAN lobby connection.
echo.
echo DEVICES:
echo   HOST:   Pixel 7 (31071FDH2008FK)
echo   CLIENT: Device 2 (4c637b9e)
echo.
echo ========================================
echo.

echo Step 1: Apps are already running on both devices
echo.
echo Step 2: Manual Actions Required
echo ----------------------------------------
echo ON HOST DEVICE (Pixel 7):
echo   1. Tap "Host Lobby" button
echo   2. Wait for session code to appear
echo.
echo ON CLIENT DEVICE:
echo   1. Tap "Discover LAN" button
echo   2. Wait for discovery (should auto-fill session code)
echo   3. Connection should establish automatically
echo.
echo ========================================
echo.
pause

echo Starting log monitoring...
echo.
echo Press Ctrl+C to stop monitoring
echo.

REM Monitor logs from both devices
start "HOST Logs" cmd /k "adb -s 31071FDH2008FK logcat -v time | findstr /C:LobbyActivity /C:LanSocket /C:LanManager /C:Hello"
start "CLIENT Logs" cmd /k "adb -s 4c637b9e logcat -v time | findstr /C:LobbyActivity /C:LanSocket /C:LanManager /C:Hello"

echo.
echo Log windows opened. Perform the manual steps now.
echo.
pause

echo.
echo ========================================
echo Collecting final logs...
echo ========================================
echo.

adb -s 31071FDH2008FK logcat -d > test_host_final.txt
adb -s 4c637b9e logcat -d > test_client_final.txt

echo.
echo Logs saved to:
echo   - test_host_final.txt
echo   - test_client_final.txt
echo.

echo ========================================
echo Checking for key events in logs...
echo ========================================
echo.

echo HOST - Looking for "SESSION_HELLO"...
findstr /C:"SESSION_HELLO" test_host_final.txt

echo.
echo CLIENT - Looking for "Sending LAN hello"...
findstr /C:"Sending LAN hello" test_client_final.txt

echo.
echo CLIENT - Looking for "LAN connection"...
findstr /C:"LAN connection" test_client_final.txt

echo.
echo ========================================
echo Test Complete!
echo ========================================
pause
