# Home-screen widgets

Each `*.owl` file in this folder is a widget on the Android home screen,
written in OWL, a small declarative language in the spirit of QML. Save a file
and it appears within a second. Then run `owl-check <file>`:

```
$ owl-check 50-memory.owl
50-memory.owl: compiles
  preview: ~/.config/pilot-os/widgets/.preview/50-memory.owl.png (3x4 cells, 528x712 px, with live data); look at it to check the layout
```

A widget with a `screen { }` (see Screens) gets a second picture, of the screen as it opens.

It waits until the launcher has loaded the file as saved, prints compile errors
and problems found while running, and exits 1 if there are any. The preview is
the tile as it looks on the home screen, at its size there, after its sources
have loaded: open it to see whether text fits and the layout works, since you
can't see the phone. Terminal tiles aren't previewed. Errors also go to
`.errors/<file>.txt`, and the tile shows them.

Widgets sit on a 6-column grid of roughly square cells (a phone has about 12
rows), bordered like Omarchy windows and colored by the current
theme. Users move and resize them on the phone.

`examples/` holds more widgets (clocks, system stats, processes, shaders, ...).
They aren't on the home screen; read them for patterns, or move one up into
this folder to add it.

```owl
widget "memory" {
  page: 1                 // home page, 1-based
  order: 2                // placement order on the page (lower = placed first)
  size: 3x4               // preferred size in grid cells: columns x rows
  minSize: 2x3            // users can't shrink it below this

  source mem = cmd("free -b | awk '/Mem:/ {print $2, $3}'") every 5s
  let used = num(words(mem)[1])
  let total = num(words(mem)[0])
  let pct = total ? used / total * 100 : null
  let hist = history(pct, 40)

  onTap: terminal("btop")

  Column {
    Text { text: "memory"; style: muted }
    Text { text: "${round(pct)}%"; style: title; color: pct > 85 ? red : foreground }
    Progress { value: pct; animate value: spring() }
    Sparkline { values: hist; min: 0; max: 100; area: true; fill: width; weight: 1 }
  }
}
```

Every property is a live expression: when a source updates, only the parts
that read it redraw. Properties are separated by newlines or `;`.

## Declarations (top of the widget)

| declaration | meaning |
|---|---|
| `source x = cmd("...") every 5s` | runs a bash command in this Arch system; `x` is its output (stdout, trimmed). Add `json` to parse JSON output, `timeout 30s` to allow more than 10 s, `status` to get `{out, err, code, ok}` instead (see below), `optional` to let the widget work without Linux (see Without Linux). Output stops at 4 MB, and a command still writing then fails. Default interval: 60 s |
| `source x = stream("...")` | a long-running command; every line it prints becomes the new value. Add `json` for JSON lines. At most 4 different streams run at once |
| `source x = http("https://...") every 10m` | an HTTP GET from Android, no curl or shell needed. Takes `json`, `timeout` and `status` like cmd (with `status`, `code` is the HTTP status and `ok` means 2xx), and optionally headers: `http(url, {Accept: "application/json"})`; `pin:` trusts a server's own certificate (see Web APIs, owl 17). The response is capped at 1 MB and the interval at 5 s or more. A URL built from state is fetched again as soon as that state changes (once typing pauses), so a search box can drive it. Prefer it over `cmd("curl ...")` |
| `source x = ws("wss://...")` | a WebSocket from Android: `x` is the server's latest message, `send(x, message)` talks back, and `on x each { }` runs for every message. Takes `json`, `status` (`{out, open, err}`), headers and `pin:` like `http`. See Web APIs (owl 17) |
| `source x = file("~/.cache/x.json")` | a file in this system, read again whenever it changes (no polling, no shell). Add `json` to parse it. A missing file reads as `""`; at most 1 MB is read. Prefer it over `cmd("cat ...") every 5s` (owl 4) |
| `source now = clock every 1s` | Unix time in seconds, with no shell involved. Use `fmtTime(now, "HH:mm")` |
| `source bat = android.battery` | `{level, charging, status, temp, voltage, health, plugged, technology, cycles}` from Android, updated as it changes (`temp` in °C, `voltage` in V; `health`, `plugged`, `technology` and `cycles` are null when the phone doesn't say) |
| `source dev = android.device` | the phone: `{model, maker, android, sdk, soc}` (the Linux side can't see these) |
| `source sys = android.system every 5s` | the phone's state, polled: `{kernel, uptime, memory, storage, cpu, display, build, codename, patch, locale, timezone, launcher, theme, apps}`. `uptime` is in seconds; `memory` is `{total, used, available}` and `storage` `{total, used, free}`, in bytes; `cpu` is `{soc, maker, hardware, cores, abi, maxMhz}`; `display` is `{width, height, hz, dpi}`; `patch` is the security patch date, `launcher` this launcher's version, `theme` the Omarchy theme's name and `apps` how many Android apps are installed. See `20-fetch.owl` (owl 5) |
| `source m = android.media` | what's playing in any app on the phone: `{available, playing, title, artist, album, app, package, position, duration, art}`, updated as it changes (`position` and `duration` in seconds; `art` goes in `Image { src: m.art }`). `available` is false until the user grants notification access; `media(...)` opens that setting then. See `examples/97-now-playing.owl` |
| `source n = android.notifications` | the phone's notifications, newest first, updated as they come and go: `{available, count, items}`, each item `{key, app, package, profile, icon, title, text, time, clearable}` (`time` in Unix seconds; `profile` is `work` or `clone` for a notification from a work profile or a cloned app, else null; `icon` is the app's icon for `Image { src: i.icon }`, from that profile, owl 7). Ongoing ones (music, downloads) are left out. Needs the same notification access as media. See `examples/98-notifications.owl` (owl 4) |
| `source c = android.calendar` | the phone's calendars (Google's and those only on the phone): `{allowed, canWrite, events, calendars}`. `events` are the next two months' events soonest first, each `{id, title, start, end, allDay, location, calendar, calendarId, recurring}` (times in Unix seconds), updated as they change; `url("content://com.android.calendar/events/${e.id}")` opens one in the calendar app, to edit or delete it. `recurring` is true for one of a repeating series: open those in the calendar app, which asks whether to change one or all. `calendars` are those events can be added to, each `{id, name, account, kind}` with `kind` `google`, `local` or `other`. `allowed` is false until the user lets the launcher read the calendar: `launcher("calendar")` asks, and once allowed opens the Cal tool (owl 8). `canWrite` is false until it may add events: `launcher("calendar:write")` asks (owl 9) |
| `source c = android.calls` | the phone's contacts, for calling from a widget: `{contactsGranted, contacts, calls, granted, log, canCall, voip, deleting}`, each contact `{contact, name, numbers, dial, starred}` (`dial` the numbers as a dialer takes them), updated as they change. `contactsGranted` is false until the user lets the launcher read the contacts: a tap on `calls("request")` asks. Pilot OS reads no call log, so `calls` stays empty and `granted`, `log`, `canCall` and `voip` false; the fields are there so widgets from Omalauncher's store work. See `calls(...)` (owl 29) |
| `source m = android.sms` | texts, as far as Pilot OS may: it reads none, so `{available, granted, canSend}` are false and `threads` and `messages` empty; `contactsGranted` says whether contacts may be read (`sms("request")` asks). `sms("send", ...)` still writes a text for the user to send. See `sms(...)` (owl 29) |
| `source v = android.volume` | the media volume: `{level, muted, steps}` (`level` in percent, `steps` how many the phone has), updated as it changes. Set it with `volume(...)` (owl 4) |
| `source a = android.alarm` | the next alarm set in any clock app: `{set, time, app}`, updated as it changes. `time` is in Unix seconds (`fmtTime(a.time, "EEE HH:mm")`, or `at a.time`), `app` the clock app's package (`androidApp(a.app)`); both null when no alarm is set (owl 7) |
| `source m = android.modes` | the phone's modes: `{dnd, saver, ringer, torch}`, updated as they change. `dnd` is Do Not Disturb in any form, `saver` battery saver, `ringer` is `normal`, `vibrate` or `silent`, and `torch` is null on a phone without a flash. Switch the torch with `torch(...)` (owl 7) |
| `state x = 0` | a value that handlers can change. Add `persist` to keep it across restarts: `state endsAt = 0 persist` |
| `state token = null secret` | a token, API key or password, kept across restarts encrypted with a key that never leaves the phone; it only goes into requests. See Web APIs (owl 12) |
| `let x = expr` | a derived value, recomputed only when what it reads changes. It can use sources, state and earlier lets |
| `let h = history(x, 60)` | the last 60 values of `x`, sampled whenever a source updates (for Sparkline). With `persist` it survives restarts, unless it's older than it would take to fill |
| `let p = prev(x)` | the previous value of `x`, for rates: `let rate = (bytes - p) / 5` |
| `component Name(a, b = 1) { ... }` | a reusable node; use it as `Name { a: 1 }` |
| `asset logo = base64"iVBOR..."` | an embedded image (under 2 MB) for `Image { src: logo }`, so the widget is one self-contained file |
| `requires { pacman: ["jq", "curl"] }` | packages the widget's commands need; see Dependencies |
| `meta { description: "..."; version: "1.0"; license: "MIT"; category: "news" }` | needed to publish to the widget store (see Sharing) |
| `meta { owl: 29 }` | the language version the widget needs (this launcher has 29; the default is 1). Older launchers say "update the launcher" instead of failing on what they don't know. `Terminal` needs 2, `sprite` 3, triggers, `file`, `Slider`, `Input`, `android.notifications`, `android.volume`, `volume` and `notification` need 4, and `screen { }`, `screen()`, `close()`, `screenWidth` and `screenHeight` need 5, `Input`'s `focus`, `sh()` and `corners` 6, `android.alarm`, `android.modes`, `torch`, `share` and `haptic` 7, `android.calendar` and `parseTime` 8 (from 8, text is Google Sans Flex unless `font: mono`), `addEvent`, `editEvent`, `deleteEvent`, `Sheet`, `if` in handlers and a screen's `onBack` 9, `secret`, `post(...)` and `Input`'s `password` 12, and `ws(...)`, `send(...)`, `on … each` and `pin:` 17, `Browser` and `web(...)` 18, 3D (`scene`, `model`, the meshes and the vector maths) 22, and `android.calls`, `android.sms`, `calls(...)` and `sms(...)` 29; using them without declaring it is an error. See Versions |
| `onTap: ...` | runs when the tile (not a button inside it) is tapped |
| `screen { ... }` | a full-screen view of the widget, opened with `screen()`; see Screens (owl 5) |
| `every 10s { ... }`, `at t { ... }`, `when c { ... }`, `on x { ... }` | statements that run without a tap; see Triggers |
| `padding: 12` / `background: ...` | the tile's padding (dp) and background |

