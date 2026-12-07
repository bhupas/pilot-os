# Third-party material

The MIT license in [LICENSE](LICENSE) covers Pilot OS's own code and artwork.
It does not cover the files below, which stay under their owners' terms.

Pilot OS is based on [Omalauncher](https://github.com/SimonSchubert/omalauncher)
(MIT, © Simon Schubert and contributors).

## Coding agent logos

`art/icons/agent-*.svg`, and the PNGs rendered from them in
`app/src/main/assets/icons/agent-*.png` and `app/src/main/res/drawable-nodpi/agent_*.png`.

The marks are trademarks of their owners. They are used only to identify each
agent in the launcher, which is not affiliated with or endorsed by any of them.

| File | Mark | Owner | Source of the drawing |
|---|---|---|---|
| `agent-claude` | Claude | Anthropic | [simple-icons](https://github.com/simple-icons/simple-icons) (CC0-1.0) |
| `agent-codex` | OpenAI | OpenAI | simple-icons (CC0-1.0) |
| `agent-copilot` | GitHub Copilot | GitHub | simple-icons (CC0-1.0) |
| `agent-cursor-agent` | Cursor | Anysphere | simple-icons (CC0-1.0) |
| `agent-agy` | Antigravity | Google | [@lobehub/icons](https://github.com/lobehub/lobe-icons) (MIT) |
| `agent-grok` | Grok | xAI | @lobehub/icons (MIT) |
| `agent-opencode` | opencode | opencode | @lobehub/icons (MIT) |
| `agent-pi` | Pi | pi.dev | drawn for Omalauncher, a π in the colors of Pi's mark |
| `agent-crush` | Crush | Charm | redrawn from Charm's logo |

## Fonts

`app/src/main/res/font/google_sans_flex.ttf`: Google's
[Google Sans Flex](https://github.com/googlefonts/googlesans-flex), the variable font from
[Google Fonts](https://github.com/google/fonts/tree/main/ofl/googlesansflex), SIL OFL 1.1. Cut down with
fontTools to the two axes Pilot OS uses, weight and roundness (optical size, width and slant fixed at
their defaults), which takes it from 3.9 MB to 0.3 MB.

`app/src/main/assets/webapp-template/`: the components of [shadcn/ui](https://ui.shadcn.com)
(Copyright (c) 2023 shadcn, MIT), as its CLI writes them for a Vite project, restyled for phones.
Its packages (React, Radix UI, Tailwind CSS, Lucide and the rest) are installed in Linux by npm,
not shipped.

`app/src/main/res/font/adwaita_mono.ttf`: GNOME's
[Adwaita Fonts](https://gitlab.gnome.org/GNOME/adwaita-fonts) 51.0, Adwaita Mono (Iosevka),
SIL OFL 1.1. Subset with fontTools to Latin, Greek, Cyrillic, punctuation, arrows, math, box drawing and
block elements (1.4 MB to 0.3 MB); other characters fall back to Android's fonts.

`app/src/main/res/font/nerd_symbols.ttf`: symbols from
[Nerd Fonts](https://www.nerdfonts.com) (MIT), [Weather Icons](https://erikflowers.github.io/weather-icons/)
(SIL OFL 1.1) and [Material Design Icons](https://pictogrammers.com/library/mdi/) (Apache-2.0).

## Omarchy themes

`app/src/main/assets/themes/*.toml` and `app/src/main/assets/theme-backgrounds.txt`
come from [Omarchy](https://github.com/omacom/omarchy), MIT, Copyright (c) David Heinemeier Hansson.
Pilot OS is not affiliated with Omarchy.

## Mesa

`app/src/main/assets/mesa-zink/mesa-zink.tar.xz`: [Mesa](https://mesa3d.org) 26.2.4 with
the patches in `scripts/mesa/`, built by `scripts/mesa/build-aarch64.sh` (Omalauncher's build).
Mesa is mostly MIT, with other files under the permissive licenses in its `licenses/` directory.
The archive also carries [wayland-protocols](https://gitlab.freedesktop.org/wayland/wayland-protocols) (MIT).
It is installed into the Linux guest when GPU acceleration is turned on.

## Bundled at build time

`scripts/fetch-proot.sh` downloads pinned versions of Termux's builds of PRoot (GPL-2.0),
talloc (LGPL-3.0) and libandroid-shmem (BSD-3-Clause); they are not in this
repository. The app lists every component it ships, with its license, under
settings › licenses (`ui/LicensesScreen.kt`, texts in `app/src/main/assets/licenses/`).
