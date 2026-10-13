<p align="center"><img src="art/app-icon.svg" width="112" alt="Pilot OS icon"></p>

<h1 align="center">Pilot OS</h1>

<p align="center">An Android home screen you shape by asking.</p>

Pilot OS is a search-first home screen with an AI agent built in. Ask it for a widget, a mini
app or a web app, and it makes one and puts it on your home screen. A real Arch Linux runs
inside the app, without root, and the launcher is its Wayland compositor, so Linux apps open as
their own Android apps. Widgets are written in OWL, a small declarative language that agents and
people can both edit on the phone.

Pilot OS is based on [Omalauncher](https://github.com/SimonSchubert/omalauncher) by Simon
Schubert, and keeps Omarchy's themes.

## Screenshots

![Pilot OS: home with At a Glance, the app list, search with each result's type, the chat and the Widget Store](art/screenshots.png)

Home with its widgets and At a Glance, the app list, search tagging what each result is, the
agent's chat, and the Widget Store. `scripts/render-screenshots.sh` makes this and the Play
screenshots from the captures in `store/screenshots/raw/`.

## Features

**Make things by asking**

- Ask for a widget, mini app or web app in the chat, or type `/create widget` or `/create app`.
- The agent writes it, checks a picture of it, and it shows up on home and in the app list.
- Long-press a widget › Edit widget to have the agent change it.
- Works with Claude Code and Codex in the chat; OpenCode, GitHub Copilot, Crush, Cursor CLI,
  Grok, Antigravity and Pi in a terminal.

**Search first**

- One bar for apps, mini apps, web apps, widgets, sums, contacts, settings and quick toggles.
- Ranked by how well the name matches and how often and lately you open it; tolerant of typos.
- Every result says what it is: App, Mini app, Web app, Widget or Tool.
- `/` for commands; Enter opens the best match or asks the agent.

**At a Glance**

- A card above the bar with the date and your next event, what the agent is doing (with a stop
  button), the battery, music and quick toggles. What matters now comes to the front.

**A real Linux inside**

- Arch Linux ARM under proot: pacman and the AUR, Linux apps in their own windows and Recents
  cards, terminal tiles on home, a file manager, shared clipboard and audio.
- Opt-in GPU acceleration on Mali GPUs.

**Widgets and mini apps**

- OWL widgets with live data from commands, HTTP, files and the phone (battery, media,
  notifications, calendar, alarms).
- Mini apps open full screen from a tile or the app list: Cal, Math, Notes and Pomo come with it.
- A reviewed [Widget Store](https://github.com/bhupas/pilot-os-widgets), and sharing as a QR code
  or link that shows what a widget runs before you add it.

**Looks**

- All 22 Omarchy themes and their wallpapers, community themes, your own themes and pictures,
  applied to the launcher, Linux apps and Android's system colors.
- One Material 3 Expressive design for the launcher, the chat, mini apps and web apps.
- Three home styles: pages of widgets, minimal, or the search bar alone.

**Phone control** (agent build only)

- The agent can read and use the screen through Android's Accessibility API, with an overlay
  that shows what it's doing and a stop button. Taps that pay or delete wait for your OK. Builds
  for Play can't do this.

**Private**

- No account, ads, analytics or tracking. Speech is recognized by Android, and only text reaches
  Linux. AI models are only reached through the agents' own sign-ins.

## Project structure

```
app/          the Android app: Kotlin, Jetpack Compose, the JNI Wayland bridge (src/main/cpp)
  src/agent/  phone control for agents (agent and debug builds only)
owl/          the OWL widget language and the owl command line
scripts/      fetching proot and theme colors, icons, screenshots, store previews
art/          SVG masters for the app icon, feature graphic and agent logos
store/        privacy policy and screenshot frames
fastlane/     store listing text and images, upload lanes
patches/      patches applied to proot
```

## Getting started

You need:

- An arm64 phone with Android 10 or newer (or an x86_64 emulator for debug builds).
- A current JDK for Gradle and a JDK 17 for the `owl` module.
- The Android SDK (`sdk.dir` in `local.properties` or `ANDROID_HOME`), with the NDK version
  pinned in `scripts/fetch-proot.sh`.
- `bsdtar` and `shasum` for fetching proot.

```sh
./scripts/fetch-proot.sh            # once: builds proot into app/src/main/jniLibs
./gradlew :app:installDebug         # installs dev.pilot_os.debug
# make it the home app (it also asks on first run)
adb shell cmd role add-role-holder android.app.role.HOME dev.pilot_os.debug
# optional: skip the large Arch Linux ARM download on the phone
adb push ArchLinuxARM-aarch64-latest.tar.gz /sdcard/Android/data/dev.pilot_os.debug/files/
```

First run asks your name, a theme, which assistants to set up and the permissions, then opens
home while Linux installs in the background. Pilot OS installs beside Omalauncher; there is no
Play listing for it yet.

[AGENTS.md](AGENTS.md) has the details: JDK paths, the emulator, and build types (`debug`,
`release` for Play, `agent` with phone control).

## Development

```sh
./gradlew :owl:test :app:testDebugUnitTest   # unit tests, as CI runs them
./gradlew :owl:owlJar                        # owl/build/cli/owl.jar, the widget checker the store's CI uses
./gradlew --stop                             # free the Gradle daemon's memory afterwards

adb shell am start -n dev.pilot_os.debug/dev.omalauncher.MainActivity --es exec foot   # run a guest command (debug builds)
adb shell pm clear dev.pilot_os.debug                                                     # back to first-run setup
adb logcat -b crash                                                                       # crashes
```

The Kotlin package is still `dev.omalauncher`, so activity names take the full form above.

## Widget system

A widget is one `.owl` file in `~/.config/pilot-os/widgets`: its data sources, a declarative
tile and optionally a full screen. Saved files show up within a second; `owl-check <file>`
prints errors and renders the tile to a PNG. See [docs/WIDGETS.md](../docs/WIDGETS.md) and the
language reference in
[app/src/main/assets/widgets/README.md](app/src/main/assets/widgets/README.md).

## Mini apps

A mini app is an OWL app that opens full screen: a tool in `widgets/tools/`, or a widget with a
`screen { }`. Bigger apps are web apps (React + Tailwind + shadcn/ui) that open as their own
Android tasks. See [docs/MINI_APPS.md](../docs/MINI_APPS.md).

## Search

Results are ranked in tiers (exact, prefix, word starts, initials, substring, type keyword,
letters in order, one typo) with a boost for apps you use. Typing `/` lists commands. See
[docs/SEARCH.md](../docs/SEARCH.md).

## Documentation

- [docs/AI_CONTEXT.md](../docs/AI_CONTEXT.md): the starting point for AI coding agents
- [docs/ARCHITECTURE.md](../docs/ARCHITECTURE.md): components, storage, Linux, rendering, updates
- [docs/FEATURES.md](../docs/FEATURES.md): what exists, with its status
- [docs/DESIGN_SYSTEM.md](../docs/DESIGN_SYSTEM.md): color, type, motion, haptics, components
- [docs/README.md](../docs/README.md): every doc

## Roadmap

See [docs/ROADMAP.md](../docs/ROADMAP.md) for the phases ahead and
[docs/AGENDA.md](../docs/AGENDA.md) for what's being worked on now.

## Contributing

See [docs/CONTRIBUTING.md](../docs/CONTRIBUTING.md) for conventions and upgrade safety, and
[AGENTS.md](AGENTS.md) for building and syncing with upstream.

## License and credits

MIT, see [LICENSE](LICENSE). Pilot OS is based on
[Omalauncher](https://github.com/SimonSchubert/omalauncher), © Simon Schubert and contributors.

Omarchy's theme colors and wallpapers come from [Omarchy](https://github.com/omacom/omarchy)
(MIT, © David Heinemeier Hansson). The coding agents' logos, the fonts and other third-party
material are listed with their sources and licenses in [THIRD_PARTY.md](THIRD_PARTY.md).

The app ships proot (GPL-2.0, built from Termux's source with
[these patches](https://github.com/SimonSchubert/omalauncher/tree/main/patches/proot)), talloc
(LGPL-3.0) and libandroid-shmem (BSD-3-Clause). Each is listed in the app under settings ›
about › licenses, with a link to its source.

Pilot OS is an independent project. It is not affiliated with or endorsed by Omarchy, Arch
Linux, or the makers of the coding agents it installs.