Sources only run while their page (or a neighbour) is on screen, and
identical commands in several widgets run once. A few commands run at the same
time, so a slow one doesn't hold up other widgets.

stderr never mixes into the output, so a warning can't break `json`. A
timeout, or a non-zero exit that printed to stderr, goes to `.errors/`. A quiet
non-zero exit (grep finding nothing) doesn't. To handle failures in the widget,
add `status`: then `x.out` is the output (parsed with `json`), `x.err` is stderr,
`x.code` is the exit code (124 means it timed out), and `x.ok` is `code == 0`.

```owl
source w = cmd("curl -sf wttr.in/?format=j1") every 30m json timeout 20s status
Text { text: w == null ? "…" : w.ok ? "${w.out.current_condition[0].temp_C}°" : "offline" }
``` Keep commands fast. A command
can depend on state (`cmd("curl wttr.in/${city}")`) and re-runs with the new
value at its next interval.

## Triggers

Statements that run on their own, written like handlers, at the top of the widget (owl 4):

| trigger | runs |
|---|---|
| `every 10s { ... }` | every 10 seconds while the page is live (on screen or next to it), like a source. At least 1 s |
| `at endsAt { ... }` | when the clock reaches `endsAt`, a Unix time in seconds, even while the page is off screen. Again for each new time; 0 or null means none. A time that passed while the launcher wasn't running runs at the next start, so set it to 0 in the statements. While the phone sleeps it can run a little late, when it wakes |
| `when cond { ... }` | each time `cond` turns true, including when it's already true as the widget starts |
| `on x { ... }` | each time `x` changes, with `value` (the new one) and `old`. Not for its first value, and null (loading) doesn't count as a change |
| `on x each { ... }` | for every message of the `ws(...)` source `x`, in the order they came, repeats too, with `value` the message; at most 100 a second (owl 17) |

```owl
widget "focus" {
  meta { owl: 4 }
  source now = clock every 1s
  source bat = android.battery
  state endsAt = 0 persist
  state slide = 0
  every 8s { slide = (slide + 1) % 3 }
  at endsAt { notify("focus", "time's up"); endsAt = 0 }
  when bat.level < 15 && !bat.charging { notify("battery", "${bat.level}% left") }
  on bat.charging { notify("battery", value ? "charging" : "unplugged") }
  Button { text: endsAt > now ? "${endsAt - now}s" : "start"; onTap: endsAt = now + 25 * 60 }
}
```

`when` and `on` react to what they read: a source only updates while its page is live, so
for a deadline use `at`, which doesn't need one. A trigger that runs more than 10 times a
second is held back and reported (one that changes what it watches would otherwise loop).

## Expressions

- Numbers `12`, `0.5`, `3x2`; durations `500ms`, `2s`, `5m`, `1h` (in seconds). Strings are
  `"hi ${name}"` (interpolated) or `'raw $text'` (handy for shell commands).
  Also `"""multi-line"""`, `true`/`false`/`null`, lists `[1, 2]` and maps `{a: 1}`.
- Operators: `+ - * / %`, `== != < <= > >=`, `&& || !`, `a ?? b` (b if a is null), `c ? a : b`.
- Paths: `info.list[0].name` or `info.list.0.name`. Anything missing is `null`, never an error.
- Command output is text, but numeric text acts like a number: `used > 80` works on `"81"`.
- `null` shows as `…` in text, meaning the value hasn't loaded yet. Math and formatting
  functions pass `null` through.
- Methods are functions: `x.map(f)` is `map(x, f)`. Functions take arrow functions:
  `procs.filter(p => p.cpu > 1).sortBy(p => -p.cpu).take(5)`. There are no functions of your
  own: `let f = x => ...` can't be called. Work out a value once with `let`, or for every item
  with `.map(...)`, and reuse it.

