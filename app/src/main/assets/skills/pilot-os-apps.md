---
name: pilot-os-apps
description: Build apps for Pilot OS, the Android launcher this Arch Linux runs in. An app is a React + Tailwind + shadcn/ui web app that the launcher shows as a native-looking Android app in the phone's app list, in the launcher's theme; command-line programs become terminal apps. Use when asked to make, port or fix an app here, for "Make me an app: …", or for anything too big for a mini app (several screens, charts, tables, a JavaScript library).
---

# Apps for Pilot OS

An app you make is a **web app built with shadcn/ui** (React, TypeScript, Tailwind CSS): the launcher
opens it full screen in Android's WebView, as its own app in Recents, in the launcher's colors and
font. Don't ask the user anything while you build: choose sensible defaults and say what you chose.
(A home-screen widget or a small one-screen tool is a mini app: the `pilot-os-widgets` skill.)

## Start it

```sh
pilot-new-app groceries      # lowercase letters, digits and -; pick another name if it's taken
cd ~/apps/groceries
```

That makes `~/apps/groceries`, a Vite project with **every shadcn/ui component already in
`src/components/ui/`** (button, card, input, textarea, label, field, select, native-select,
checkbox, switch, radio-group, slider, tabs, toggle-group, dialog, alert-dialog, drawer, sheet,
popover, dropdown-menu, command, calendar, chart, table, progress, badge, avatar, separator,
skeleton, spinner, empty, item, sonner, carousel, scroll-area, accordion and more), Lucide icons
(`lucide-react`), `date-fns`, `recharts`, `cn()` in `@/lib/utils`, and `src/App.tsx` to start from.
The packages are shared and already installed; the first app on a phone may wait a few minutes for
them. **Never run `npm install`, `npx shadcn` or add packages:** the app must build offline.

- Write the app in `src/` (`App.tsx`, more components in `src/components/`), importing from
  `@/components/ui/...`. Read a component's file when you need its props.
- Build with `npm run build` (seconds). The phone shows `dist/`, so build again after every change.
- **Don't touch apps that are already there.** Change one only when the user asked for that app.
- When it builds, add `~/.local/share/applications/<name>.desktop`; it shows up in the phone's app
  list within seconds, and search finds it by its `Comment` too:

  ```
  [Desktop Entry]
  Type=Application
  Name=Groceries
  Comment=Shopping list with aisles
  Exec=pilot-webapp /root/apps/groceries
  Icon=/root/apps/groceries/icon.svg
  Terminal=false
  ```

- **Its own icon:** write `icon.svg` in the project: a 48×48 rounded square in a colour that suits
  the app, and one Lucide glyph in white over it (copy the glyph's elements from
  `node_modules/lucide-react/dist/esm/icons/<name>.js`, drawn on Lucide's 24 grid):

  ```
  <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48">
    <rect width="48" height="48" rx="14" fill="#1a73e8"/>
    <g transform="translate(12 12)" fill="none" stroke="#fff" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
      <!-- the glyph's paths -->
    </g>
  </svg>
  ```

  Without an `Icon` line the launcher shows the app's initials.

## Look and work like Google's apps

The template is tuned to look like the launcher, its mini apps and Google's current apps (Material
3 Expressive): pill buttons 44 to 48 px tall, 28 px borderless cards, selected tabs and chips tinted
with the accent. `src/App.tsx` shows the page: a large title, the main value big, a section heading
over a card of rows, the main action. **Follow Google's UI and UX, not only its look.**

- **Colors only through the theme classes:** `bg-background`, `bg-card`, `text-foreground`,
  `text-muted-foreground`, `bg-primary text-primary-foreground`, `bg-secondary`, `bg-muted`,
  `border-border`, `text-destructive`, charts `var(--chart-1)`… `index.html` links
  `/pilot-theme.css`, which sets shadcn's variables (`--primary` is the theme's accent) and the font,
  and puts `dark` on `<html>` for dark themes. Never hard-code colors (`bg-blue-500`, `#hex`,
  `text-white`) or fonts, and never edit the variables in `src/index.css`: the user's theme changes
  would stop reaching the app.
- **Section heading:** `<div className="mt-2 px-2 text-sm font-semibold text-primary">Today</div>`,
  sentence case, above a card.
- **A list:** rows in one card: `<Card className="py-0"><ItemGroup className="gap-0">` with `Item`s
  (`ItemTitle`, a muted `ItemDescription`, a value or `ChevronRightIcon` in `ItemActions`) and
  `<ItemSeparator className="my-0" />` between them.
