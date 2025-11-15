# Setup Guide

## Java Version Requirements

This project uses:
- **Gradle 8.8** (compatible with Java 8-21)
- **Android Gradle Plugin 8.2.2**
- **Kotlin 1.9.22**

### Important: Java Version Compatibility

**The project supports Java 8 through Java 21.**

Your system's Java 21 is fully compatible with this project.

### Checking Your Java Version

```bash
java -version
```

The project works with Java 8-21. Your current Java 21 installation is fully compatible.

### Using a Specific Java Version (Optional)

If you want to use a different Java version:

**In Android Studio:**
1. Go to **File > Settings** (or **Preferences** on Mac)
2. Navigate to **Build, Execution, Deployment > Build Tools > Gradle**
3. Set **Gradle JDK** to your preferred version (8-21)

**Via gradle.properties:**
```properties
org.gradle.java.home=/path/to/your/jdk
```

## Building the Project

```bash
./gradlew clean build
```

Or use the automated build and install script:
```bash
./build-and-install.sh   # Linux/Mac
build-and-install.bat    # Windows
```

## Troubleshooting

### "Could not determine java version"
- Ensure `JAVA_HOME` points to a valid JDK installation (Java 8-21)
- Make sure `java` is in your PATH

### "Unsupported class file major version"
- You're using a Java version that's too old (< 8) or too new (> 21)
- Install a compatible Java version (8-21)

### Gradle daemon or cache issues
```bash
./gradlew --stop
rm -rf .gradle build app/build
./gradlew clean build
```

### AndroidX property warning
If you see warnings about `android.useAndroidX` not being enabled:
```bash
# Clean and rebuild
rm -rf .gradle build app/build
./gradlew clean build
```

## Android SDK Requirements

- **compileSdk**: 34
- **minSdk**: 24 (Android 7.0)
- **targetSdk**: 34

Ensure you have Android SDK 34 installed via Android Studio SDK Manager.