| functions | |
|---|---|
| numbers | `min max clamp(x, lo, hi) lerp(a, b, t) round(x, digits) floor ceil abs sqrt pow sin cos tan atan2 rad deg sign num(x, default) int` |
| text | `str len trim upper lower lines words split(s, sep) join(list, sep) replace(s, a, b) contains startsWith endsWith sub(s, from, to) pad(x, width, char) fixed(x, digits)` |
| format | `fmtBytes(n)` → `1.5G`, `fmtDuration(seconds)` → `2h 5m`, `fmtTime(seconds, "EEE HH:mm")` |
| dates | `parseTime("2026-12-25", "yyyy-MM-dd")` → Unix seconds (midnight when there's no time), `null` if the text doesn't fit; owl 8. Days until: `round((parseTime(d, "yyyy-MM-dd") - parseTime(fmtTime(now, "yyyy-MM-dd"), "yyyy-MM-dd")) / 86400)` |
| weather | `weatherIcon(code, night)`: omarchy's weather glyph for a wttr.in `weatherCode` (show it with `font: icon`) |
| parsing | `match(s, regex)` (groups of the first match), `matchAll(s, regex)`, `parseJson(s)` |
| lists | `range(n)` or `range(a, b, step)`, `map filter find any all count sum avg sort sortBy reverse take drop first last indexOf unique flatten`, `keys values entries get(obj, key, default)` |
| colors | theme names `accent foreground background muted surface border red green yellow blue magenta cyan orange` plus `bright_*`, `color0`…`color15`; `#7aa2f7`; `rgb(r, g, b, a)`, `hsl(h, s, l, a)`, `alpha(c, 0.5)`, `mix(a, b, t)` |
| gradients | `linear(x0, y0, x1, y1, [colors])`, `radial(cx, cy, r, [colors])`: fills in Canvas |

Prefer theme color names: widgets then follow theme changes.

Persisted values are kept by the launcher (not in the widget file), per file name, and
must be plain data: numbers, text, lists and maps (not colors). Store times as absolute
Unix seconds (`endsAt = now + 25 * 60`), not countdowns, so they're still right after a restart.

The tile's size is available as `cols` and `rows` (grid cells) and `tileWidth` and
`tileHeight` (dp, including the tile padding). They change when the user resizes the
tile, so a widget can pick a layout to fit instead of squeezing one: show only the key
value when it's small, and more when it's big. They're `null` for a moment before the
tile is laid out, so give them a default (`rows ?? 3`). A widget's own declaration named
`rows` or `cols` takes precedence.

```owl
Column {
  Text { text: "LOAD"; style: label; color: muted; visible: (rows ?? 3) >= 3 }   // 2 rows: the number alone
  Text { text: "${load}%"; fontSize: (rows ?? 3) >= 4 ? 56 : 40; maxLines: 1 }
  if (cols ?? 3) >= 5 {
    Text { text: "of 8 cores"; style: small; color: muted }                  // wide: room for detail
  }
}
```

A cell is about 60–68 dp square on a phone, so a tile has room for about `n × 64 − 30`
dp of content each way: 2 cells ≈ 95, 3 ≈ 160, 4 ≈ 225, 6 ≈ 350 (more on tablets). A line
of `small` or `label` text is about 14 dp tall, body 16, `title` 25, `fontSize: 40` 50.
`owl-check` draws the tile only at its size on the home screen, so work out the smallest
layout (at `minSize`, which is 1x1 when it isn't set) from these numbers.

`corners` is the user's corner style as a multiplier, not a radius: 0 (edge, square), 0.5
(soft) or 1 (round). Multiply the radius a shape would have on round by it: `radius: 8 *
corners` for cards and album art, `3 * corners` for small chips, and the same in Canvas
(`rect(x, y, w, h, radius: 8 * corners)`). The tile, buttons and bordered elements without a
`radius` follow it on their own; a fixed `radius`, a clipped Box, an Image or a Canvas shape
doesn't. It needs `meta { owl: 6 }`.

## Nodes

`Name { prop: value; ...children }`. Structure: `if cond { } else { }`,
`for x in list { }`, `for x, i in list key x.id { }` (a key keeps rows stable
when lists reorder), and `let x = ...` inside any node.

| node | properties |
|---|---|
| `Column` | `gap` (dp, default 4), `align: start/center/end`, `justify: start/center/end/spaceBetween/spaceAround/spaceEvenly`, `scroll: true` |
| `Row` | `gap` (8), `align: top/center/bottom`, `justify`, `wrap: true` |
| `Flow` | a Row that wraps to new lines |
| `Box` | stacks children on top of each other; `align: center/top/bottom/start/end/topStart/topEnd/bottomStart/bottomEnd` |
| `Grid` | `columns` (2), `gap`; children fill cells left to right |
| `Text` | `text`, `style: huge/title/body/small/muted/label`, `color`, `fontSize`, `bold`, `italic`, `font: mono/sans/serif/icon` (`mono`, the default, is GNOME's Adwaita Mono and `sans` Google Sans Flex; `icon` draws the Nerd Font weather glyphs U+E300–E3E3, plus 󰄬 U+F012C and 󰅖 U+F0156), `align: start/center/end`, `maxLines` |
| `Button` | `text`, `color`, `onTap` |
| `Progress` | `value`, `max` (100), `color`, `track` |
| `Ring` | circular progress: `value`, `max` (1), `color`, `track`, `thickness` (6), `start`/`sweep` (degrees; `start: 225; sweep: 270` makes a gauge). 64 dp unless sized |
| `Sparkline` | `values` (a list, usually a `history`), `min` (0), `max`, `color`, `area: true` or a color, `thickness` |
| `Image` | `src`: an `asset`, a path in this system (`"~/pics/a.png"`) or an Android app's icon (`"app:org.pkg"`, as the drawer shows it, badge included; a silhouette in the foreground color with monochrome icons; `"app:org.pkg@work"` and `"@clone"` ask for the copy in a work profile or the clone, owl 7), `fit: contain/cover/fill`, `tint` |
| `Canvas` | free drawing, below. Fills the space unless sized |
| `Shader` | an AGSL shader, below. Fills the space unless sized |
| `Spacer` | empty space: `size`, `width`, `height` or `weight` |
| `Slider` | a horizontal slider: `value`, `min` (0), `max` (100), `step`, `color`, `track`, `live`. `onChange` gets the chosen `value` when the finger lifts, or at every step while dragging with `live: true`. Full width and 28 dp tall unless sized (owl 4) |
| `Sheet` | a bottom sheet over the screen, as Google's apps open a form or a choice: shown while it's in the tree (`if adding { Sheet { ... } }`), with a `title`, its nodes under it. `onDismiss` (needed) runs when Back, a swipe down or a tap beside it closes it: set the state that shows it back. Only in a `screen { }` (owl 9) |
| `Input` | a one-line text field: `text` (what it shows; replaces what's typed when it changes), `placeholder`, `color`, `fontSize`, `clear: true` (empty it after submitting), `focus: true` (focus it and raise the keyboard when the screen opens, or when `focus` turns true; only in a `screen { }`, owl 6), `keyboard: "number"` (the number keys, for amounts and times like 1430; owl 9), `password: true` (dots, and a keyboard that neither suggests nor learns what's typed, for a token or a password; owl 12). `onChange` gets the text as `value` as it's typed, `onSubmit` when the keyboard's send key is pressed (owl 4) |
| `Terminal` | a live terminal (foot) in the tile: `command` (default: the login shell), `fontSize` (points; foot.ini has 8). Fills the space unless sized. See below |
| `Browser` | a web page in the tile, drawn by Android's WebView: `url` (https, at a host written in the file), `js: true` (script, off by default), `zoom` (text size, 1). `onNavigate`, `onTitle` and `onProgress` follow it, with `value`. Fills the space unless sized. See Browser (owl 18) |

Every node also takes:

- `width height size` (dp), `fill: true/width/height`, `weight` (share of the
  space left in a Row or Column), `padding` (`8`, `[h, v]` or `[l, t, r, b]`)
- `background`, `border` (dp), `borderColor`, `radius`, `clip: true`
  (without `radius`, bordered elements follow the launcher's corner style: 0 for edge, 4 for soft, 8 for round;
  anything else matches it with `radius: 8 * corners`)
- `opacity`, `rotation` (degrees), `scale`, `offset: [x, y]` (dp), `visible`
- handlers: `onTap` (with `x`, `y`) and `onDrag` (with `dx`, `dy`, `x`, `y`); `Slider` and `Input` also take
  `onChange`, and `Input` `onSubmit`, both with `value`. Long-press
  belongs to the home screen, which uses it to move and resize tiles
- `animate prop: spring()` or `tween(300ms, "linear"/"in"/"out"/"ease")`, for `value`,
  `opacity`, `rotation`, `scale`, `color` or `background`. For springs:
  `spring(damping, stiffness)`

`opacity`, `rotation`, `scale`, `offset`, colors and the contents of Canvas and
Shader apply at draw time. Changing them, even every frame, costs no layout.

Handlers assign state and run actions, separated by `;` or newlines. An action whose first
value hasn't loaded yet (`…`) does nothing. After an action,
the widget that ran it refreshes its sources (except after `haptic`, `copy`, `notify` and `share`,
which change nothing); other widgets keep their own intervals:
`onTap: { count = count + 1; run("notify-send hi") }`. From owl 9 they branch too:
`onTap: { if done { count = 0 } else if count < 8 { count = count + 1; haptic() } else { notify("Done!") } }`.

| action | does |
|---|---|
| `terminal("btop")` | opens the command in a terminal window; `terminal(cmd, "title")` |
| `app("gtk3-demo")` | starts a graphical Linux app |
| `run("cmd")` | runs in the background (on its own shell, never retried), then refreshes this widget |
| `x = run("cmd")` | the same, and puts the command's output into the state `x` when it finishes |
| `send(x, message)` | sends a message on the `ws(...)` source `x`'s connection: a map or list as JSON, anything else as its text. Dropped, with an error, while it isn't connected (owl 17) |
| `post("https://...", body, headers)` | sends an HTTP POST from Android: a map or list `body` goes as JSON, text as it is; `headers` is a map like `http(...)`'s. `x = post(...)` puts the answer into the state `x` when it arrives: `{code, ok, out, err}`, `out` parsed when it's JSON. `method: "PUT"`, `"PATCH"` or `"DELETE"` sends that instead. Never retried; a null URL sends nothing; a 2xx answer refreshes the widget's sources. See Web APIs (owl 12) |
| `androidApp("org.pkg")` | opens an Android app by package name |
| `copy(text)` | copies text to the Android clipboard |
| `notify("title", "text")` | posts an Android notification (if the launcher may post them) |
| `url("https://...")` | opens in the Android browser. Other links open in the app that takes them: `tel:` the dialer, `geo:` maps, `mailto:` email |
| `share(text)` | opens Android's share sheet with the text (owl 7) |
| `calls("call", x)` | the dialer with `x`'s number in (a number, or an entry of `android.calls`' `contacts`, its first number), for the user to press call; only in `onTap`. `calls("open", x)` does the same; `calls("contact", x)` opens a contact in the contacts app, or offers to add a number it doesn't know; `calls("request")`, only in `onTap` and with `source c = android.calls` declared, asks to read the contacts. Never from a trigger (owl 29) |
| `sms("send", to, text)` | the messaging app on the conversation with `to` (a number, or an entry with an `address`), `text` filled in, for the user to press send; only in `onTap` or an `Input`'s `onSubmit`. `sms("open", to)` opens the conversation; `sms("request")`, only in `onTap` and with `source m = android.sms` declared, asks to read the contacts. Never from a trigger (owl 29) |
| `haptic()` | a short tap of haptic feedback, if the user has touch feedback on (owl 7) |
| `torch(true)` | turns the torch on or off; also `torch("toggle")`. Does nothing on a phone without a flash, or while the camera app holds it (owl 7) |
| `editEvent(id, title, start, end, allDay)` / `deleteEvent(id)` | change or delete the phone's event `id` (an event's `id` from `android.calendar`), as `addEvent` takes its values; asks for leave first, as it does (owl 9) |
| `addEvent(title, start, end, allDay, calendarId)` | adds an event to one of the phone's calendars (an `id` from `android.calendar`'s `calendars`; the primary one when left out): `start` and `end` in Unix seconds, `end` (or `null`) an hour later when left out, `allDay` `true` for the whole day of `start`. Without leave to write to the calendar, Android asks first and the event is added once allowed. A `null` title does nothing, so `addEvent(synced ? title : null, …)` adds only when the user wants it (owl 9) |
| `launcher("style")` | opens a launcher screen: `style` (theme, background, home screen, terminal; `themes` too), `agents`, `store`, `drawer`, `chat` (the chat with the assistant), `linux` (the sheet that installs Linux), `calendar` (asks to read the calendar, then opens the Cal mini app), `calendar:write` (asks to add events to it; owl 9) or `tool:name`, a mini app by its file name (`tool:pomo`) |
| `refresh()` | re-runs this widget's sources now |
| `web("back")` | steers the widget's Browser: `back`, `forward`, `reload` or `stop` (owl 18) |
| `screen()` / `close()` | opens the widget's `screen { }` full screen, or closes it (owl 5) |
| `media("toggle")` | controls what's playing: `toggle`, `play`, `pause`, `next`, `previous`, or `open` (brings up the player app) |
| `volume(50)` | sets the media volume in percent; or `volume("up")`, `"down"`, `"mute"`, `"unmute"`, `"toggle"` (owl 4) |
| `notification("open", key)` | opens a notification from `android.notifications` as tapping it in the shade would; `"dismiss"` clears it. Without notification access, opens the setting that grants it (owl 4) |

