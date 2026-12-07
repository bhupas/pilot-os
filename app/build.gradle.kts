import java.security.MessageDigest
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

// The libraries don't follow a pull: built before patches/proot or the script changed, they make an app with
// an old proot (and no fast lane library) that builds and installs like any other. The script leaves a hash
// of what it built from in .source; a build without any libraries stays possible.
tasks.matching { it.name in listOf("preDebugBuild", "preReleaseBuild", "preFastBuild", "preAgentBuild") }.configureEach {
    val libs = file("src/main/jniLibs/arm64-v8a")
    val root = rootProject.projectDir
    val sources = listOf(rootProject.file("scripts/fetch-proot.sh")) +
        rootProject.fileTree("patches/proot").files.filter { !it.name.startsWith(".") }.sortedBy { it.relativeTo(root).invariantSeparatorsPath }
    inputs.files(sources)
    doFirst {
        if (!File(libs, "libproot.so").exists()) return@doFirst
        val digest = MessageDigest.getInstance("SHA-256")
        sources.forEach { digest.update(it.readBytes()) }
        val now = digest.digest().joinToString("") { "%02x".format(it) }
        val built = File(libs, ".source").takeIf { it.isFile }?.readText()?.trim()
        check(built == now) { "$libs was built from an older patches/proot or scripts/fetch-proot.sh; run scripts/fetch-proot.sh" }
        // .source can match while libproot.so is another build's (copied in, or left by a run that stopped half way):
        // the binary carries the version it was built as, which is the one the script pins.
        val pinned = sources.first().readLines().first { it.startsWith("PROOT=") }.substringAfter('=')
        val binary = File(libs, "libproot.so").readBytes().toString(Charsets.ISO_8859_1)
        check("\u0000$pinned\u0000" in binary) { "$libs/libproot.so is not proot $pinned; run scripts/fetch-proot.sh" }
    }
}

// libghostty-vt, the built-in terminal's engine, built by scripts/fetch-ghostty-vt.sh into the gitignored
// src/main/cpp/ghostty-vt. Without it the app builds without the built-in terminal; built by an older script (another
// ghostty or Zig), it would build an app with an engine the code may not fit.
tasks.matching { it.name in listOf("preDebugBuild", "preReleaseBuild", "preFastBuild", "preAgentBuild") }.configureEach {
    val vt = file("src/main/cpp/ghostty-vt")
    val script = rootProject.file("scripts/fetch-ghostty-vt.sh")
    inputs.file(script)
    doFirst {
        val built = File(vt, ".source").takeIf { it.isFile }?.readText()?.trim() ?: return@doFirst
        val now = MessageDigest.getInstance("SHA-256").digest(script.readBytes()).joinToString("") { "%02x".format(it) }
        check(built == now) { "$vt was built by an older scripts/fetch-ghostty-vt.sh; run it again" }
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
