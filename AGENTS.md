# AGENTS.md

Notes for coding agents, and people, working in this repo. [README.md](README.md)
says what Omalauncher is, and [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) how
it fits together. This file covers building, running and changing it.

## Layout

- `app/`: the Android app. Kotlin and Jetpack Compose in
  `app/src/main/kotlin/dev/omalauncher` (`ui/`, `linux/`, `wayland/`,
  `widgets/`, `theme/`, `upgrade/`), the JNI bridge in `app/src/main/cpp`.
- `owl/`: the widget language and the `owl` command line, plain Kotlin. The
  language is documented in `app/src/main/assets/widgets/README.md`, next to
  the default widgets.
- `scripts/`, `art/`, `store/`, `fastlane/`: tooling and the Play listing.

## Build and test

```sh
./scripts/fetch-proot.sh                     # once: builds patched proot -> app/src/main/jniLibs (gitignored)
./gradlew :owl:test :app:testDebugUnitTest   # unit tests; CI runs these and :owl:owlJar
./gradlew :app:assembleDebug                 # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:installDebug                  # build and install on the connected device
./gradlew :owl:owlJar                        # owl/build/cli/owl.jar, the widget checker
```

What the build needs:

- **Two JDKs.** Gradle runs on a current JDK (CI uses Temurin 25), and the
  `owl` module asks for a JDK 17 toolchain (`jvmToolchain(17)`). Toolchain downloads
  aren't configured, so if Gradle reports it can't find a Java 17
  installation, point it at one in `~/.gradle/gradle.properties`:
  `org.gradle.java.installations.paths=/path/to/jdk-17`.
- **The Android SDK**, through `sdk.dir` in `local.properties` (gitignored) or
  `ANDROID_HOME`. compileSdk and targetSdk are 37, minSdk 29. With the SDK
  licenses accepted, the first build installs the platform, build tools and NDK
  it needs. The native library builds with CMake 3.22.1 from the SDK.
- **proot.** `scripts/fetch-proot.sh` builds proot from Termux's source with the
  patches in `patches/proot`, for arm64 and x86_64, and downloads its pinned
  runtime libraries (talloc, libandroid-shmem), checking their SHA-256. It needs
  the NDK version pinned in the script (`NDK_VERSION`), a `tar` that reads `.deb`
  files (bsdtar) and `shasum`. On Linux, install bsdtar and a `shasum`, or put
  shims for them first on `PATH`.

Debug builds are `dev.omalauncher.debug`, so they install beside the Play
version. Release APKs are arm64-v8a only (`abiFilters`); debug builds add
x86_64 for emulators. Unit tests run on the JVM:
`android.util.Log` and other Android calls return defaults instead of
throwing, and `org.json` is the real library.

## Running it

- **An arm64 phone** (Android 10 or newer, USB debugging on) runs everything,
  Linux included: `./gradlew :app:installDebug`.
- **An x86_64 emulator** (`system-images;android-36;google_apis;x86_64`)
  runs debug builds, Linux included: they ship an x86_64 proot, and setup
  installs x86_64 Arch Linux instead of Arch Linux ARM. It starts from Arch's
  last gzip bootstrap (2024.04.01; later ones are zstd) and updates from there.
  The GPU driver is Mali-only, so apps render in software.

```sh
adb shell cmd role add-role-holder android.app.role.HOME dev.omalauncher.debug  # make it the home app
adb shell am start -n dev.omalauncher.debug/dev.omalauncher.MainActivity --es exec foot  # debug builds: run a guest command
adb shell pm clear dev.omalauncher.debug  # back to first-run setup
adb exec-out screencap -p > screen.png                                     # see what the screen shows
adb logcat -b crash                                                        # crashes
```

To check a widget on a device with Linux, save it to
`~/.config/omalauncher/widgets` and run `owl-check <file>`: it prints compile
errors and renders a preview of the tile (see the widget README).

## Changing things safely

Updates have to reach existing installs without breaking them; the Updates
section of [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) has the details. In
short:

- Rootfs steps (`linux/Bootstrap.kt`) run once per id. To change what a step
  does on existing installs, give it a new id (`packages-1` -> `packages-2`).
- Files the launcher writes go through `upgrade/ManagedFiles.kt`: `Owned`
  files always match the APK, while `Seeded` defaults are only updated while
  the user hasn't changed them.
- Saved preferences and JSON are versioned (`upgrade/Versioned.kt`). A format
  change bumps the version and adds a migration.
- Every addition to the widget language that a widget could depend on bumps
  `Compiler.LEVEL` in `owl`.
- Pinned versions: `ThemeStore.OMARCHY_REF` (rerun
  `scripts/fetch-theme-colors.sh` after changing it), `CLIAMP_VERSION` in
  `Bootstrap.kt`, and the proot, talloc and libandroid-shmem versions in
  `scripts/fetch-proot.sh`, which change together with the source links in
  `ui/LicensesScreen.kt`.

## Conventions

- Match the code around you: Kotlin official style (no linter or formatter is
  set up), KDoc that says what something is for and why, and short comments
  only where the code doesn't say it already.
- Commit messages: a subject in the imperative that says what changes for the
  user, without prefixes ("Keep a typing terminal tile below the status bar").
  The body explains the problem and the fix in plain sentences, wrapped at
  about 72 columns, with issue references like `(#1)`.
- Never commit `local.properties`, `keystore.properties`, keystores,
  `fastlane/play-store-key.json` or `app/src/main/jniLibs/`.
- Releases are the maintainer's ([docs/RELEASING.md](docs/RELEASING.md)).
  Every Play upload bumps `versionCode` and adds
  `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`; do neither
  unless asked.