## Screens

A tile is small. For more, a widget can have one full-screen view, opened by a tap: a forecast
behind a weather tile, all processes behind a CPU tile, a log behind a build status (owl 5):

```owl
widget "weather" {
  meta { owl: 5 }
  source wx = http("https://wttr.in/?format=j1") every 30m json
  let days = wx.weather ?? []
  onTap: screen()

  Text { text: "${wx.current_condition[0].temp_C}°"; style: title }

  screen {
    title: "weather"
    Column {
      scroll: true
      for d in days key d.date {
        Row { Text { text: d.date; weight: 1 }  Text { text: "${d.maxtempC}°"; width: 48 } }
      }
      Button { text: "close"; onTap: close() }
    }
  }
}
```

- It opens in the launcher's window frame, titled with `title` (default: the widget's name),
  with a ✕. Back, Home and the ✕ close it; so does `close()`.
- **Pages:** a screen shows one of several views with `if page == "list" { ... } else { ... }`
  on a `state page`. Give it `onBack` so Back goes back a page first, closing on the first one:
  `screen { title: "notes"; onBack: { if page == "list" { close() } else { page = "list" } } ... }`
  (owl 9). Forms and choices open in a `Sheet` instead, over the page.
- It's the same widget: it reads the same sources, state, lets and components as the tile,
  and a tap that changes state there changes the tile too. While it's open its sources keep
  running, whichever page the tile is on.
- It holds the same nodes as a tile. It doesn't scroll by itself: put the content in a
  `Column { scroll: true }`. `screenWidth` and `screenHeight` are its size in dp, known from its
  first frame. The tile can read them too, but there they may be `null`: use `screenWidth ?? 0`.
