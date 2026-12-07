# AGENTS.md

Notes for coding agents, and people, working in this repo. Agents: read
[docs/AI_CONTEXT.md](../docs/AI_CONTEXT.md) first; it says what Pilot OS is, where
things live and what must not break. [README.md](README.md) introduces the
product, and [docs/ARCHITECTURE.md](../docs/ARCHITECTURE.md) says how it fits
together. This file covers building, running and changing it.

Work in progress: [HANDOVER.md](HANDOVER.md) says where the DeX, desktop and
GPU work stands and what to do next. Read it before continuing that work.

Pilot OS is a fork of Omalauncher by Simon Schubert. The app id is
`dev.pilot_os`; the Kotlin package stays `dev.omalauncher` on purpose, so
upstream merges stay possible and the JNI names in `app/src/main/cpp/wlbridge.c`
(`Java_dev_omalauncher_...`) keep working. Don't rename it.

## Layout

- `app/`: the Android app. Kotlin and Jetpack Compose in
  `app/src/main/kotlin/dev/omalauncher` (`ui/`, `linux/`, `wayland/`,
  `widgets/`, `theme/`, `upgrade/`), the JNI bridge in `app/src/main/cpp`,
  and full phone control for agents in `app/src/agent` (agent and debug builds
  only).
- `owl/`: the widget language and the `owl` command line, plain Kotlin. The
  language is documented in `app/src/main/assets/widgets/README.md`, next to
  the default widgets.
- The docs live outside this repo, in the `launchair/` workspace next to it: `../docs/`
  ([docs/README.md](../docs/README.md) lists them).
- `scripts/`, `art/`, `store/`, `fastlane/`: tooling and the Play listing.

## Build and test

```sh
./scripts/fetch-proot.sh                     # once, and again when the build asks: patched proot -> app/src/main/jniLibs (gitignored)
./scripts/fetch-ghostty-vt.sh                # the same for the built-in terminal's engine -> app/src/main/cpp/ghostty-vt; without it, foot only and its tests skip
./gradlew :owl:test :app:testDebugUnitTest   # unit tests; CI runs these and :owl:owlJar
./gradlew :app:assembleDebug                 # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:installDebug                  # build and install on the connected device
./gradlew :owl:owlJar                        # owl/build/cli/owl.jar, the widget checker
./gradlew --stop                             # after building: frees the daemon's memory
```

Run one Gradle build at a time: the main dev machine has 15 GB of RAM.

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
  The build stops once `patches/proot` or the script changed after the
  libraries were built, or `libproot.so` isn't the pinned version.
- **libghostty-vt**, optional. `scripts/fetch-ghostty-vt.sh` builds it from
  ghostty's pinned release with the Zig it pins (downloaded into `build/zig`),
  for arm64, x86_64 and the host (the JVM tests), with the same NDK and
  `shasum`. Without it the app builds with foot as its only terminal.

