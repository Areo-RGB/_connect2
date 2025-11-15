# Camera2 Migration Plan

## Summary

This document describes a focused migration plan from the current CameraX-based implementation to a Camera2-based implementation for the motion-detection app. The migration targets lower latency, precise FPS control, and direct hardware features (frame duration, ROI/crop, sensor control) while minimizing risk and keeping the app maintainable.

## Goals

- Reduce capture-to-processing latency (zero-copy where possible).
- Achieve precise FPS control using `CONTROL_AE_TARGET_FPS_RANGE` and `SENSOR_FRAME_DURATION`.
- Use `SCALER_CROP_REGION` to restrict processing to ROI for faster detection.
- Add robust device capability checks and graceful fallback to CameraX if Camera2 lacks needed features.

## Why Camera2

- **Direct Frame Buffer Access**: Allows zero-copy pipeline alternatives to `ImageProxy` for high-throughput frame processing.
- **Precise FPS Control**: `CONTROL_AE_TARGET_FPS_RANGE` gives exact FPS ranges; removes manual frame-skipping logic.
- **Hardware Features**: Access to `SENSOR_FRAME_DURATION`, `SCALER_CROP_REGION`, `STATISTICS_FACE_DETECT_MODE`, and `CONTROL_MODE`.
- **Real-time Pipeline**: Full control via `CameraCaptureSession.CaptureCallback` to reduce jitter and latency.

## High-level Migration Tasks

1. Create Camera2 camera manager/service (approx. 200-300 lines)

   - Initialize `CameraManager` and open camera with `CameraDevice.StateCallback`.
   - Query `CameraCharacteristics` and supported `StreamConfigurationMap`.
   - Implement capability detection (e.g., `INFO_SUPPORTED_HARDWARE_LEVEL`, available FPS ranges, output formats).

2. Build capture pipeline (50-120 lines)

   - Create `ImageReader` with desired `ImageFormat.YUV_420_888` or `PRIVATE` surface if using GPU/NDK zero-copy.
   - Configure `CaptureRequest.Builder` for preview/capture with `CONTROL_AE_TARGET_FPS_RANGE`, `SCALER_CROP_REGION`, and `CONTROL_MODE` as needed.
   - Start a `CameraCaptureSession` and set repeating requests.

3. Zero-copy / efficient frame processing (50-120 lines)

   - Prefer `ImageReader` with direct access to underlying `Image` planes.
   - Consider `Surface` provided by a `MediaCodec`, `SurfaceTexture`, or `HardwareBuffer` for zero-copy paths (NDK/RenderScript/Vulkan/GL interop) if supported.
   - If zero-copy not available on device, use minimal-copy conversion from `Image` planes to the detection buffer.

4. Replace manual frame skipping with FPS control (20-40 lines)

   - Use `CONTROL_AE_TARGET_FPS_RANGE` and `SENSOR_FRAME_DURATION` when scheduling requests.
   - Remove `CameraX`-side skipping logic; keep a compatibility shim for fallback.

5. Implement ROI handling and sensor crop (20-60 lines)

   - Compute `SCALER_CROP_REGION` from view coordinates and sensor active array size.
   - Apply crop to `CaptureRequest` or post-process frames selecting a sub-rectangle.

6. Lifecycle & Threading (30-80 lines)

   - Implement manual lifecycle management: open/close camera on app lifecycle events and UI resume/pause.
   - Use a dedicated camera thread/handler for Camera2 operations.

7. Error handling & compatibility checks (30-80 lines)

   - Detect `LEGACY` devices and restrict advanced features there.
   - Gracefully fallback to CameraX for devices missing necessary capabilities.
   - Provide logging and user-facing messages if camera open fails or required features are missing.

8. Testing & Validation (manual + automated)
   - Unit test (Robolectric) flows where possible (configuration parsing, ROI math).
   - Instrumented tests on multiple devices/emulators for latency and CPU usage (`connectedAndroidTest`).
   - Performance benchmarks: measure capture-to-detect latency and CPU/GPU usage before/after.

## Files/Modules to Add or Modify

- Add `camera2/Camera2Manager.kt` — core Camera2 setup, open/close, session management.
- Add `camera2/CapturePipeline.kt` — capture request builder and repeating request control.
- Add `camera2/FrameProcessor.kt` — low-level frame handling and conversion to detection input.
- Modify `app/src/main/.../MotionDetectionService` (or similar) to switch between CameraX and Camera2.
- Add integration tests in `app/src/androidTest` for camera lifecycle and detection latency.

## Estimated Effort

- Implementation: 1–2 developer days (depending on experience with Camera2 and native interop).
- Tests & tuning: 1–2 days (device coverage and performance tuning).
- Total: ~2–4 days for a working migration and validation cycle.

## Risks & Mitigations

- Risk: Some devices do not support the required hardware level (LEGACY). Mitigation: detect capabilities and fallback to CameraX.
- Risk: Zero-copy paths vary by vendor. Mitigation: implement a safe, efficient copy fallback and feature-flag advanced paths.
- Risk: Increased code complexity and lifecycle bugs. Mitigation: isolate Camera2 logic in new modules and add robust unit/instrumented tests.

## Implementation Notes & References

- Use `CameraManager.openCamera()` with a `CameraDevice.StateCallback`.
- Query `CameraCharacteristics` for `SENSOR_INFO_ACTIVE_ARRAY_SIZE`, `REQUEST_AVAILABLE_CAPABILITIES`, and `CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES`.
- Use `ImageReader` for CPU-side access (`ImageFormat.YUV_420_888`) and consider `ImageReader.setOnImageAvailableListener` with a dedicated handler thread.
- For precise FPS control use `CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE` and monitor `SENSOR_FRAME_DURATION` when adjusting timing.
- For ROI use `SCALER_CROP_REGION` chosen from active array scaled by display orientation and transform.

## Quick Checklist (pre-merge)

- [ ] Implement capability detection and early-return fallback.
- [ ] Implement Camera2 manager and capture pipeline behind a toggle/feature-flag.
- [ ] Add unit tests for ROI math and FPS calculations.
- [ ] Run instrumented tests on at least 2 physical devices: one FULL/LEVEL_3 and one LEGACY.
- [ ] Measure latency and confirm improvement vs CameraX baseline.

## Next Steps (recommended)

1. Create the skeleton `camera2` package and wire a feature flag or runtime toggle.
2. Implement `Camera2Manager` and capability detection.
3. Implement a minimal capture pipeline that streams frames and logs `SENSOR_FRAME_DURATION` and FPS.
4. Add the optimized frame processing path and measure performance.

If you want, I can scaffold the `camera2` package and create the initial files (`Camera2Manager.kt`, `CapturePipeline.kt`, `FrameProcessor.kt`) in the repo now. Reply with "scaffold camera2" and I'll implement the skeletons and a basic unit test.