- One screen per widget, with up to 1000 nodes (the tile still has its own 500). For views
  within it, use a state and `if`: `state tab = "hours"`, buttons that set it, and
  `if tab == "hours" { ... } else { ... }`.

Screens are for showing more, not for building apps: there's no navigation between screens, no
lists that load as they scroll, and only the nodes above (no maps, web pages or video).

## Mini apps

A mini app is a small app written in this same language: a timer, a tracker, a converter, a
checklist. **When the user asks for a widget or a mini app, make it as a mini app.** That's one
file with both views, a tile and a `screen { }`, saved in `mini-apps/`. A new one goes on the
home page showing as a tile by itself (the widget), and into the app list (the mini app). Save
them in `mini-apps/` next to this file, one `.owl` file each; `notes`, `math`, `cal` and `pomo`
there are the defaults, so read them for patterns. Mini apps are listed in the app list (a row
across its top) and found by search. A tap on the tile on home opens the mini app.

**Two views, both required.** A mini app is a widget with:

- **its main body: the tile.** It's a glance with at most one action, like the time left and
  "start", or today's to-dos. It must read well at 3x3, so keep it to a few lines.
- **`screen { title: "..." ... }`: the app.** This is what opens from the app list or the tile.
  It fills a phone screen, with the controls, lists and settings.

Leave out `size`, `minSize` and `page`, and declare `meta { owl: 9 }`.

**Look like Google's apps** (Material 3 Expressive, in the launcher's theme; the same rules as
the launcher's own screens and agents' web apps, see DESIGN_SYSTEM.md in the Pilot OS docs).
Inside a screen, text is Google Sans Flex unless a Text says `font: mono`. Use mono for code or
aligned numbers. The launcher draws the screen's title, large at the top left: don't repeat it.

- **Colors.** Use only theme names (`background`, `foreground`, `surface`, `border`, `muted`,
  `accent`, `red`, `green`...), never hex. Then the widget follows the launcher's theme, light
  or dark. Selected or highlighted things are tonal: `mix(surface, accent, 0.22)`.
- **Cards** hold settings and items: `Column { gap: 0; background: surface; radius: 28;
  clip: true }`. Rows inside are `Row { padding: [20, 14]; align: center }`, separated by
  `Spacer { height: 1; fill: width; background: border }`.
- **Section headings** go above cards: `Text { text: "Sessions"; style: label; bold: true; color: accent }`,
  in sentence case.
- **Buttons** are pills. A primary one is
  `Text { text: "Start"; bold: true; align: center; background: accent; color: background; radius: 24; padding: [20, 12] }`
  with an `onTap`; a secondary one uses `background: mix(surface, accent, 0.22)` (tonal). Plain
  `Button` is fine in tiles.
- **Work like Google's apps too, not only look like them:** adding, editing and deleting go the way
  they do there, never inline in a list (no bare text field under it, no × on its rows): a form or
  a choice opens in a `Sheet`.
- **Tabs or a toggle group** are a `Row` of `Text`s with `weight: 1; align: center; radius: 20`,
  the picked one tonal. Switches are a 52x32 `Box` track (`radius: 16`) with a knob moved by
  `offset`: on, an `accent` track and a 24 dp `background` knob; off, a `muted` outline and a
  16 dp `muted` knob; see `pomo`.
- **One big thing per screen**, like the time left or the total, at `fontSize: 48`, bold, with a
  `muted` line under it. Everything else is body or `small`.
- **Spacing.** Use `padding` 16 around content, gaps of 12 between cards. Leave room; don't fill
  the screen edge to edge.

