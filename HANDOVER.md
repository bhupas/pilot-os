# Handover

The state of the work to make Pilot OS work like a computer (DeX, tablets,
desktop use). Written for the next coding agent: read this after
[AGENTS.md](AGENTS.md), then pick up at "Next".

Last updated 2026-12-07, at commit `957e19d` on `main`.

## Linux apps fit the phone (tried on the S23, late 2026-12-07)

- **`wp_viewporter`** (`wayland/Viewporter.kt`): Firefox and Chromium
  size their content subsurface with it. Without it Firefox showed at 3×,
  cut off. `windowBlit` takes a source rectangle for the crop.
- **`wp_fractional_scale_v1`** (`wayland/FractionalScale.kt`): sends
  each surface its window's whole-number scale, for apps that ignore
  `preferred_buffer_scale` (Firefox, Chromium, Electron's VS Code). They
  now draw at 2 on a phone in portrait rather than 3 and shrunk.
- **Desktop apps get at least 480 logical pixels of width**
  (`APP_MIN_WIDTH`); terminals keep the screen's scale.
- **Firefox** (`linux/FirefoxDefaults.kt`, `MOZ_SHM_NO_SEALS` in
  `Proot.kt`):
  - prefs go in `browser/defaults/preferences/` (it ignores
    `defaults/pref/` except channel-prefs.js);
  - the content sandbox is off (level 0), and Firefox shows a warning bar
    for it. At any level above 0 the page processes crash on start under
    proot ("no fonts", SIGSEGV), also without the fast lane and with
    `MOZ_ASSUME_USER_NS=0`. The cause isn't found.
  - With pages drawing, pinch-to-zoom works.
- Testing tip: adb can't write to `/dev/input` (SELinux), so a two-finger
  test needs a person. `MOZ_LOG=Widget:5` shows Firefox's `OnTouchEvent`.

## Merged late on 2026-12-07, not yet tried on a phone

Everything builds and passes `./gradlew :owl:test :app:testDebugUnitTest`. Already
tried on the S23:
- Stop Linux from its notification
- the D-Bus session bus, Linux notifications and the keyring
- proot 5.1.107.102 (hard links, VS Code keeps its window)
- terminals keeping what they detach
- tar without TAR_OPTIONS

Merged after the phone was unplugged, so check these first; each merge
commit's branch report is in its commit messages:
- **App-wide motion and haptics**:
  - sheets and the app list no longer re-blur the wallpaper every frame;
    re-measure the folder's Add apps sheet with `dumpsys gfxinfo` (it was
    61% janky);
  - one haptics helper.
- **Patched Mesa for windowed OpenGL apps in GPU mode** (`linux/Gpu.kt`,
  `scripts/mesa`). Check `es2gears_wayland` and Firefox `about:support`
  (WebRender, not Software). Fallback: GPU off in Linux settings.
  Chromium/VS Code stay software by design (item 7 below).
- **The built-in terminal** (libghostty-vt, off by default; Style › terminal)
  and keyboard suggestions in terminals (on by default; vim and btop
  hotkeys wait for the word to end).
  `app/src/main/cpp/ghostty-vt/` is gitignored: build it with
  `scripts/fetch-ghostty-vt.sh` (Zig; Fedora needs a `shasum` shim).
- **Keyboard and gamepad navigation** (`ui/KeyFocus.kt`): an accent ring,
  Super+D for the app list, Super+T for a terminal, B to go back. Check that
  a mouse alone never shows the ring.
- **Widget language up to owl 29** (secrets, `post`, `ws`, `pin:`, Browser,
  3D, calls/sms from a tap); the level mapping is in AGENTS.md and the widget
  README.
- **Small upstream fixes:**
  - FlorisBoard Shift;
  - the ⌨ button switch (Style › font);
  - preview dismiss guard;
  - speech recognizer refusal;
  - cliamp download to disk.

Still open:
- Postgres needs System V shared memory. With `--sysvipc`, initdb hung at
  the bootstrap; not shipped.
- The session bus signs in anonymously (`SessionBus.kt`). proot 102 now
  passes root as the peer across proots, so the stock EXTERNAL `session.conf`
  may work again; try it before switching.

## Status: compiles and passes tests

`d2917e9` and `957e19d` were pushed without being built. They are now fixed
and pass `./gradlew :owl:test :app:testDebugUnitTest`. The fixes were a
nullable in `wayland/Clipboard.kt`, and `InputDevice.getKeyboardLanguageTag`,
which isn't in the SDK, so it's read by reflection. The build was installed
on the S23 on 2026-12-07; the new features haven't been tried on it yet.

