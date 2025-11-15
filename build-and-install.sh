#!/bin/bash

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

echo -e "${BLUE}========================================${NC}"
echo -e "${BLUE}Motion Detector - Build & Install${NC}"
echo -e "${BLUE}========================================${NC}"
echo ""

# Check if adb is available
if ! command -v adb &> /dev/null; then
    echo -e "${RED}Error: adb not found. Please install Android SDK platform-tools.${NC}"
    exit 1
fi

# Clean previous build (optional)
echo -e "${YELLOW}Cleaning previous build...${NC}"
./gradlew clean

# Build the APK
echo -e "${YELLOW}Building APK...${NC}"
./gradlew assembleDebug

# Check if build was successful
if [ $? -ne 0 ]; then
    echo -e "${RED}Build failed!${NC}"
    exit 1
fi

echo -e "${GREEN}Build successful!${NC}"
echo ""

# Find the APK file
APK_PATH="app/build/outputs/apk/debug/app-debug.apk"

if [ ! -f "$APK_PATH" ]; then
    echo -e "${RED}APK not found at $APK_PATH${NC}"
    exit 1
fi

echo -e "${BLUE}APK Location: $APK_PATH${NC}"
echo ""

# Check for connected devices
echo -e "${YELLOW}Checking for connected devices...${NC}"
adb devices -l

# Get list of connected devices (excluding header and empty lines)
DEVICES=$(adb devices | grep -v "List of devices" | grep "device$" | awk '{print $1}')

if [ -z "$DEVICES" ]; then
    echo -e "${RED}No devices connected!${NC}"
    echo -e "${YELLOW}Please connect an Android device or start an emulator.${NC}"
    exit 1
fi

# Count devices
DEVICE_COUNT=$(echo "$DEVICES" | wc -l)
echo -e "${GREEN}Found $DEVICE_COUNT device(s)${NC}"
echo ""

# Install on each device
for DEVICE in $DEVICES; do
    echo -e "${BLUE}Installing on device: $DEVICE${NC}"

    # Uninstall previous version (ignore errors if not installed)
    adb -s $DEVICE uninstall com.motiondetector 2>/dev/null

    # Install new version
    adb -s $DEVICE install -r "$APK_PATH"

    if [ $? -eq 0 ]; then
        echo -e "${GREEN}Successfully installed on $DEVICE${NC}"

        # Optional: Launch the app
        echo -e "${YELLOW}Launching app on $DEVICE...${NC}"
        adb -s $DEVICE shell am start -n com.motiondetector/.MainActivity

        echo -e "${GREEN}App launched on $DEVICE${NC}"
    else
        echo -e "${RED}Failed to install on $DEVICE${NC}"
    fi

    echo ""
done

echo -e "${GREEN}========================================${NC}"
echo -e "${GREEN}Installation complete!${NC}"
echo -e "${GREEN}========================================${NC}"