**One look for every tile.** A label in capitals (`style: label; color: muted`) top left, one
big value (`fontSize: 40`), a line or two of `small` detail, then more only when `rows` allow, as
`weather` and the mini apps do. Declare `owl: 8` or later so tiles read in Google Sans Flex too. Don't set a tile
background: home draws its glass (the wallpaper blurred, as the launcher's settings say).

**Keep tiles from breaking.** In a `Row`, give the main text `weight: 1` so it gets the room
and ends in "…" when it's too long; other texts take only what they need. Labels,
big values and dates get `maxLines: 1`, and labels stay one short word, since a tile can be 3
columns (about 100dp of text) wide. `align: center` centres a text
within its own width, so add `fill: width` to centre it in the tile.

**Responsive.** The tile gets `cols` and `rows` (and `tileWidth`/`tileHeight` in dp). Show less
when it's small: `if (rows ?? 3) < 3 { ... } else { ... }`. The screen gets `screenWidth` and
`screenHeight`: use two columns when `screenWidth > 600` (tablets, landscape).

- Keep the mini app's data with `persist`: it survives restarts. Store times as Unix seconds.
- `meta { icon: "..." }` picks the icon in the app list: `notes`, `math`, `calendar`, `timer`, `counter`, `music`, `weather`, `web`, `battery`, `terminal`, `agent`, `volume`, `notifications`, `focus` or `updates`;
  anything else gets a generic icon. Give it a `description`
  too, which the store shows.
- Its sources run while it's open or its tile is showing. `at` triggers fire anyway, like a
  timer's alarm.
- Handlers can't go on a component's use site. Put taps on plain nodes, or loop over a list
  of keys (`for k in keys { Box { onTap: ... } }`), as `math` does.
- The same goes for widgets. Give every widget a `screen { }`, styled the same way: tapping
  the tile opens it, and it's listed in search too. Put more there than the tile has room for
  (details, history, the actions the tile only hints at). A tile that opens a full view gets a
  small mark in its top corner. The panel already pads the sides, so a screen's own padding is
  `[0, 4, 0, 24]`.

```owl
widget "water" {
  meta { owl: 8; icon: "counter"; description: "Glasses of water today, toward 8." }
  source now = clock every 60s
  state days = [] persist
  let today = fmtTime(now, "yyyy-MM-dd")
  let n = len(days) > 0 && days[0].day == today ? days[0].n : 0

  // The tile: a glance, in every tile's pattern.
  Column {
    gap: 2
    fill: true
    Row {
      Text { text: "WATER"; style: label; color: muted; weight: 1; maxLines: 1 }
    }
    Text { text: "${n} / 8"; fontSize: 40; maxLines: 1 }
    Text { text: n >= 8 ? "Done for today" : "${8 - n} glasses to go"; style: small; color: muted; maxLines: 1 }
    Spacer { weight: 1 }
    Progress { value: n; max: 8; fill: width }
  }

  // The app.
  screen {
    title: "water"
    Column {
      scroll: true; gap: 12; padding: [0, 4, 0, 24]
      Column {
        gap: 0
        Text { text: "${n} of 8"; fontSize: 48; bold: true; maxLines: 1 }
        Text { text: n >= 8 ? "Done for today" : "${8 - n} glasses to go"; fontSize: 16; color: muted }
      }
      Column { background: surface; radius: 28; padding: 20
        Progress { value: n; max: 8; fill: width; height: 8 }
      }
      Text { text: "+ Add a glass"; bold: true; align: center; fill: width; background: accent; color: background; radius: 28; padding: [20, 14]; onTap: days = [{day: today, n: n + 1}] + (n > 0 ? days.drop(1) : days).take(30) }
      Text { text: "Past days"; fontSize: 14; bold: true; color: accent; padding: [4, 8, 0, 0] }
      Column { gap: 0; background: surface; radius: 28; clip: true
        for d in days.drop(1) {
          Row { padding: [20, 16]
            Text { text: d.day; weight: 1 }
            Text { text: "${d.n} / 8"; color: muted }
          }
        }
      }
    }
  }
}
```

## Components

```owl
component Stat(label, value, tint = accent) {
  Column { gap: 0
    Text { text: label; style: label }
    Text { text: value; style: title; color: tint }
  }
}
Row { Stat { label: "cpu"; value: "${cpu}%"; weight: 1 }  Stat { label: "mem"; value: mem; weight: 1 } }
```

Parameters are live expressions from the caller. Layout properties like
`weight` or `padding` at the use site wrap the component. Don't name a parameter after a
property value you use inside, like `icon` with `font: icon`: the parameter wins, and the
property gets its value instead.

## Canvas

Drawing calls in dp, with `width`, `height` and `time` available. Angles are
degrees, with 0 at 12 o'clock, running clockwise.

```owl
Canvas {
  let r = min(width, height) / 2 - 4
  circle(width / 2, height / 2, r, stroke: border, width: 2)
  arc(width / 2, height / 2, r, 0, load * 3.6, stroke: accent, width: 6, cap: round)
  for i in range(12) {
    rotate(i * 30, width / 2, height / 2) { line(width / 2, 6, width / 2, 12, stroke: muted) }
  }
  text("${load}%", width / 2, height / 2, size: 18, align: center, color: foreground)
}
```

| call | |
|---|---|
| `rect(x, y, w, h)` | `radius:` |
| `circle(cx, cy, r)` | |
| `arc(cx, cy, r, start, sweep)` | filled arcs are pie slices |
| `line(x1, y1, x2, y2)` | |
| `path(points)` | points are `[x, y]` or `{x, y}`; `closed: true` |
| `text(s, x, y)` | `size:`, `color:`, `align: start/center/end`, `bold:`; y is the text's middle |
| `image(src, x, y, w, h)` | |
| `sprite(rows, x, y, pixel)` | pixel art (owl 3): `rows` is a list of strings, or one `"""` string of lines, with one letter per art pixel and `.` for empty. `palette: {b: accent, e: background}` colors each letter; letters it doesn't name aren't drawn, so one art can be drawn in parts that move separately. Without a palette every letter takes `fill`/`color`. `pixel` is the size of an art pixel in dp; edges land on whole screen pixels, so no seams show |
| `translate(x, y) { }`, `rotate(deg, cx, cy) { }`, `scale(sx, sy, cx, cy) { }`, `clip(x, y, w, h) { }`, `layer(alpha) { }` | apply to the calls inside |
| `scene(camera) { model(mesh) }` | 3D models, lit and seen through a camera; see 3D (owl 22) |

Styles: `fill:` (a color or gradient), `stroke:`, `width:` (stroke width),
`cap: round/butt/square`. Without either, a shape is filled with `color:` or
the foreground. A widget that reads `time` animates every frame while it's on
screen.

### 3D

`scene(camera) { }` in a Canvas draws 3D models (owl 22). Each `model(mesh, ...)` inside it is placed,
turned, lit and seen through the camera; the launcher does that work, not the widget. A scene holds only
`model` calls (with `if`, `for` and `let` around them); draw the Canvas's 2D calls before it, to show
behind, or after it, over it.

```owl
widget "spin" {
  meta { owl: 22 }
  let cam = {eye: [0, 2, 5], look: [0, 0, 0]}
  Canvas {
    scene(cam, fog: background) {
      model(cube(), turn: [0, time * 40, 0], color: accent)
      model(plane(8), at: [0, -0.5, 0], scale: 10, color: surface)
    }
    text("a cube", width / 2, 20, align: center)
  }
}
```

Space: `y` is up, and with the default camera `x` runs right and `z` toward you, as in OBJ files and
OpenGL. The built-in meshes are one unit across.

**The camera** is a map: `eye` (where it is, `[0, 0, 5]`), `look` (the point it looks at, `[0, 0, 0]`),
`up` (`[0, 1, 0]`), `fov` (degrees from the canvas's top to its bottom, 60), `near` and `far` (0.1 and
1000; nothing nearer or farther is drawn). Points are lists or `{x, y, z}` maps. Build it in a let from
states, and the camera moves with them.

`scene(camera, ...)` takes `light:` (the direction the light comes from, `[0.4, 1, 0.6]`), `ambient:`
(how bright the side turned from the light still is, 0 to 1, 0.35) and `fog:` (a color, usually
`background`, that things fade into from halfway to `far`).

`model(mesh, ...)` takes `at:` (`[0, 0, 0]`), `turn:` (degrees around x, y and z, `[pitch, heading,
roll]`), `scale:` (a number, or `[x, y, z]`), `color:` (for faces without a color of their own; the
foreground if left out), `image:` (a texture, an `Image` src, laid on by the mesh's texture places, so
give it `color: white`), `ambient:` (its own; 1 is unlit, for things that glow), `smooth:` (shading
across faces or face by face) and `twoSided: true` (draws faces turned away too).

**Meshes** are values made once, in a top-level let, and drawn as often as wanted: `cube()`,
`sphere(n)` (`n` segments around, 16), `cylinder(n)`, `cone(n)`, `plane(n)` (a square on the ground of
`n` x `n` cells), `terrain(heights, colors)` (ground from rows of heights, one unit apart),
`mesh(points, faces, colors)` (your own: `[x, y, z]` points, faces of three or more point numbers
counterclockwise from outside) and `parseObj(text, materials)` (a Wavefront OBJ file's text, from
`file(...)` or `http(...)`; `materials` maps its `usemtl` names to colors). A mesh has up to 65536
triangles; a `model` of `null` (a file still loading) draws nothing.

**Vector maths** for games: `dist(a, b)` (how far apart two points are; `dist(v)` a vector's length),
`dot(a, b)`, `cross(a, b)`, `norm(v)`, `turn(v, [pitch, heading, roll])` (turns a vector as `turn:`
turns a model) and `project(point, camera, width, height)`, where a point shows on a Canvas that size,
`{x, y, depth}`, or `null` behind the camera.

There's no depth buffer: within one model the order is right from any side, but between models
triangles are sorted by their distance from the camera, so keep models apart, and draw the ground in a
scene of its own first, what stands on it in a second with the same camera. One scene draws at most
60000 triangles a frame.

## Shader

A GPU fragment shader in AGSL (Android 13+; older phones show `fallback`).
Write `half4 main(float2 p)`. `size` (pixels) and `time` (seconds) are
declared for you. Declare your own uniforms and pass them in `uniforms`:
numbers become `float`, lists become `float2`–`float4`, colors become `half4`.

```owl
Shader {
  fallback: surface
  uniforms: { tint: accent, speed: 0.5 }
  code: """
    uniform half4 tint;
    uniform float speed;
    half4 main(float2 p) {
      float w = sin(p.x / size.x * 6.0 + time * speed) * 0.5 + 0.5;
      return half4(tint.rgb * w, 1.0);
    }
  """
}
```

## Terminal

A real terminal inside the tile, with a shell or any program (`btop`, `htop`,
a REPL) that you can type into:

```owl
widget "shell" {
  size: 6x4
  padding: 0
  meta { owl: 2 }
  Terminal { }
}
```

- The tile is inert until tapped, so swipes still turn pages. Tapping it gives it
  the keyboard and its touches (drag scrolls, hold-and-drag selects). A tap
  outside it, Back or another page lets go. The ⌨ button toggles the soft keyboard.
- The terminal keeps running while its page is off screen. It ends when the widget
  is removed or its file changes. When `command` exits, the tile offers a restart;
  use `"btop; exec bash"` to fall back to a shell.
- `padding: 0` lets the terminal fill the tile's frame.

## Browser

A web page inside the tile, drawn by Android's own WebView, so it needs no Linux (owl 18):

```owl
widget "lobsters" {
  size: 4x4
  padding: 0
  meta { owl: 18 }
  state title = ""
  Column {
    Row {
      gap: 8
      Button { text: "‹"; onTap: web("back") }
      Text { text: title; style: muted; maxLines: 1; weight: 1 }
    }
    Browser { url: "https://lobste.rs/"; zoom: 0.9; weight: 1; onTitle: title = value }
  }
}
```

- The page loads over https, from a host written out in the file: `"https://example.com/post/${id}"`.
  `http://`, `file:`, `content:`, `javascript:` and `data:` don't compile, and a value can't be the host.
  A link in the page to one of those loads nothing; one tapped in the page that another app takes
  (`tel:`, `mailto:`) opens that app. The store lists the page as `browser GET https://…`.
- Script is off unless the node says `js: true`, and DOM storage comes with it. Many sites need it. A
  page gets no JavaScript bridge, can't reach the phone's files, opens no second window, and plays no
  sound before a tap. An https page can't pull in `http://` either.
- `zoom` is the page's text size, 1 by default and kept between 0.5 and 3.
- The tile is inert until tapped, so swipes still turn pages and a long press still lifts it. Tapping
  it gives the page its touches (a tap, a scroll, a pinch) until Back, which first goes back in the
  page's history, or until home is covered by an app or the drawer.
- `onNavigate` gets the `value` of each page it goes to, `onTitle` its title, and `onProgress` how
  much has loaded, 0 to 1. `web("back")`, `"forward"`, `"reload"` and `"stop"` steer every Browser in
  the file; `web(...)` in a file without one doesn't compile.
- Two Browsers at most in a file. A Browser goes on a widget's tile, not in a `screen { }`, and not
  inside a `for` or a component: its page belongs to the node. To show one of several pages, let a
  state choose the url: `url: tab == "news" ? "https://lobste.rs/" : "https://example.com/"`. A tile
  with a Browser and no `screen { }` doesn't open full screen.
- The page keeps its place while the tile is off screen. It starts again when its `url`, `js` or
  `zoom` changes, and ends with the widget. While the launcher is behind another app its script waits.
- Browser tiles aren't previewed; `owl-check` says so in place of a picture. Every Browser shares one
  WebView profile, so signing in in one signs in the rest.

## From scripts

Anything in this system (a script, a cron job, a pacman hook, an agent) can reach a running widget:

```
$ owl-send build.owl set status passing     # sets the state `status`; a value that parses as JSON is JSON
$ owl-send build.owl set info - < info.json   # the value from stdin
$ owl-send build.owl refresh                  # runs its sources now
```

It waits for the launcher's answer and exits 1 if the widget isn't running or has no such
state. Setting a state works like a tap setting it: what reads it redraws, and triggers run.
For data a script writes anyway, a `file(...)` source is the other way: it updates the moment
the file changes.

```owl
widget "build" {
  meta { owl: 4 }
  state status = "unknown" persist
  source log = file("~/.cache/build.log")
  Column {
    Text { text: "build ${status}"; color: status == "passing" ? green : status == "failing" ? red : muted }
    Text { text: last(lines(log)) ?? "no log yet"; style: small; maxLines: 3 }
  }
}
```

## Web APIs

`http(...)` sources only read. For the rest of a web API (signing in, saving a change) a handler sends
with `post(url, body, headers)` (owl 12). It goes out from Android, so it needs no Linux, once per tap,
and is listed for review as `http POST https://…`:

```owl
widget "todo" {
  meta { owl: 12 }
  state added = null
  source items = http("https://api.example.com/items") json
  on added { notify("todo", added.ok ? "added" : "couldn't add: ${added.code}") }
  Column {
    for i in items ?? [] { Text { text: i.title } }
  }
  screen {
    Input { placeholder: "add…"; clear: true; onSubmit: added = post("https://api.example.com/items", {title: value}) }
  }
}
```

`method: "PUT"` replaces what's at the URL, `method: "PATCH"` changes some of its fields and
`method: "DELETE"` removes it, each like a POST otherwise; a DELETE goes without a body unless it's given
one. Of two posts into the same state, the last one's answer lands. A redirect to another server never
gets the body, and one from https down to http is never followed.

### Tokens and passwords

Whenever a widget needs an API key, a token or a password, keep it in a `secret` state, never in a
plain or `persist` one (owl 12). A secret is kept across restarts encrypted with a key that never leaves
the phone, in a file of its own beside the widget's `persist` values, so Linux, a backup or a shared
copy of the widget never holds it. Never write a token into the file itself either: ask for it with an
`Input` whose `password: true` shows dots.

The compiler lets a secret go only into `http(...)`'s and `post(...)`'s headers and `post`'s body
(through anything there, like `upper(...)`), written out at each call, since a `let` can't hold it, and
into `token == null`, `token != null` or `token != ""` to see whether it's set. Showing it, putting it in
a URL, a command or a notification, copying it, a trigger on it or assigning it to another state is a
compile error. A handler may set it: `token = value` from the Input, `token = null` to sign out;
`owl-send` can't, so owl-check's preview shows the widget signed out, and the user types the token in on
the phone. The server a secret goes to is written out in the URL, not taken from a value, and it's an
`https://` one. Errors never quote it.

```owl
widget "nas" {
  meta { owl: 12 }
  state token = null secret
  source files = http(token == null ? null : "https://nas.example.com/api/files", {Authorization: "Bearer ${token}"}) json
  Column {
    if token == null {
      Text { text: "Sign in"; onTap: screen() }
    } else {
      for f in files ?? [] { Text { text: f.name } }
    }
  }
  screen {
    Input { placeholder: "API token"; password: true; onSubmit: { token = value; close() } }
    Text { text: "Sign out"; style: muted; onTap: token = null }
  }
}
```

Gate the source on the token with a `null` URL, as above: without it, the source asks right away with
`Bearer …` (null as text) and fails. A user name that isn't secret can sit in a plain `persist` state
next to a secret password. A secret is kept for the servers it was typed in for: when the file changes
to send it to another one, or no longer calls it `secret`, the widget starts without it and asks again.

### A server's own certificate

A server on your network with a certificate of its own (self-signed, as a NAS, a router or a desktop app
makes one) isn't trusted by Android. `pin:` on `http(...)`, `post(...)` or `ws(...)` trusts that one
certificate, by its SHA-256, and nothing else, at whatever address it answers (owl 17):

```owl
widget "pc" {
  meta { owl: 17 }
  source pc = http("https://192.168.1.20:8759/api/status", {}, pin: "3F:A1:5C:0B:6E:2D:88:41:9A:C7:13:F0:52:BE:64:D9:07:A3:1E:C8:95:4F:2B:D6:70:18:E3:AC:59:06:B4:9C") every 10s json
  Text { text: pc.hostname ?? "…" }
}
```

The pin is what `openssl x509 -noout -fingerprint -sha256 -in cert.pem` prints, colons or not, and it
can be a value, kept in a `persist` state. A server showing any other certificate fails with an error
that says the SHA-256 it showed. A pinned request follows no redirects.

### WebSockets

A server that pushes what changes, like a home's lights, a price or a terminal, talks over a WebSocket.
`ws(url)` is a source whose value is the server's latest message (owl 17); `send(source, message)` talks
back on the same connection. It connects from Android while the widget's page shows (or its screen is
open), closes when it doesn't, connects again when its URL, headers or pin change, and after it drops
waits a second, then longer each time it fails, up to a minute. At most 8 are open at once, all
widgets together. The URL is listed for review as `websocket wss://…`, and `pin:` trusts a server's
own certificate as it does for `http`. Messages are text; a server's binary ones are skipped, and the
widget says so. A server that speaks a subprotocol gets it as a header,
`ws(url, {"Sec-WebSocket-Protocol": "graphql-transport-ws"})`.

The value is the latest message, so it's what to show when each message says the whole state. When
each one says what changed, an event or one line of a chat, `on x each { }` runs for every message, in
the order they came, repeats too, with `value` the message; it may run 100 times a second, and a
widget that can't keep up with 256 waiting loses the oldest. Answer a server's greeting there, too:

```owl
widget "home" {
  meta { owl: 17 }
  state token = null secret
  state lights = 0
  source ha = ws(token == null ? null : "wss://home.example.com/api/websocket") json status
  on ha each {
    if value.type == "auth_required" { send(ha, {type: "auth", access_token: token}) }
    if value.type == "auth_ok" { send(ha, {id: 1, type: "subscribe_events", event_type: "state_changed"}) }
    if value.type == "event" { lights = lights + 1 }
  }
  Column {
    if token == null {
      Text { text: "Sign in"; onTap: screen() }
    } else {
      Text { text: ha.open ? "${lights} changes" : (ha.err != "" ? ha.err : "connecting…") }
    }
  }
  screen { Input { placeholder: "access token"; password: true; onSubmit: { token = value; close() } } }
}
```

`when x.open { send(x, …) }` greets each new connection instead, for a server that waits to be spoken
to first. With `status`, the source is `{out, open, err}`: `out` the last message, kept while it
reconnects, `open` whether it's connected now, and `err` why it last failed (a refusal, a certificate,
the server closing it with a code of its own). A secret goes into its headers or `send`'s message,
and only to a `wss://` server.

