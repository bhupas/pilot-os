---
name: pilot-os-widgets
description: Make or change home-screen widgets for the Pilot OS Android launcher this Linux runs in. A widget is a tile on home that can also open full screen as a small one-screen app (a timer, a counter, a converter). Use when asked for a widget, a mini app, a tool, something for the home screen, or to fix one. For an app, use pilot-os-apps instead.
---

# Pilot OS widgets

The phone's launcher runs this Arch Linux in proot. Widgets are `.owl` files in a small
declarative language, documented in `~/.config/pilot-os/widgets/README.md`. A widget is a tile
on home, and most also open full screen: that full-screen view is what the user calls a **mini
app**. A widget and its mini app are one file. Read the README, and the ones in
`~/.config/pilot-os/widgets/mini-apps/`, before you write one (use these full paths: you don't start
in that folder). Don't ask the user anything: choose sensible defaults
and say what you chose.

## Look and feel

Widgets look like the launcher's own screens (after Google's current apps, Material 3 Expressive)
in its theme, and apps (shadcn/ui) take the same theme colours, so it all feels like one phone. In a
widget's `screen { }` (the launcher draws its large title at the
top left; don't repeat it):

- **Lead with what matters, big:** the key number or state as `Text { style: huge }` (or
  `fontSize: 48; bold: true`), a short `muted` line under it.
- **Section headings** small, bold, in `accent`, sentence case: "Today", not "TODAY".
- **Rounded cards:** related items as rows in one card, `Column { gap: 0; background: surface;
  radius: 28 }`, rows about 56 to 64 dp tall with `padding: [20, 14]`, label left and value right,
  a hairline `Spacer { height: 1; fill: width; background: border }` between rows.
- **Pill buttons** (`radius: 24`): the main one `background: accent; color: background`, others on
  `surface`.
- **Work like Google's apps, not only look like them:** add, edit and delete the way they do, never
  inline in a list (see "The screen").
- **Roomy and touchable:** 16 dp sides, 12 dp between cards, taps 48 dp or more.
- **Colour only from the theme's names** (accent, surface, border, foreground, muted, red, green…),
  never hex, so a theme change changes the widget too.

The tile on home follows the same idea in small: one big value, a muted label, maybe one bar or
row of chips.

## What to make

- **One file with two views**, in `~/.config/pilot-os/widgets/mini-apps/<name>.owl`: a tile for
  home, and a `screen { title: "..." }` that opens full screen. Tell the user it's a widget that
  opens as a mini app (in the app list and search). When they ask for an app, it's a web app: see the `pilot-os-apps` skill. The launcher pins a new one to the home page and lists it in the app list and
  search.
- Start with `meta { owl: 9; icon: "..."; description: "..." }`. Icons: `notes`, `math`, `calendar`, `timer`, `counter`, `music`, `weather`, `web`, `battery`, `terminal`, `agent`, `volume`, `notifications`, `focus` or `updates`.
  Leave out `size`, `minSize` and `page`.
- **A new one gets a new name:** no `.owl` file in `~/.config/pilot-os/widgets/` (the widgets
  on home) or its `mini-apps/` folder (the ones with a full screen) may have it yet; `examples/` there
  has more to learn from. Change an existing one only when the user asked for that one; then edit
  its file in place.
- Saved files show up on the phone within seconds.

## The tile

Every tile on home has the same pattern:

```owl
Column {
  gap: 2
  fill: true
  Row {
    align: center
    Text { text: "WATER"; style: label; color: muted; weight: 1; maxLines: 1 }        // what it is, in capitals
    Text { text: "TODAY"; style: label; color: accent; maxLines: 1; width: 64; align: end } // optional
  }
  Text { text: "${n} / 8"; fontSize: 40; maxLines: 1 }                   // one big value
  Text { text: "5 glasses to go"; style: small; color: muted; maxLines: 1 } // a line or two of detail
  Spacer { weight: 1 }
  Row { visible: (rows ?? 3) >= 3 }                                      // more only when there's room
}
```

It's a glance and at most one action. **Make it responsive:** users resize tiles from 1x1 up to
6 columns, so pick the layout from `cols` and `rows` (grid cells; `null` until the tile is laid
out, so write `rows ?? 3`) instead of squeezing one:

- **2 rows or 2 columns:** the big value and the action; drop the label and detail lines.
- **3x3, the default:** the pattern above.
- **4+ rows or 5+ columns:** more of the same data: more items of a list, a bigger value, a
  sparkline, detail beside it.

```owl
let small = (rows ?? 3) < 3 || (cols ?? 3) < 3
Column {
  gap: 2
  fill: true
  if !small { Row { ... } }                                                // the label row
  Text { text: "${n} / 8"; fontSize: (rows ?? 3) >= 4 ? 56 : small ? 32 : 40; maxLines: 1 }
  for d in days.take(max((rows ?? 3) * 3 - 6, 0)) { Text { ...; style: small } }  // as many as fit
}
```