Build types: `debug` is `dev.pilot_os.debug`, `release` is `dev.pilot_os`
(Play policy: `FULL_CONTROL` off, no phone control), and `agent` is
`dev.pilot_os.agent` (the release plus phone control, for outside Play). They
install side by side, and beside the old Omalauncher (`dev.omalauncher`).
Release APKs are arm64-v8a only (`abiFilters`); debug builds add x86_64 for
emulators and include `app/src/agent`. Unit tests run on the JVM:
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
adb shell cmd role add-role-holder android.app.role.HOME dev.pilot_os.debug                 # make it the home app
adb shell am start -n dev.pilot_os.debug/dev.omalauncher.MainActivity --es exec foot     # debug builds: run a guest command
adb shell pm clear dev.pilot_os.debug                                                       # back to first-run setup
adb exec-out screencap -p > screen.png                                                      # see what the screen shows
adb logcat -b crash                                                                         # crashes
```

The activity name is the Kotlin class, `dev.omalauncher.MainActivity`, so `-n`
takes the full form; the short `dev.pilot_os.debug/.MainActivity` doesn't resolve.

To check a widget on a device with Linux, save it to
`~/.config/pilot-os/widgets` (a mini app to `tools/` there) and run
`owl-check <file>`: it prints compile errors and renders a preview of the
tile (see the widget README and [docs/WIDGETS.md](../docs/WIDGETS.md)).

## Changing things safely

Updates have to reach existing installs without breaking them; the Updates
section of [docs/ARCHITECTURE.md](../docs/ARCHITECTURE.md#updates) has the details. In
short:

- Rootfs steps (`linux/Bootstrap.kt`) run once per id. To change what a step
  does on existing installs, give it a new id (`packages-1` -> `packages-2`).
- Files the launcher writes go through `upgrade/ManagedFiles.kt`: `Owned`
  files always match the APK, while `Seeded` defaults are only updated while
  the user hasn't changed them.
- Saved preferences and JSON are versioned (`upgrade/Versioned.kt`). A format
  change bumps the version and adds a migration. Enum ids marked "never
  rename" (`GlancePage`, `HomeLayout`, `SearchEngine` …) and `AppUsage` keys
  are saved data too.
- Every addition to the widget language that a widget could depend on bumps
  `Compiler.LEVEL` in `owl`.
- Phone control (accessibility, the overlay) lives in `app/src/agent`; code in
  `src/main` only checks `BuildConfig.FULL_CONTROL`. Play's policy forbids it in
  `release`, so never move it into `src/main`.
- Store and share URLs (`Market.REPO`, `Market.BASE`, `Share.LINK`,
  `Share.HOSTS`, `Share.PATHS`, the manifest's link filter) must keep old links
  working.
- Pinned versions: `ThemeStore.OMARCHY_REF` (rerun
  `scripts/fetch-theme-colors.sh` after changing it), `CLIAMP_VERSION` in
  `Bootstrap.kt`, and the proot, talloc and libandroid-shmem versions in
  `scripts/fetch-proot.sh`, which change together with the source links in
  `ui/LicensesScreen.kt`.

## Conventions

- Match the code around you: Kotlin official style (no linter or formatter is
  set up), KDoc that says what something is for and why, and short comments
  only where the code doesn't say it already.
- UI follows [docs/DESIGN_SYSTEM.md](../docs/DESIGN_SYSTEM.md), and names things
  by their kind: App, Mini app, Web app, Widget, Tool.
- Commit messages: a subject in the imperative that says what changes for the
  user, without prefixes ("Keep a typing terminal tile below the status bar").
  The body explains the problem and the fix in plain sentences, wrapped at
  about 72 columns, with issue references like `(#1)`.
- Never commit `local.properties`, `keystore.properties`, keystores,
  `fastlane/play-store-key.json` or `app/src/main/jniLibs/`.
- Releases are the maintainer's ([docs/RELEASING.md](../docs/RELEASING.md)).
  Every Play upload bumps `versionCode` and adds
  `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`; do neither
  unless asked.
- After a substantial session, update [docs/AGENDA.md](../docs/AGENDA.md),
  [docs/FEATURES.md](../docs/FEATURES.md) and [docs/ROADMAP.md](../docs/ROADMAP.md).

## Syncing with upstream (Omalauncher)

This repo is a private copy of Omalauncher, not a GitHub fork (GitHub can't
make a private fork of a public repo), so GitHub won't offer to sync it. The
remotes:

- `origin`: https://github.com/bhupas/pilot-os.git (private; `main` is Pilot OS)
- `upstream`: https://github.com/SimonSchubert/omalauncher.git

On a fresh clone, add the second with
`git remote add upstream https://github.com/SimonSchubert/omalauncher.git`.
To take in upstream's changes:

```sh
git fetch upstream
git checkout -b sync-upstream main
git merge upstream/main
# resolve conflicts, then:
./gradlew :owl:test :app:testDebugUnitTest && ./gradlew --stop
git checkout main && git merge sync-upstream
git push origin main
```

Resolving conflicts:

- Keep Pilot OS's side for branding and ids: the app id `dev.pilot_os`, the
  name and icon, the store URLs (`bhupas/pilot-os-widgets`), guest names
  (`~/.config/pilot-os`, `pilot-os-*` skills, `pilot-new-app`,
  `pilot-webapp`, `window.pilot`).
- Take upstream's fixes and features, renamed to match.
- Expect conflicts where the rebrand changed lines upstream also changes:
  `linux/Proot.kt`, `widgets/WidgetEngine.kt`, `linux/AndroidBridge.kt`,
  `WebAppActivity.kt`, `app/src/main/assets/skills/` and `README.md`.
- Upstream's `docs/` (ARCHITECTURE.md, RELEASING.md) is deleted here: Pilot OS's docs live
  outside the repo, in `../docs`. Keep the deletion and carry anything new from upstream there.
- When both sides added to the widget language, keep both and renumber so
  `Compiler.LEVEL` only grows; a widget level that upstream already
  published keeps its meaning. Pilot OS's own owl 8 and 9 (calendar,
  sheets) came first and differ from upstream's 8 and 9. From 10 on, a
  feature taken from upstream keeps upstream's level (`SINCE` in
  `Compiler.kt`), and `LEVEL` is the highest level Pilot OS has, so a
  widget from upstream's store means the same here as far as Pilot OS has
  its features, and fails on a feature's name where it doesn't. A feature
  of Pilot OS's own takes the next level above upstream's highest. One
  taken from upstream below `LEVEL` doesn't raise it: an older Pilot OS
  then fails on its name rather than asking to be updated.
- After merging, look for upstream names that came in:
  `grep -rIn -i "omalauncher" --exclude-dir=.git --exclude-dir=build .`; hits
  in the Kotlin package, attribution and the upstream remote are expected.

Pushing needs credentials for GitHub. With the GitHub CLI signed in, run
`gh auth setup-git` once, or push with
`git -c credential.helper='!gh auth git-credential' push origin main`.

The widget store (`../widget-store`, bhupas/pilot-os-widgets) is a fork of
SimonSchubert/omarchy-widgets with its own sync steps in
[../widget-store/AGENTS.md](../widget-store/AGENTS.md).