## Versions

`meta { owl: N }` is checked first: a launcher that has less than `N` asks to be updated. Then every
feature the widget uses must be at or below `N`; the Declarations table lists which needs what. Levels 1
to 7 are the same as in Omalauncher, the launcher Pilot OS comes from; 8 and 9 are Pilot OS's own
(calendar, sheets) and differ from Omalauncher's 8 and 9. From 10 on, a feature taken from Omalauncher
keeps the level it has there, so a widget from Omalauncher's store that declares `owl: 12` for a secret
means the same here. Levels with nothing listed (10, 11, 13 to 16, 19 to 21 and 23 to 28 so far) are Omalauncher features Pilot OS
doesn't have: a widget using one fails to compile on that feature's name, and the store leaves it out.

## Without Linux

Linux (this Arch system) is an optional download in the launcher. A widget that runs commands,
declares packages or has a `Terminal` needs it: without Linux its tile offers to install Linux
instead of running. Widgets with only `http`, `clock` and `android.*` sources work on any phone.
Tapping `terminal(...)` or `app(...)` without Linux opens the install sheet, so those don't
make a widget need it.

A widget can also work both ways (owl 5). Mark its Linux sources `optional`: they stay `null`
until Linux is installed and running, and `linux` says whether it is:

```owl
widget "kernel" {
  meta { owl: 5 }
  source sys = android.system every 1m
  source pkgs = cmd("pacman -Qq | wc -l") every 10m optional
  Column {
    Text { text: "kernel ${sys.kernel}" }
    if linux {
      Text { text: "${pkgs} packages" }
    } else {
      Button { text: "install linux"; onTap: launcher("linux") }
    }
  }
}
```

