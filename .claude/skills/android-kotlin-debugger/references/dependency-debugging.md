# Android Dependency Debugging Guide

## Gradle Dependency Resolution

### View Dependency Tree
```bash
# View all dependencies
./gradlew app:dependencies

# View specific configuration
./gradlew app:dependencies --configuration debugRuntimeClasspath

# View dependency insights
./gradlew app:dependencyInsight --dependency <library-name>
```

### Common Dependency Conflicts

#### Ktor Version Mismatch
**Problem**: Different Ktor modules using different versions
```kotlin
// BAD - Version mismatch
implementation("io.ktor:ktor-client-core:3.0.0")
implementation("io.ktor:ktor-client-okhttp:3.0.1")
implementation("io.ktor:ktor-client-plugins:2.3.0")
```

**Solution**: Use consistent versioning
```kotlin
// GOOD - Consistent version
val ktorVersion = "3.0.1"
implementation("io.ktor:ktor-client-core:$ktorVersion")
implementation("io.ktor:ktor-client-okhttp:$ktorVersion")
implementation("io.ktor:ktor-client-plugins:$ktorVersion")
```

#### Supabase + Ktor Compatibility
**Problem**: Supabase internally uses Ktor, version conflicts can occur
```kotlin
// Check Supabase BOM compatibility
implementation(platform("io.github.jan-tennert.supabase:bom:3.0.2"))
// This BOM manages Ktor versions internally
```

**Solution**: Let BOM manage versions
```kotlin
val supabaseBomVersion = "3.0.2"
val ktorVersion = "3.0.1" // Must be compatible with Supabase BOM

implementation(platform("io.github.jan-tennert.supabase:bom:$supabaseBomVersion"))
implementation("io.github.jan-tennert.supabase:postgrest-kt")
implementation("io.github.jan-tennert.supabase:realtime-kt")

// Only specify Ktor version if not managed by BOM
implementation("io.ktor:ktor-client-okhttp:$ktorVersion")
```

#### Coroutines Version Conflicts
**Problem**: Multiple libraries bringing different coroutines versions
```kotlin
// Force a specific version
configurations.all {
    resolutionStrategy {
        force("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.7.3")
        force("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    }
}
```

### Missing Transitive Dependencies

#### Problem Detection
Look for errors like:
```
NoClassDefFoundError: io.ktor.client.plugins.HttpTimeout
```
But `ktor-client-plugins` is not explicitly added.

#### Solution
```kotlin
// Add missing dependency explicitly
implementation("io.ktor:ktor-client-plugins:$ktorVersion")

// Or check what the parent library needs
./gradlew app:dependencies | grep ktor
```

## Build Configuration Debugging

### Enable Debug Logging
```kotlin
// build.gradle.kts
android {
    buildFeatures {
        buildConfig = true
    }
}

// Add debug logging in gradle.properties
org.gradle.logging.level=info
org.gradle.console=verbose
```

### Common Build Issues

#### R8/ProGuard Stripping Classes
**Problem**: Classes removed during minification
```kotlin
buildTypes {
    release {
        isMinifyEnabled = true  // This can cause issues
        proguardFiles(...)
    }
}
```

**Solution**: Add ProGuard rules
```proguard
# proguard-rules.pro

# Keep Ktor classes
-keep class io.ktor.** { *; }
-dontwarn io.ktor.**

# Keep Supabase classes
-keep class io.github.jan.supabase.** { *; }
-dontwarn io.github.jan.supabase.**

# Keep Kotlin serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
```

#### Multidex Issues
**Problem**: Method count exceeds 64K
```
Cannot fit requested classes in a single dex file
```

**Solution**: Enable multidex
```kotlin
android {
    defaultConfig {
        multiDexEnabled = true
    }
}

dependencies {
    implementation("androidx.multidex:multidex:2.0.1")
}
```

## Version Compatibility Matrix

### Kotlin + Coroutines
| Kotlin Version | Recommended Coroutines Version |
|---------------|-------------------------------|
| 1.9.x         | 1.7.3                         |
| 2.0.x         | 1.8.0+                        |

### Ktor Compatibility
| Ktor Version | Min Kotlin | Coroutines    |
|-------------|-----------|---------------|
| 3.0.x       | 1.9.23    | 1.7.3+        |
| 2.3.x       | 1.8.20    | 1.6.4+        |

### Supabase BOM + Ktor
| Supabase BOM | Compatible Ktor |
|-------------|----------------|
| 3.0.x       | 3.0.x          |
| 2.x         | 2.3.x          |

## Debugging Commands

```bash
# Clear Gradle cache
./gradlew clean
./gradlew --stop
rm -rf ~/.gradle/caches/
rm -rf .gradle/

# Rebuild project
./gradlew clean assembleDebug

# Check for unused dependencies
./gradlew app:dependencies | grep -i "unused"

# Verify APK contents
unzip -l app/build/outputs/apk/debug/app-debug.apk | grep -i "ktor"

# Check for duplicate classes
./gradlew app:dependencies --scan
```

## Common Patterns for Dependency Management

### Centralized Version Management
```kotlin
// build.gradle.kts (project level)
buildscript {
    extra.apply {
        set("ktorVersion", "3.0.1")
        set("supabaseBomVersion", "3.0.2")
        set("coroutinesVersion", "1.7.3")
    }
}

// build.gradle.kts (app level)
val ktorVersion: String by rootProject.extra
val supabaseBomVersion: String by rootProject.extra

dependencies {
    implementation("io.ktor:ktor-client-core:$ktorVersion")
}
```

### Version Catalogs (Recommended)
```toml
# gradle/libs.versions.toml
[versions]
ktor = "3.0.1"
supabase-bom = "3.0.2"
coroutines = "1.7.3"

[libraries]
ktor-client-core = { module = "io.ktor:ktor-client-core", version.ref = "ktor" }
ktor-client-okhttp = { module = "io.ktor:ktor-client-okhttp", version.ref = "ktor" }
ktor-client-plugins = { module = "io.ktor:ktor-client-plugins", version.ref = "ktor" }
supabase-bom = { module = "io.github.jan-tennert.supabase:bom", version.ref = "supabase-bom" }
```

```kotlin
// build.gradle.kts
dependencies {
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.plugins)
}
```