## What these commits do

All paths are under `app/src/main/kotlin/dev/omalauncher/`.

- **Phone storage in Linux.**
  - `linux/PhoneStorage.kt` holds `PhoneStorage` (the "All files access" permission, MANAGE_EXTERNAL_STORAGE) and `Background` (the battery optimization exemption).
  - `Proot.phoneStorageBinds()` binds `/storage/emulated/0` to `/sdcard` and symlinks `~/Phone` to it. It runs for every guest command, so apps opened after the user allows access see it.
  - In `ui/LinuxScreen.kt`, the group "like a computer" has rows for both permissions, which are re-checked on resume.
  - `res/xml/file_paths.xml` gained a `root-path` for the storage.
- **Cursor shapes.**
  - `wayland/CursorShape.kt` implements `wp_cursor_shape_manager_v1` (v1) and maps each shape to an Android `PointerIcon` type.
  - It goes through `Input.setCursor` into `XdgToplevel.cursor`, then `pointerHoverIcon` on the input Box in `LinuxWindowActivity`.
  - `wl_pointer.set_cursor(null)` hides the pointer. Any other cursor surface shows the arrow.
- **Popups.**
  - `PopupRules` in `wayland/XdgShell.kt` implements `xdg_positioner` constraint adjustment: flip, then slide, then resize.
  - The bounds are the toplevel's configured size, from `XdgSurface.popupBounds()`.
  - Popups still can't extend outside their window. Each window is one Android surface.
- **Dialogs.**
  - A toplevel with `set_parent` opens centered over its parent, through `ActivityOptions.setLaunchBounds` (`WindowManager.dialogBounds`).
  - It needs the parent's `screenBounds` (registered by `LinuxWindowActivity`, API 30+). Android only honors launch bounds in freeform windows (DeX).
  - The size is at least `set_min_size`, otherwise 720x520 logical pixels.
- **Clipboard of images and files, both ways.**
  - In `wayland/Clipboard.kt`, Linux to Android prefers `text/uri-list` (as FileProvider URIs), then text, then `image/*` (saved to `cacheDir/share`).
  - Android to Linux offers the image type plus `text/uri-list` and `x-special/gnome-copied-files`. Files are copied to `/tmp/clipboard/<stamp>/` first.
  - `LinuxWindowActivity.focusThis` offers the clipboard again 250 ms after focus, because Android hides the clip from windows without focus.
  - `Selection.refresh` treats stamp 0 as "hidden", not "changed".
- **Per-screen scale.**
  - `wl_compositor` is now v6. Every surface gets `preferred_buffer_scale` (`Surface.preferScale`).
  - Each window's activity reports its own screen's scale (`linuxScale` in `DesktopMode.kt`) through `WindowManager.setScale`.
  - The renderer, `configure` and touch input use `scaleOf(window)`. Windows without an activity (home tiles) use `wl_output`'s scale.
- **For every install.**
  - Bootstrap step `devtools-2` adds `python-pip`.
  - Bootstrap step `browser-1` (optional, last) installs `firefox`.
  - `keyboard.layout` defaults to `auto` (`KeyLayout.auto`). It follows a hardware keyboard's language tag (Android 14+), then the phone's language: Danish gives `dk`, anything else `us`. An `InputDeviceListener` in `Runtime` re-applies it when keyboards change.
- **Tests added:** `PopupRulesTest` (also covers cursor mapping), `ClipboardTest`, and `KeysTest.autoFollowsTheKeyboardThenTheLanguage`. `StyleTest` was updated for `auto`.

## Earlier in the same effort (built and passed CI)

- DeX and desktop input fixes:
  - Right-click works as a long press in launcher screens.
  - Esc acts as Back.
  - Page Up/Down, Home/End and the arrow keys scroll.
  - The mouse's back and forward buttons reach Linux.
  - Horizontal scrolling.
- Window behavior:
  - Linux windows open at 1920x1080.
  - Each window has its own task with its app's icon in the DeX taskbar.
  - Apps can go full screen and minimize.
  - The Super key goes to DeX, not to Linux.
