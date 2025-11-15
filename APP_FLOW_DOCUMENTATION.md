# Motion Detector App - UI Flow Map Documentation

## Overview
This document contains the comprehensive UI flow map and button coordinates for the Motion Detector Android app. The coordinates are based on a 1080x1920 screen resolution and can be used for automated testing and UI automation.

## Quick Reference - Button Coordinates

### Main Screen (MainActivity)

#### Buttons
1. **Start Detection Button**
   - **Center**: (780, 1240)
   - **Bounds**: [540,1200][1020,1280]
   - **Size**: 480 × 80 pixels
   - **ADB Command**: `adb shell input tap 780 1240`

2. **Open Lobby Button**
   - **Center**: (780, 1340)
   - **Bounds**: [540,1300][1020,1380]
   - **Size**: 480 × 80 pixels
   - **ADB Command**: `adb shell input tap 780 1340`

#### Dropdowns
1. **Camera Selector**
   - **Center**: (300, 725)
   - **Bounds**: [100,700][500,750]
   - **Size**: 400 × 50 pixels
   - **ADB Command**: `adb shell input tap 300 725`

2. **Resolution Selector**
   - **Center**: (780, 725)
   - **Bounds**: [580,700][980,750]
   - **Size**: 400 × 50 pixels
   - **ADB Command**: `adb shell input tap 780 725`

#### Sliders (SeekBar Controls)
1. **Sensitivity Slider**
   - **Center**: (540, 425)
   - **Bounds**: [100,400][980,450]
   - **Size**: 880 × 50 pixels
   - **ADB Command**: `adb shell input tap 540 425`

2. **FPS Slider**
   - **Center**: (540, 525)
   - **Bounds**: [100,500][980,550]
   - **Size**: 880 × 50 pixels
   - **ADB Command**: `adb shell input tap 540 525`

3. **Threshold Slider**
   - **Center**: (540, 625)
   - **Bounds**: [100,600][980,650]
   - **Size**: 880 × 50 pixels
   - **ADB Command**: `adb shell input tap 540 625`

4. **Tripwire Position Slider**
   - **Center**: (540, 825)
   - **Bounds**: [100,800][980,850]
   - **Size**: 880 × 50 pixels
   - **ADB Command**: `adb shell input tap 540 825`

5. **Tripwire Width Slider**
   - **Center**: (540, 925)
   - **Bounds**: [100,900][980,950]
   - **Size**: 880 × 50 pixels
   - **ADB Command**: `adb shell input tap 540 925`

6. **Delay Slider**
   - **Center**: (540, 1025)
   - **Bounds**: [100,1000][980,1050]
   - **Size**: 880 × 50 pixels
   - **ADB Command**: `adb shell input tap 540 1025`

## Complete ADB Commands Set

```bash
# Navigation and Control
adb shell input tap 780 1240  # Start/Stop Detection
adb shell input tap 780 1340  # Open Lobby

# Settings Controls
adb shell input tap 300 725   # Camera Selector
adb shell input tap 780 725   # Resolution Selector

# Sliders
adb shell input tap 540 425   # Sensitivity
adb shell input tap 540 525   # Target FPS
adb shell input tap 540 625   # Motion Threshold
adb shell input tap 540 825   # Tripwire Position
adb shell input tap 540 925   # Tripwire Width
adb shell input tap 540 1025  # Detection Delay
```

## UI Layout Summary

### Screen Statistics
- **Total Screens**: 1 (MainActivity)
- **Total Interactive Elements**: 10
- **Buttons**: 2
- **Sliders**: 7
- **Dropdowns**: 2

### Element Types
- **Buttons**: Primary actions (Start/Stop, Open Lobby)
- **Dropdowns**: Configuration selections (Camera, Resolution)
- **Sliders**: Adjustable parameters (Sensitivity, FPS, Threshold, Tripwire controls, Delay)

## Usage Instructions

### For Manual Testing
1. Use the ADB commands to simulate user interactions
2. Coordinates are center points of each element
3. Adjust coordinates based on your device's screen resolution

### For Automated Testing
1. The coordinates are optimized for 1080x1920 resolution
2. For different resolutions, calculate scale factors:
   - Scale X = device_width / 1080
   - Scale Y = device_height / 1920
   - Adjust coordinates: new_x = center_x * scale_x, new_y = center_y * scale_y

### UI Automation Scripts
The coordinates can be used in:
- Espresso UI tests
- Appium automation scripts
- Custom ADB automation
- Performance testing frameworks

## Coordinate System
- Origin (0,0) is at the top-left corner of the screen
- X increases to the right
- Y increases downward
- All coordinates provided as center points of elements

## Notes
- Coordinates are based on the app's standard layout
- Dynamic content or different screen orientations may affect actual positions
- Always verify coordinates on target devices before running automated tests
- The app supports both portrait and landscape orientations (coordinates will differ)

## Files Generated
- `app_flow_analyzer.py` - Main UIAutomator script for generating flow maps
- `display_coordinates.py` - Script to display formatted coordinates
- `sample_app_flow_map.json` - Complete app flow data in JSON format
- `APP_FLOW_DOCUMENTATION.md` - This documentation file

## Technical Details

### Element Detection
The UI flow analyzer identifies interactive elements based on:
- `clickable="true"` attribute
- Non-empty text content
- Resource IDs
- Content descriptions
- Common UI class patterns (Button, SeekBar, Spinner, etc.)

### Data Structure
Each element includes:
- Type (button, slider, dropdown, etc.)
- Resource ID
- Text content
- Coordinates (top-left, bottom-right, center)
- Size dimensions
- Interactive properties
- Visual bounds