# Hot Reload Guide for Android Studio

This guide explains how to use hot reload features for faster development in this Android project.

## Build Performance Optimizations

The project has been configured with the following optimizations in `gradle.properties`:

- **Gradle Build Cache**: Reuses build outputs from previous builds
- **Parallel Execution**: Runs tasks in parallel when possible
- **Configuration on Demand**: Only configures necessary modules
- **Incremental Kotlin Compilation**: Only recompiles changed files
- **Non-transitive R Classes**: Reduces build time for multi-module projects

## Using Apply Changes (Hot Reload)

Android Studio has built-in hot reload through "Apply Changes". There are three options:

### 1. Apply Changes and Restart Activity (⚡ Fast)
**Keyboard Shortcut**: `Ctrl+F10` (Windows/Linux) or `Ctrl+Cmd+R` (Mac)

Use when you've changed:
- Method implementations
- Resource values (strings, colors, etc.)
- UI layouts

**What it does**: Injects code changes and restarts only the current activity.

### 2. Apply Code Changes (⚡⚡ Fastest)
**Keyboard Shortcut**: `Ctrl+Alt+F10` (Windows/Linux) or `Ctrl+Shift+Cmd+R` (Mac)

Use when you've changed:
- Method body code only
- No structural changes

**What it does**: Swaps code without restarting the activity. The fastest option!

### 3. Run App (🐌 Slow)
**Keyboard Shortcut**: `Shift+F10` (Windows/Linux) or `Ctrl+R` (Mac)

Use when you've changed:
- Added/removed methods or fields
- Changed class signatures
- Modified AndroidManifest.xml
- Changed app resources structure

**What it does**: Full rebuild and reinstall.

## How to Use Apply Changes

1. Make your code changes in any `.kt` file
2. Press `Ctrl+F10` (Apply Changes and Restart Activity)
3. Watch the status bar - changes should apply in 1-3 seconds!

**Note**: If Apply Changes fails, Android Studio will automatically fall back to a full rebuild.

## Best Practices for Fastest Development

### ✅ Do This:
- Keep Android Studio's Gradle daemon running (it's enabled by default)
- Use Apply Code Changes (`Ctrl+Alt+F10`) when only changing method bodies
- Work with the app running on your device/emulator
- Let Android Studio index your project fully before starting development

### ❌ Avoid This:
- Don't clean the project unless necessary (`./gradlew clean`)
- Don't rebuild unnecessarily - use Apply Changes instead
- Avoid structural changes (adding/removing methods) when possible during rapid iteration

## Workflow Example

```
1. Run app initially: Shift+F10
2. Make UI changes in activity_main.xml
3. Apply changes: Ctrl+F10 (restarts activity with new UI)
4. Modify MotionDetector sensitivity logic
5. Apply changes: Ctrl+Alt+F10 (swaps code instantly!)
6. Test the changes immediately
```

## Troubleshooting

### Apply Changes Not Working?
- Make sure you're running on Android 8.0 (API 26) or higher
- Check that you're in debug mode (not release)
- Verify the device is connected via ADB
- Try invalidating caches: `File > Invalidate Caches > Invalidate and Restart`

### Builds Still Slow?
- Increase Gradle heap size in `gradle.properties`: `org.gradle.jvmargs=-Xmx4096m`
- Disable Gradle daemons if you have memory constraints: `org.gradle.daemon=false`
- Use an emulator instead of a physical device for faster deployment

## Performance Metrics

With these optimizations, you should see:
- **First build**: ~30-60 seconds (unchanged)
- **Incremental build**: ~5-15 seconds
- **Apply Code Changes**: ~1-3 seconds ⚡
- **Apply Changes and Restart**: ~3-5 seconds ⚡

## Additional Tips

- Keep your Android Studio updated to the latest stable version
- Enable "Instant Run" successor features in Settings > Build, Execution, Deployment > Debugger
- Use breakpoints sparingly - they can slow down Apply Changes
- Consider using Android Studio's profiler to identify performance bottlenecks

---

**Quick Reference:**
- `Ctrl+Alt+F10` - Apply Code Changes (fastest, method body changes only)
- `Ctrl+F10` - Apply Changes and Restart Activity (fast, most common use)
- `Shift+F10` - Full rebuild and run (slow, structural changes)