Size it with numbers, since you only see one size: a cell is about 64 dp, so a tile holds about
`n × 64 − 30` dp each way (2 cells ≈ 95, 3 ≈ 160, 4 ≈ 225, 6 ≈ 350). A `small` or `label` line
is about 14 dp tall, body 16, `title` 25, `fontSize: 40` 50. Add up the smallest layout and check
that its action still fits.

## The screen

Follow "Look and feel" above; in the widget language that is:

- **Layout:** `padding: 16` around it, gaps of 12, the main number at `fontSize: 48` and `bold`.
  Use two columns when `screenWidth > 600`.
- **Cards:** `Column { gap: 0; background: surface; radius: 28; clip: true }`. Rows inside are
  `Row { padding: [20, 14] }`, separated by `Spacer { height: 1; fill: width; background: border }`.
  Above a card, its heading: `Text { style: label; bold: true; color: accent }` in sentence case.
- **Selected or highlighted** (a picked tab or chip, a summary card): the tonal colour,
  `background: mix(surface, accent, 0.22)`, the same tint apps use for `secondary`.
- **Buttons:**
  - Primary pills: `Text { bold: true; maxLines: 1; background: accent; color: background;
    radius: 24; padding: [24, 12]; onTap: ... }`; the padding centres the label.
  - Secondary: `background: mix(surface, accent, 0.22)` (tonal) or `surface`.
  - Tabs: a `Row` of `Text { weight: 1; align: center; radius: 20; padding: [0, 10] }`, the picked
    one tonal.
- **Forms and choices** open in a sheet over the screen, as Google's apps do:
  `if editing { Sheet { title: "New event"; onDismiss: editing = false; ... } }`, its `Input`
  with `focus: true` and its buttons at the bottom (Cancel tonal, Save primary; Delete in red when it
  changes something that exists). Tapping an item opens it there to change or delete.
  Numbers and times are typed on `keyboard: "number"`.
- **More than one view:** pages on a `state page` (`if page == "list" { ... } else { ... }`), and
  the screen's `onBack: { if page == "list" { close() } else { page = "list" } }`, so Back steps
  back a page before it closes. Handlers branch with `if ... { } else { }`. All owl 9.
- **Text:** sentence case everywhere. Use `font: mono` only for code or columns of figures.
- **Data:** keep it with `persist`, and store times as Unix seconds.

## Mistakes to avoid

Each of these has happened. Check for all of them before you're done.

- **Text squeezed out of a row.** In every `Row`, give the main text `weight: 1`, so it gets the
  room and ends in "…" when it's too long. Other texts take only what they need.
- **Text that wraps.** Labels, big values, names and dates get `maxLines: 1`. Keep labels to
  one short word. A 3-column tile has about 100dp for text, so write dates short
  (`fmtTime(t, "EEE d MMM")`).
- **Colours that ignore the theme.** Hex colours and `rgb(...)` stay put when the user changes
  theme or switches light and dark. Use theme names only: `background`, `foreground`, `surface`,
  `border`, `muted`, `accent`, `red`, `green`...
- **A tile background.** Don't set one on the tile's root: it hides the launcher's glass.
- **Text that isn't centred.** `align: center` centres within the text's own width, so add
  `fill: width`. But not on pills in a `Row`: there `align: center` gives a text a share of the
  free room, which squeezes it ("Cance" over "l"); a pill's padding centres its label.
- **Rings and numbers too big for the tile.** Size rings (`size: 56`) and keep tile numbers at
  `fontSize: 40` or less.
- **Date maths by hand.** Use `parseTime("2026-12-25", "yyyy-MM-dd")` to get Unix seconds, and
  `fmtTime` to go back. Days until a date:
  `round((parseTime(d, "yyyy-MM-dd") - parseTime(fmtTime(now, "yyyy-MM-dd"), "yyyy-MM-dd")) / 86400)`.
- **Functions of your own.** There are none: `let f = x => ...` can't be called. Compute a
  value once with `let`, or per item with `.map(...)`.
- **Handlers on a component.** `onTap` can't go where a component is used. Put it on a plain
  node inside, or loop over keys (`for k in keys { Text { onTap: ... } }`).

## Check it

After every save, run `owl-check <file>`. It prints errors, and the paths of PNGs of the tile
and of the screen. Look at both, fix what's off, and check again. The tile is drawn
only at its size on home (owl-check has no size option), so check the 2x2 and 6x4 layouts against
the numbers under The tile. Declare the
packages that commands need in `requires { pacman: [...] }`. When it works, tell the user in two
lines what it does and how to change it.