`optional` works on `cmd`, `stream` and `file`. Keep such a widget's commands to base tools
(coreutils, grep, sed, awk, bash, pacman): `requires` makes a widget need Linux again.

## Dependencies

Declare every package your commands need, by package manager:

```owl
widget "grok" {
  requires { pacman: ["jq", "curl"] }
  source info = cmd('jq -c . ~/.cache/usage.json') every 5m json
  Text { text: "${info.use}%" }
}
```

- When a declared package is missing, the tile says `needs jq` with an **install** button
  instead of running the widget. That runs `pacman -Syu --needed`, the same way the system was
  set up. If it fails, the tile offers **fix with agent**.
- Names are package names, not program names (`dig` comes from `bind`). Find the owner of a
  program with `pacman -F dig` or `pacman -Qo $(command -v dig)`.
- Base tools (coreutils, grep, sed, bash) are always there; declaring them is optional.
- The launcher also reads the programs your fixed commands run. If one isn't installed and
  isn't covered by `requires`, `.errors/<file>.txt` gets a warning.
- While writing a widget, install what you declare with `pacman -S --needed <packages>`.

## Sharing

The **widget store** (long-press empty space on the home screen) installs reviewed widgets from
https://github.com/bhupas/pilot-os-widgets. To publish one you made, long-press it and tap
**publish**: the default agent opens a pull request there with the GitHub CLI (or an issue, if it
can't). By hand, open a pull request that adds it as `widgets/<github-username>/<name>/widget.owl`.
The store needs:

- `meta` with a `description` (10-200 characters), a `version` and a `license`, and ideally a `category`:
  `news`, `dev`, `productivity`, `time`, `world`, `fun`, `home` or `system`
- every package in `requires`
- nothing personal: no tokens, personal paths or hard-coded location
- a higher `version` for each update
- ideally a `preview.png` next to it: the one `owl-check` points to will do

The repo's CI checks the rules and summarizes every command for the reviewer. Store installs go on
the page you're on; `page:` and `order:` in the file only apply to widgets you add yourself.

To pass a widget on without the store, share it as a link or QR code: the whole file is in it,
after the `#` of `https://bhupas.github.io/pilot-os-widgets/w#owl1.<data>` (raw DEFLATE, then
unpadded base64url), so it never reaches a server. One code holds about 2.9 KB of that, which most
widgets under 6 KB fit. Scanning it opens the launcher, which lists every command the widget runs and
flags risky ones before it adds it as `shared-<name>.owl`: nobody reviewed it. On Omarchy, the Widgets
app's **Share…** shows the code, and `omarchy-widgets share` / `omarchy-widgets import` make and read
links.

## Limits

A widget has at most 500 nodes, 2000 drawing calls per frame, lists of 1000
items, and a step budget per update. A widget that draws slowly animates at
half rate. Errors never take the home screen down: the failing value shows `…`
and the message goes to `.errors/`.

## Tips

- One small, focused widget per file; name files `NN-name.owl` to order them.
- Test commands in a terminal first. For several values, print JSON and use `json`.
- The phone is portrait: 6 columns, ~12 rows. A full-width widget is `6xN`,
  half-width `3xN`. Set `minSize` to what the layout still fits in.
- Use `weight: 1` to fill leftover space and `fill: width` to stretch across.
- A `Text` without `width`, `weight` or `fill` takes the full width. In a `Row`, give the Texts
  next to a `weight: 1` one a `width`, or the weighted one is squeezed to nothing.
- Look at the example widgets in this folder for patterns: `90-analog-clock` (Canvas),
  `91-focus` (state, buttons and `at`), `92-aurora` (Shader), `93-latency` (stream),
  `88-notes` (Input), `98-notifications` (android.notifications), `99-volume` (Slider),
  `20-fetch` (fastfetch as a dashboard) and `60-owl` (sprites), and next to it `10-today` (a weather screen
  behind the tile) and `45-terminal` (a live terminal); `examples/15-calendar` reads the phone's calendar.
