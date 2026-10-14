import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The Play upload key, from the gitignored keystore.properties at the repo root.
val uploadKey = rootProject.file("keystore.properties").takeIf { it.exists() }
    ?.let { f -> Properties().apply { f.inputStream().use(::load) } }

android {
    namespace = "dev.omalauncher"
    compileSdk = 37

    defaultConfig {
        // The Kotlin namespace stays dev.omalauncher so upstream merges and the JNI names keep working.
        applicationId = "dev.pilot_os"
        minSdk = 29
        targetSdk = 37
        versionCode = 11
        versionName = "0.6.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    buildFeatures { buildConfig = true }

    externalNativeBuild {
        cmake { path = file("src/main/cpp/CMakeLists.txt") }
    }

    packaging {
        jniLibs {
            // Extract .so files to nativeLibraryDir: proot is exec'd from there.
            useLegacyPackaging = true
            keepDebugSymbols += listOf("**/libproot.so", "**/libproot-loader.so")
        }
        // Compressed, for a smaller APK to download and install; Android extracts the code once, at install.
        dex { useLegacyPackaging = true }
    }

    // android.util.Log and friends are no-ops in JVM tests instead of throwing.
    testOptions { unitTests.isReturnDefaultValues = true }

    signingConfigs {
        create("release") {
            uploadKey?.let {
                storeFile = rootProject.file(it.getProperty("storeFile"))
                storePassword = it.getProperty("storePassword")
                keyAlias = it.getProperty("keyAlias")
                keyPassword = it.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        // Installs beside a release (the Play version, signed with another key) rather than failing to replace it.
        debug {
            applicationIdSuffix = ".debug"
            // Emulators on PCs are x86_64: debug builds run Linux there too (see scripts/fetch-proot.sh).
            ndk { abiFilters += "x86_64" }
            buildConfigField("boolean", "FULL_CONTROL", "true")
        }
        release {
            // Shrinks the APK and drops what the app doesn't use, like the owl module's unused parts.
            isMinifyEnabled = true
            // And drops resources nothing uses.
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName(if (uploadKey != null) "release" else "debug")
            // Play's policy forbids the Accessibility API for agents: the Play build can't use the screen for them.
            buildConfigField("boolean", "FULL_CONTROL", "false")
        }
        // The debug app built as the release is (shrunk, optimized, not debuggable), under the same id and key, so it
        // installs over a debug install and keeps its data: Compose runs several times slower in a debuggable build,
        // so motion is judged on this one (./gradlew assembleFast).
        create("fast") {
            initWith(getByName("debug"))
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            matchingFallbacks += listOf("release")
        }
        // For outside Play: the release, plus full control of the phone for agents (src/agent).
        create("agent") {
            initWith(getByName("release"))
            applicationIdSuffix = ".agent"
            buildConfigField("boolean", "FULL_CONTROL", "true")
        }
    }

    sourceSets {
        // Debug builds test the agent build's full control too.
        getByName("debug") {
            kotlin.srcDir("src/agent/kotlin")
            res.srcDir("src/agent/res")
            manifest.srcFile("src/agent/AndroidManifest.xml")
        }
        getByName("fast") {
            kotlin.srcDir("src/agent/kotlin")
            res.srcDir("src/agent/res")
            manifest.srcFile("src/agent/AndroidManifest.xml")
        }
        getByName("agent") { kotlin.srcDir("src/agent/kotlin") }
    }
}

composeCompiler {
    stabilityConfigurationFiles.add(rootProject.layout.projectDirectory.file("app/compose-stability.conf"))
}

dependencies {
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.runtime)
    implementation(libs.compose.foundation)
    implementation(libs.compose.ui)
    implementation(libs.commons.compress)
    implementation(libs.androidsvg)
    implementation(libs.zxing.core)
    implementation(project(":owl"))
    testImplementation(libs.junit)
    // android.jar only has stubs of org.json.
    testImplementation(libs.org.json)
}