- Linux apps can be pinned to One UI's home screen and the DeX app list.
- The Danish keyboard layout (`wayland/Keys.kt`, `linux/KeymapFiles.kt`), with Right Alt (AltGr) as Level 3.
- GPU acceleration on Adreno:
  - Turnip (kgsl backend) for Vulkan, zink for OpenGL, `MESA_VK_WSI_DEBUG=sw`.
  - It is turned on automatically (`linux/Gpu.kt`) and offered in the setup screen.
  - The driver is built by `.github/workflows/turnip.yml` and published in the public repo `bhupas/pilot-os-drivers`, release `turnip-kgsl-mesa-26.3.1`.
  - Verified on a Galaxy S23 Ultra (Adreno 740): vkcube runs at about 57 FPS.

## Next

1. **Make `d2917e9` and `957e19d` compile.** See the Status section above.
2. **Test on a device**, in DeX and on the phone:
   - Phone storage, and the battery row.
   - Cursor shapes: GTK 4, Firefox, foot.
   - Menus near the window edges.
   - A GTK file dialog, which should open centered.
   - Copying an image from Firefox to an Android app, and a photo from Gallery into Linux.
   - A window on the DeX monitor next to one on the phone.
3. **Item 7, faster GPU frames: researched; branch `gpu-frames` ships the OpenGL part.**
   - **Today's path:** a Turnip frame goes through Mesa's sw WSI into `wl_shm`. `storeCopy` (`cpp/wlbridge.c`) swizzles it into a store, and `windowBlit` copies that into a CPU-locked `ANativeWindow`. That's three copies.
   - **Windowed OpenGL was black in GPU mode** (Firefox's hardware WebRender, Qt Quick, SDL, mpv). Arch's EGL can't use its DRM path here, falls back to its software loader, and zink only presents through kopper. `gpu-frames` ships upstream's patched Mesa (`scripts/mesa`), which keeps zink on kopper, so those apps draw on the GPU and present through Vulkan's `wl_shm` copy.
   - **Chromium and Electron (VS Code) can't composite or raster on the GPU here, whatever the flags.** On Ozone Wayland the GPU process needs a GBM render node (none on Android) for its output surface; the `wl_shm` readback surface is only for SwiftShader; `--in-process-gpu` hands ANGLE a GBM platform; Vulkan needs dmabuf. They fall back to software compositing, and GPU raster needs GPU compositing. WebGL still runs on zink. Getting further needs a patched Chromium.
   - **Zero copy:** Turnip kgsl can export dmabufs (dma-heap), but Android has no public way to import one (no AHardwareBuffer from an fd; Adreno's EGL and Vulkan aren't known to offer the dma_buf import extensions: check `adb shell dumpsys SurfaceFlinger | grep -i dma_buf` and `adb shell cmd gpu vkjson | grep -i dma_buf`), and kgsl puts no implicit fences on dmabufs. The only real zero-copy design is the reverse: the launcher allocates AHardwareBuffers and a guest WSI layer renders into them. That's a project, not a step.
   - **The store-copy cut** saves one memcpy of the damaged area per commit (about 1 ms for a full 1080p frame) and the store's memory, but holds the client's buffer until vsync. vkcube's 57 fps is our 60 fps cap, not the copies. Measure CPU on a big GPU window before doing it.
   - **Only on a branch, measured on a device, before `main`.** A broken renderer blanks every Linux window for everyone.
4. Optional: a settings UI for `keyboard.layout`. It's only in `style.toml` now. Add more layouts to `KeyLayout`.

## Working environment (the maintainer's phone)

- **The agent's machine.**
  - The agent may run inside Linux on the phone itself, as user `alarm`, with the repo at `~/code/pilot-os`.
  - That Linux has no JDK and no Android SDK, so it can't build.
  - sudo needs the maintainer's password: ask them to run `pacman`.
- **Signing.** The installed app is `dev.pilot_os.debug`, signed with the debug keystore of the maintainer's other computer. Builds go there: `git pull && ./gradlew :app:installDebug`. Building on the phone would need that `debug.keystore` copied over, plus `jdk-openjdk` and the SDK.
- **Moving repos.** Don't `mv` git repos in this Linux: proot fakes hard links, and a moved repo gets corrupted. Clone again instead.
- **GitHub.** gh's login lives in `/root/.config/gh`, so use `GH_CONFIG_DIR=/root/.config/gh gh ...`. Git's credential helper is already set up for it.
- **Driving the phone.** The `android` command inside Linux drives the phone: screenshots, taps, typing, opening apps and settings.
- **Commits and CI.**
  - The maintainer wants commits pushed straight to `main`.
  - Follow the commit style in AGENTS.md.
  - Ask before waiting on CI: the maintainer asked once not to.
