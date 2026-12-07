# Handover

The state of the work to make Pilot OS work like a computer (DeX, tablets,
desktop use). Written for the next coding agent: read this after
[AGENTS.md](AGENTS.md), then pick up at "Next".

Last updated 2026-12-07, at commit `957e19d` on `main`.

## Status: nothing since 0ca2774 has been compiled

The last commit known to compile and pass CI is `0ca2774` ("GPU
acceleration on by default"). The maintainer asked to push to `main`
without waiting for CI. These two commits were never built or tested:

- `d2917e9` Make Linux on the phone work more like a computer
- `957e19d` Give every install pip, Firefox and a keyboard layout that fits

**Do this first:** check them. Run
`gh run list --workflow ci --limit 3`, or run
`./gradlew :owl:test :app:testDebugUnitTest` on a machine with a JDK.
Fix any compile errors before anything else. They are most likely in:

- `wayland/Clipboard.kt` (largely rewritten)
- `wayland/XdgShell.kt` (`PopupRules` extracted)
- `ui/LinuxScreen.kt`
- `Runtime.kt`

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
3. **Item 7, faster GPU frames: not started, on purpose.**
   - **Today's path:** a Turnip frame goes through Mesa's sw WSI into `wl_shm`. `storeCopy` (`cpp/wlbridge.c`) swizzles it into a store, and `windowBlit` copies that into a CPU-locked `ANativeWindow`. That's three copies.
   - **Zero copy would need two things:**
     - `zwp_linux_dmabuf_v1` in the compositor, with Turnip kgsl exporting dmabufs.
     - The renderer importing them on the GPU.
   - **Android offers apps no public way to import a dmabuf:** no AHardwareBuffer-from-fd, and `EGL_EXT_image_dma_buf_import` is not known to exist on Adreno.
   - **A cheaper first step:** cut the store copy (shm straight into the window buffer), measured with vkcube.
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