- **Adding, editing, deleting:** tap a row to open it in a `Drawer` (from the bottom) with its form,
  Cancel and Save, and Delete in the destructive color for one that exists; adding opens the same
  form empty. Never edit inline in a list: no bare input under it, no delete icons on its rows.
  `toast()` from `sonner` says "Saved" or "Deleted" (one `<Toaster position="bottom-center" />`).
- **Use the components** rather than styling your own: `Card`, `Item`, `Button` (default for the
  main action, `secondary`, `outline`, `ghost`, `destructive`), `Field`/`Input`/`Label`, `Tabs`,
  `ToggleGroup`, `Drawer`, `AlertDialog` (only for a yes/no), `Empty` for empty states, `Badge`,
  `Progress`, `Switch`, `Calendar`, `Chart`.
- **Phone first**, as Android apps:
  - Portrait, about 360 px wide; content in a column with `px-4 gap-4`.
  - A large title at the top left (`text-3xl font-bold`), a back button (`ArrowLeftIcon`, ghost)
    on deeper screens, at most one action at the right.
  - Lead with what matters, big (`text-5xl font-bold`), a muted line under it.
  - Touch targets 44 px or more: `size="lg"` buttons, full width for the main one.
  - 2 to 5 sections go in a bottom bar: `fixed inset-x-0 bottom-0 flex justify-around border-t
    bg-card pt-2 pb-4`, each an icon over a `text-xs` label, the active icon on a pill
    (`flex h-8 w-16 items-center justify-center rounded-full bg-secondary`). Leave `pb-28` under
    the content so nothing hides behind it.
  - Touch only, no hover. Fields near the top, for the keyboard; prefer chips and steppers to typing.

## Back and data

Android's Back goes back through the app's history, then closes it. Give each screen, and each open
Drawer, its own hash, so Back returns to where the user was:

```tsx
const [route, setRoute] = useState(location.hash)
useEffect(() => {
  const on = () => setRoute(location.hash)
  addEventListener("hashchange", on)
  return () => removeEventListener("hashchange", on)
}, [])
// Open: location.hash = "#/item/3". Close a Drawer or go up: history.back().
```

Keep data in `localStorage`: it's private to the app and kept. Read it so that a first start, with
nothing saved, can't crash the app:

```tsx
const [items, setItems] = useState<Item[]>(() => {
  try { return JSON.parse(localStorage.getItem("items") ?? "[]") } catch { return [] }
})
useEffect(() => localStorage.setItem("items", JSON.stringify(items)), [items])
```

## What else the launcher gives every app

- `await pilot.run("command")` runs a shell command in Linux, in the app's folder, and gives
  `{code, out}` (stdout and stderr together). The first time, the phone asks the user to allow it,
  so use it only when the app needs Linux: files outside the app, programs, or the phone through
  `android` (`pilot.run("android alarm 7:30 Gym")`).
- `fetch()` to the internet works, for APIs that allow it; links to other sites open in the browser.

## Terminal apps

For command-line programs, a desktop entry with `Exec=<command>` and `Terminal=true` runs it in foot.
foot's colors come from the launcher's theme, so use the terminal's 16 colors.

## Check it

`npm run build` must pass, then read your code against the rules above: the build doesn't check
types. Then ask the user (AskUserQuestion) whether to try it on their phone now, since that takes
over their screen for a minute: offer "Try it on my phone" and "No, I'll try it myself". Only if
they want it:

1. Open it: `pilot-webapp ~/apps/<name>`.
2. Look: `android screenshot /tmp/<name>.png` and read the PNG; `android screen` lists what's on it.
   Tap through it with `android tap "<text>"`: every screen, the empty state, a form, and Back.
3. Check: nothing cut off at 360 px, theme colors only, and nothing fixed covering the content or
   each other.

When it works, tell the user in two lines what you built and that it's in their app list.

## When something fails

- **The build fails on an import:** the package isn't in the template. Do it with what's there.
- **The app opens blank:** it crashed while starting. Look for a bad import, or code that breaks
  on empty `localStorage` or data not loaded yet.
- **It's not in the app list:** check the desktop entry's folder and its `Exec=pilot-webapp
  /root/apps/<name>` line, and that `dist/index.html` exists.
- **`pilot-new-app` failed installing the packages:** run `pilot-new-app --prepare` again, then
  make the app.
- **`pilot.run` gives code 126:** the user didn't allow commands. Do without them, or say why the
  app needs them.
