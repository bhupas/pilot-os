# Omalauncher design

One look for everything on the phone: the launcher's own screens (settings, store, chat), widgets
on home and their full screens, and the apps agents make. It follows Google's current apps
(Material 3 Expressive), drawn in the colors of the theme the user picked, so changing the theme
changes all of it.

Where it lives:

- **Launcher (Compose):** `ui/Theme.kt` (`Palette`, `Mono`, `TextSize`) and the shared pieces in
  `ui/Components.kt` (`OverlayPanel`, `ActionButton`, `IconButton`), `ui/SettingsScreen.kt`
  (`Group`, `GroupTitle`, `GroupCard`, `groupedRow` for lists in a `LazyColumn`, `NavRow`, `SwitchRow`,
  `Switch`), `ui/Setup.kt` (`PrimaryButton`) and `ui/TileSheet.kt` (`TileSheet`, `SheetOption`).
- **Widgets (owl):** theme color names in `.owl` files; the rules agents follow are in
  `assets/skills/omalauncher-widgets.md` ("Look and feel", "The screen").
- **Web apps:** built with shadcn/ui (React + Tailwind) from the template in
  `assets/webapp-template/` (`omalauncher-new-app`); `WebAppActivity.kt` serves the palette as
  shadcn's variables in `/omalauncher-theme.css` (`themeCss()`). The rules agents follow are in
  `assets/skills/omalauncher-apps.md` ("Look and feel"). Apps made before use `/omalauncher.css`
  (`APP_CSS`).

Change a rule here first, then in those three places.

## Color

Only these, all from the launcher's palette, never a hard-coded hex:

| Token | What it is | Compose | owl | shadcn (apps) |
|---|---|---|---|---|
| background | the page | `Palette.background` | `background` | `--background` |
| surface | cards, bars, fields | `Palette.surface` | `surface` | `--card`, `--popover`, `--muted` |
| foreground | text, icons | `Palette.foreground` | `foreground` | `--foreground` |
| muted | secondary text | `Palette.muted` | `muted` | `--muted-foreground` |
| border | hairlines between rows | `Palette.border` | `border` | `--border`, `--input` |
| accent | the theme's accent: the main action, section headings, links | `Palette.accent` | `accent` | `--primary`, `--ring` |
| on accent | text on the accent | `Palette.background` | `background` | `--primary-foreground` |
| tonal | the accent tinted into the surface: selected or highlighted things, secondary buttons | `Palette.tonal` | `mix(surface, accent, 0.22)` | `--secondary`, `--accent` |
| red, green | destructive, success | `Palette.red`, `Palette.green` | `red`, `green` | `--destructive`, `--chart-2` |

The accent is for one thing per screen to stand out (the main action) plus section headings.
Selected states are tonal, not the full accent; the one exception is a picker of previews drawn in
their own colors (theme swatches, wallpapers, home styles), which rings the picked one in the accent.
When a theme's accent is a grey (monochrome themes such as Vantablack), the main action is filled with
the foreground instead (`Palette.primary`), so it doesn't read as disabled. Status text (working,
installed, loading) is muted, green for done and red for failed, never the accent.

## Type

Google Sans Flex throughout, as Google's apps (bundled, SIL OFL; Adwaita Mono only for code,
terminals and columns of figures).

| Role | Size | Weight | Use |
|---|---|---|---|
| Display | 48 | bold | the key number or state on a screen |
| Headline | 30 | bold | a page's title, top left |
| Title | 18–22 | semibold | a sheet's or dialog's title |
| Body | 16 | regular | rows, messages, paragraphs |
| Label | 14 | semibold, accent | section headings, sentence case |
| Small | 13 | regular, muted | the line under a row's title, captions |

Sentence case everywhere ("Past chats", not "Past Chats" or "PAST CHATS"), except the small label
at the top of a home tile, which stays in capitals as all tiles have it. Names keep the case their
owners give them: themes ("Tokyo Night"), apps ("eBay"), Linux, GitHub, AUR.

## Shape and space

- Cards and grouped lists: 28 corner radius, no border; rows inside 56–64 tall with hairline
  dividers.
