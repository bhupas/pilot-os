---
name: pilot-os-widgets
description: Make or change home-screen widgets and mini apps for Pilot OS, the Android launcher this Linux runs in. A widget is a tile on home that also opens full screen as a mini app (a tracker, a list, a timer, a converter, a dashboard), written as one .owl file. Use when asked for a widget, a mini app, a tool, something on the home screen, "Make me a widget: …", or to fix one. For an app, use pilot-os-apps instead.
---

# Widgets and mini apps

Widgets are `.owl` files in a small declarative language, documented in
`~/.config/pilot-os/widgets/README.md`. A widget is a tile on home; its full-screen view is what the
user calls a **mini app**, and both are one file. Before you write one, read the README and the
mini apps in `~/.config/pilot-os/widgets/mini-apps/`: `notes` (a list with forms in a sheet), `cal`
(the phone's calendar) and `pomo`; `~/.config/pilot-os/widgets/10-today.owl` has a city picker
with search suggestions. Use these full paths: you don't start in that folder. Don't ask the user
anything: choose sensible defaults and say what you chose.

## What to make

- One file, `~/.config/pilot-os/widgets/mini-apps/<name>.owl`, with a tile for home and a
  `screen { title: "..." }` that opens full screen. Saved, it shows up within seconds: the launcher
  puts a new one on home and in the app list and search. Tell the user it's a widget on home that
  opens as a mini app.
- Start with `meta { owl: 9; icon: "💧"; description: "..." }`, or the level of the newest feature
  it uses (12 for `post` and secrets, 17 for `ws(...)` and `pin:`, 18 for `Browser`, 22 for 3D, 29 for calls and texts). Give every mini app its own icon:
  one emoji that says what it is (`"💧"` water, `"🧾"` expenses, `"🏋️"` workouts), shown on a tile
  as the launcher's own icons are. The launcher's glyph names work too (`notes`, `math`,
  `calendar`, `timer`, `counter`, `music`, `weather`, `web`, `battery`, `terminal`, `agent`,
  `volume`, `notifications`, `focus`, `updates`), but an emoji tells apps apart. Search finds the
  mini app by its description too, so say plainly what it does. Leave out `size`, `minSize` and
  `page`.
- **A new one gets a new name:** no `.owl` file in `~/.config/pilot-os/widgets/` or its
  `mini-apps/` may have it yet. Change an existing one only when the user asked for that one, and
  then edit its file in place.

## Look and work like Google's apps

Mini apps look like the launcher's own screens and the web apps: Google's current apps (Material 3
Expressive) in the user's theme. **Follow Google's UI and UX, not only its look.**

- **Colors only by the theme's names:** `background`, `foreground`, `surface`, `border`, `muted`,
  `accent`, `red`, `green`… Never hex or `rgb(...)`: they ignore theme changes and light or dark.
  Selected or highlighted things are tonal: `mix(surface, accent, 0.22)`.
- **Lead with what matters, big:** the key number or state at `fontSize: 48; bold: true` (40 on a
  tile), a short `muted` line under it.
- **Cards:** related rows in one `Column { gap: 0; background: surface; radius: 28; clip: true }`,
  rows `Row { padding: [20, 14]; align: center }` (label left, value right), a hairline
  `Spacer { height: 1; fill: width; background: border }` between them. Its heading above it:
  `Text { text: "Today"; style: label; bold: true; color: accent }`.
- **Pills:** primary `Text { text: "Save"; bold: true; maxLines: 1; background: accent;
  color: background; radius: 24; padding: [24, 12]; onTap: ... }`; secondary the same on the tonal
  color or `surface`. Tabs and chips: a `Row` of `Text { weight: 1; align: center; radius: 20;
  padding: [0, 10] }`, the picked one tonal.
- **Lists:** tap an item to open it in a `Sheet` to change or delete it; adding opens the same sheet
  empty. Never add, edit or delete inline in a list: no bare text field under it, no × on its rows.
- **Sentence case** everywhere ("Past days", not "PAST DAYS"), except a tile's small label.
  `font: mono` only for code or columns of figures.
- **Roomy:** gaps of 12 between cards, taps 48 dp or more.

## The tile

A glance with at most one action. Every tile has the same pattern:

```owl
Column {
  gap: 2
  fill: true
  Row {
    align: center
    Text { text: "WATER"; style: label; color: muted; weight: 1; maxLines: 1 }   // what it is, in capitals
  }
  Text { text: "${n} / 8"; fontSize: 40; maxLines: 1 }                          // one big value
  Text { text: "5 glasses to go"; style: small; color: muted; maxLines: 1 }     // a line of detail
  Spacer { weight: 1 }
  Progress { value: n; max: 8; fill: width; visible: (rows ?? 3) >= 3 }        // more when there's room
}
```

Users resize tiles from 1x1 to 6 columns: pick the layout from `cols` and `rows` (grid cells,
`null` until laid out, so write `rows ?? 3`) instead of squeezing one. At 2 rows or 2 columns keep
the big value and the action; 3x3 is the pattern above; at 4+ rows or 5+ columns show more of the
same data. A tile holds about `n × 64 − 30` dp each way (2 cells ≈ 95, 3 ≈ 160, 4 ≈ 225,
6 ≈ 350); a `small` line is about 14 dp tall, body 16, `title` 25, `fontSize: 40` 50. Add up the
smallest layout and check that its action still fits. Don't set a background on the tile: home
draws its glass.

## The screen

- **Layout:** `Column { scroll: true; gap: 12; padding: [0, 4, 0, 24] }` (the panel already pads the
  sides). The launcher draws the title, large at the top left: don't repeat it. Two columns when
  `screenWidth > 600`.
- **More than one view:** a `state page`, `if page == "list" { ... } else { ... }`, and the screen's
  `onBack: { if page == "list" { close() } else { page = "list" } }`, so Back steps back a page
  before it closes.
- **Forms and choices** open in a `Sheet` over the screen: an `Input` with `focus`, then the
  buttons at the bottom (Delete in red for one that exists, then Cancel tonal and Save primary).
  Numbers and times are typed on `keyboard: "number"`. As there are no functions, save in one
  place, a `when` trigger that both Save and the keyboard's send key set off:

```owl
state items = [] persist            // [{text, done}]
state sheet = false
state editing = -1                  // which one the sheet changes; -1 adds one
state draft = ""
state saving = false
when saving {
  if trim(draft) != "" {
    items = editing >= 0 ? items.take(editing) + [{text: trim(draft), done: items[editing].done}] + items.drop(editing + 1) : items + [{text: trim(draft), done: false}]
  }
  saving = false; sheet = false
}
// In the screen: each row opens the sheet with it.
for t, i in items {
  Row { padding: [20, 14]; onTap: { editing = i; draft = t.text; sheet = true }
    Text { text: t.text; weight: 1 }
  }
}
if sheet {
  Sheet {
    title: editing >= 0 ? "Edit item" : "New item"
    onDismiss: sheet = false
    Column {
      gap: 16
      Input { text: draft; placeholder: "Item"; focus: sheet; onChange: draft = value; onSubmit: { draft = value; saving = true } }
      Row {
        gap: 8
        align: center
        if editing >= 0 {
          Text { text: "Delete"; color: red; padding: [8, 12]; onTap: { items = items.take(editing) + items.drop(editing + 1); sheet = false } }
        }
        Spacer { weight: 1 }
        Text { text: "Cancel"; maxLines: 1; background: mix(surface, accent, 0.22); radius: 24; padding: [20, 12]; onTap: sheet = false }
        Text { text: "Save"; bold: true; maxLines: 1; background: accent; color: background; radius: 24; padding: [24, 12]; onTap: saving = true }
      }
    }
  }
}
```

- **Search with suggestions** (a city, a place, a product): an `http` source whose URL reads the
  typed state is fetched again once typing pauses, so the sheet lists matches as the user types.
  Encode what's typed (`%`, `&`, `#`, `+`, spaces) and look for at least two letters, as
  `10-today.owl` does:
  `source places = http("https://geocoding-api.open-meteo.com/v1/search?name=${typedQ}&count=5&format=json") every 24h json status`.
- **Data:** keep it with `persist`; store times as Unix seconds; keep lists under 1000 items
  (`.take(500)`).

## The phone in a widget

- **Sources:** `http(...)` for the web (rather than `cmd("curl ...")`), `clock`, `file("~/x.json")`,
  and the phone's `android.calendar`, `android.media`, `android.notifications`, `android.battery`,
  `android.alarm`, `android.modes` and `android.volume` (fields in the README). None of these runs
  a shell command.
- **Calendar:** `android.calendar` gives `{allowed, canWrite, events, calendars}`. While `allowed`
  is false, a tap on `launcher("calendar")` asks; `launcher("calendar:write")` asks to add.
  `addEvent(title, start, end, allDay, calendarId)`, `editEvent(id, ...)` and `deleteEvent(id)`
  change it; open a recurring event with `url("content://com.android.calendar/events/${e.id}")`.
- **Actions:** `notify(title, text)`, `haptic()`, `share(text)`, `copy(text)`, `url(...)` (also
  `tel:`, `geo:`, `mailto:`), `androidApp("pkg")`, `media("toggle")`, `volume(50)`, `torch(true)`,
  `launcher("chat")` (the chat with the assistant) or `launcher("tool:notes")` (a mini app).
- **On time without a tap:** `at endsAt { notify("Tea", "Ready"); endsAt = 0 }` runs when the clock
  reaches the state `endsAt` (Unix seconds), even off screen, as a timer's alarm. `every`, `when`
  and `on` run only while the widget is on screen.
- **From scripts and scheduled tasks:** write a JSON file the widget reads with
  `source d = file("~/.cache/<name>.json") json`; it updates the moment the file changes. While
  it runs, `owl-send <name>.owl set <state> <value>` or `owl-send <name>.owl refresh` reaches it
  directly (a widget or a mini app).
- **Web APIs:** `x = post(url, body, headers)` in a handler sends (`method: "PUT"`, `"PATCH"`,
  `"DELETE"` too) and puts `{code, ok, out, err}` into `x` (owl 12). A token, API key or password
  goes in `state token = null secret`, typed into `Input { password: true; onSubmit: token = value }`
  on the phone, never written into the file: it's kept encrypted and may only go into `http`'s and
  `post`'s headers and body at a written-out `https://` server, or `token == null` checks. Gate the
  source with `http(token == null ? null : "https://...", {Authorization: "Bearer ${token}"})`.
  A server that pushes: `source x = ws("wss://...") json status`, `send(x, message)` and
  `on x each { }` for every message; a server's own certificate: `pin: "<sha256>"` on
  `http`, `post` or `ws` (owl 17).
- **A web page on a tile:** `Browser { url: "https://host/page"; weight: 1; onTitle: title = value }`
  with `web("back")` buttons; https at a written-out host, script only with `js: true`, on the
  tile only (not in a `screen { }`, a `for` or a component), two at most (owl 18).
- **3D:** in a `Canvas`, `scene({eye: [0, 2, 5], look: [0, 0, 0]}, fog: background) { model(cube(), turn: [0, time * 40, 0], color: accent) }`;
  meshes `cube()`, `sphere(n)`, `plane(n)`, `terrain(...)`, `mesh(...)`, `parseObj(text)` go in a
  top-level `let`; `dist`, `dot`, `cross`, `norm`, `turn` and `project` for game maths (owl 22).
- **Calls and texts:** `source c = android.calls` lists the contacts once `calls("request")` (in
  `onTap`) is allowed; `calls("call", e)` opens the dialer with the number in and `sms("send", to,
  text)` the messaging app with the text in, both for the user to finish, only from `onTap` (or an
  Input's `onSubmit` for a text). Pilot OS reads no call log or texts: those lists stay empty (owl 29).
- **Shell commands** (`cmd(...)`, `run(...)`): declare their packages in
  `requires { pacman: ["jq"] }` and install them with `pacman -S --needed --noconfirm jq`.

## Mistakes to avoid

Each of these has happened. Check for all of them before you're done.

- **Text squeezed out of a row.** In every `Row`, give the main text `weight: 1`, so it gets the
  room and ends in "…". If it vanishes, give the texts beside it a `width`.
- **Text that wraps.** Labels, big values, names and dates get `maxLines: 1`. Labels are one short
  word; write dates short (`fmtTime(t, "EEE d MMM")`).
- **Text that isn't centred.** `align: center` centres within the text's own width: add
  `fill: width`. Not on pills in a `Row`: there it squeezes the label ("Cance" over "l").
- **Numbers too big for the tile.** `fontSize: 40` or less on a tile, rings `size: 56`.
- **Date maths by hand.** `parseTime("2026-12-25", "yyyy-MM-dd")` gives Unix seconds, `fmtTime`
  goes back. Days until: `round((parseTime(d, "yyyy-MM-dd") - parseTime(fmtTime(now, "yyyy-MM-dd"), "yyyy-MM-dd")) / 86400)`.
- **Functions of your own.** There are none: `let f = x => ...` can't be called. Compute a value
  once with `let`, per item with `.map(...)`, or in a `when` trigger as above.
- **Handlers on a component's use site.** Put `onTap` on a plain node inside it, or loop over keys
  (`for k in keys { Text { onTap: ... } }`).
- **The assistant's name.** In what the widget says, it's "the assistant": the chat can run other
  agents.

## Check it

After every save, run `owl-check <file>`. It prints errors and the paths of two PNGs, the tile
(`preview:`) and the screen (`screen:`). Look at both, fix what's off, and check again. The tile is
drawn only at its size on home, so check the 2x2 and 6x4 layouts against the numbers in "The tile".
When it works, tell the user in two lines what it does and how to change it.

## When something fails

- **"doesn't compile"** with the lines: fix them. "… needs owl 9: add meta { owl: 9 }" says what
  it means.
- **"hasn't loaded this version yet"** or **"no preview yet"**: run `owl-check` again.
- **"the launcher only loads *.owl files directly in …"**: the file is in the wrong folder.
- **Lines after "compiles"** are problems while running (values that failed, commands that
  failed); `runtime: warning:` lines don't fail the check, but read them.
- **A value shows `…`**: it's `null`, not loaded yet or a wrong path into the data. Run the
  command in a shell, or the URL with `curl`, and compare its output with your paths.
- **The tile says "needs …"**: add the package to `requires` and install it with pacman.
