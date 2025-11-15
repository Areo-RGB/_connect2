# Setup Guide

## Java Version Requirements

This project uses:
- **Gradle 8.5** (compatible with Java 8-19)
- **Android Gradle Plugin 8.2.2**
- **Kotlin 1.9.22**

### Important: Java Version Compatibility

**The project requires Java 17 or lower (maximum Java 19).**

If you're seeing an error like:
```
Your build is currently configured to use incompatible Java 21.0.8 and Gradle 8.1.1
```

You need to configure your system to use Java 17.

### Solutions

#### Option 1: Set JAVA_HOME to Java 17

**Linux/Mac:**
```bash
export JAVA_HOME=/path/to/jdk-17
export PATH=$JAVA_HOME/bin:$PATH
```

Add to your `~/.bashrc` or `~/.zshrc` to make it permanent.

**Windows:**
```cmd
set JAVA_HOME=C:\path\to\jdk-17
set PATH=%JAVA_HOME%\bin;%PATH%
```

#### Option 2: Configure Gradle to use Java 17

Edit `gradle.properties` and set:
```properties
org.gradle.java.home=/path/to/jdk-17
```

#### Option 3: Use Android Studio's Embedded JDK

In Android Studio:
1. Go to **File > Settings** (or **Preferences** on Mac)
2. Navigate to **Build, Execution, Deployment > Build Tools > Gradle**
3. Set **Gradle JDK** to **Embedded JDK (JBR-17)** or **Java 17**

### Checking Your Java Version

```bash
java -version
```

Should show Java 17 or lower (up to Java 19).

### Installing Java 17

**Ubuntu/Debian:**
```bash
sudo apt update
sudo apt install openjdk-17-jdk
```

**macOS (using Homebrew):**
```bash
brew install openjdk@17
```

**Windows:**
Download from [Adoptium](https://adoptium.net/) or [Oracle JDK](https://www.oracle.com/java/technologies/downloads/#java17)

## Building the Project

Once Java is configured correctly:

```bash
./gradlew clean build
```

Or use the automated script:
```bash
./build-and-install.sh
```

## Troubleshooting

### "Could not determine java version"
- Ensure `JAVA_HOME` points to a valid JDK installation
- Make sure `java` is in your PATH

### "Unsupported class file major version"
- You're using a Java version that's too new
- Switch to Java 17 or lower

### Gradle daemon issues
```bash
./gradlew --stop
rm -rf ~/.gradle/caches
./gradlew clean build
```

## Android SDK Requirements

- **compileSdk**: 34
- **minSdk**: 24 (Android 7.0)
- **targetSdk**: 34

Ensure you have Android SDK 34 installed via Android Studio SDK Manager.