- Buttons: pills (fully rounded), at least 48 tall. The floating + is a rounded square (20).
- Sheets: 28 at the top corners. Chips: 12. Fields: 16.
- 16 at the sides of a page, 12 between cards, 24 above a section heading.
- Everything tappable is at least 48 × 48.

## Components

- **Page:** the title large at the top left under a bar holding back (left) and at most one
  action (right). Content scrolls under it.
- **Section:** a label heading (accent, sentence case) above a card.
- **Grouped list:** rows in one rounded card: an optional icon in a soft circle, the title, a muted
  line under it, and at the end a value, a switch or a chevron.
- **Buttons:** primary (`PrimaryButton`: accent fill, on-accent text) for the one main action;
  tonal (`ActionButton`) for the rest; text buttons (accent, semibold) for small actions in rows
  ("Show details"). All 48 tall; a dialog's or bar's buttons put Cancel first and the action last.
- **Floating +:** the main "add" or "new", bottom right, rounded square in the accent.
- **Navigation:** 2 to 5 sections in a bottom bar, the active icon on a tonal pill; a choice of
  views as tabs (the picked one tonal); filters as chips.
- **Switch:** Material's: off is an outlined track with a small muted knob, on is the accent track
  with a large knob.
- **Sheet:** options and small forms slide up from the bottom, never a centered desktop dialog
  for anything but a yes/no. A long press opens one, as stock launchers do: on empty home,
  Wallpaper & style, Widgets, Make a widget, Pages and Settings; on a tile or app, its actions,
  destructive ones last in red.
- **Pickers of looks** (themes, wallpapers): large preview cards two to a row, the picked one ringed
  in the accent, its name under it; tabs split what's picked one after another (Theme, then
  Wallpaper), and a pick moves on to the next tab.
- **Toast:** a short dark message near the bottom for "Saved", "Deleted".
- **Empty state:** centered, muted, one sentence and one action.
- **Steps (setup):** one step per page; at the bottom a dot per page on a line of its own, then Back
  (a text button) at the start and the step's main action (primary) at the end, so large text never
  squeezes them together. Progress is a segmented bar, a step's label once, and its figures (sizes,
  time left) on a muted line; the raw log waits behind "Show details" in a rounded mono card.

## Surfaces

- **Settings and the launcher's other pages** (store, agents, packages, Linux): page + sections +
  grouped lists + switches, as above.
- **Chat:** laid out as Gemini's, with no page title (it belongs to search) and no model name: a
  menu (left) opening a side sheet with new chat, the recent chats, the chat's pages and the
  account, and new chat (right); before the first message a large "Hello, name" in the accent and
  suggestion chips; the user's messages on a tonal bubble, replies as plain text with formatting;
  tools as quiet muted lines; the input is the search bar's pill. Its pages are settings pages.
- **Home styles:** three, picked in setup and settings › home, each its own look: Pages (the clock over pages
  full of widgets, the default), Minimal (the clock, what's playing and the most used apps by name, no widgets)
  and Search (the clock and the bar alone).
- **Home:** pages exist while they hold something (an empty one appears only while a tile is
  dragged, or when added from the Pages sheet); a new widget goes on the page showing, else the
  next with room. While Linux sets up, a card on top of every page shows the step, a bar, what's
  happening and, if it stopped, why and "Try again". The glance card above search swipes (dots
  inside it say so) and brings music up when it starts.
- **Home tiles:** the small capitals label, then one big value and a muted line, maybe one bar.
- **Product voice:** this is an agentic OS: you make widgets and apps by asking, and the assistant
  does things on the phone for you. Lead with making, asking and phone control, never assume
  which assistant it is.
- **Widget screens:** the same page, cards, lists, buttons and navigation as settings.
- **Web apps:** shadcn/ui's components in the theme's colours (above) and font; a large title top
  left, cards, a floating + for the main action, sections in a bottom bar.

## Words

Plain, short, friendly; say what happens ("Sign in to Claude Code to keep chatting"), not how
("OAuth token revoked"). No jargon on first-run screens (no proot, pacman, MCP). Name the agent
by its name, never assume it's Claude.

## Motion

Quick and quiet: things slide up from the bottom and fade, buttons dip slightly when pressed,
nothing bounces for show. Respect the system's reduced-motion setting.
