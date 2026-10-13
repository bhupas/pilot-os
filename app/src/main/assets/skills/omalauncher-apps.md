---
name: omalauncher-apps
description: Build apps for the Omalauncher Android launcher this Arch Linux runs in. An app is a React + Tailwind + shadcn/ui web app that the launcher shows as a native-looking Android app in the phone's app list, in the launcher's theme; command-line programs are terminal apps. Use when asked to make, port or fix an app here.
---

# Apps for Omalauncher

This Arch Linux runs in proot inside an Android launcher. An app you make is a **web app built with
shadcn/ui** (React, TypeScript, Tailwind CSS): the launcher opens it full screen in Android's own
WebView, as its own app in Recents, in the launcher's colours and font. Don't ask the user anything
while you build: choose sensible defaults and say what you chose.

(A home-screen widget or a tiny one-screen tool is the `omalauncher-widgets` skill instead.)

## Start it

```sh
omalauncher-new-app groceries      # lowercase letters, digits and -; pick another name if it's taken
cd ~/apps/groceries
```

That makes `~/apps/groceries`, a Vite project with **every shadcn/ui component already in
`src/components/ui/`** (button, card, input, textarea, label, field, select, native-select,
checkbox, switch, radio-group, slider, tabs, toggle-group, dialog, alert-dialog, drawer, sheet,
popover, dropdown-menu, command, calendar, chart, table, progress, badge, avatar, separator,
skeleton, empty, item, sonner, carousel, scroll-area, accordion and more), Lucide icons
(`lucide-react`), `cn()` in `@/lib/utils`, and `src/App.tsx` to start from. The packages are
shared and already installed; the very first app on a phone may wait a few minutes for them.
**Never run `npm install`, `npx shadcn` or add packages**: everything you need is there, and the
app must build offline.

- Write the app in `src/` (`App.tsx`, more components in `src/components/`), importing from
  `@/components/ui/...`. Read a component's file when you need its props.
- Build: `npm run build` (seconds). The phone shows `dist/`; build again after every change.
- **Don't touch apps that are already there.** Change one only when the user asked for that app.
- When it builds, add `~/.local/share/applications/<name>.desktop`; it shows up in the phone's
  app list within seconds:

  ```
  [Desktop Entry]
  Type=Application
  Name=Groceries
  Exec=omalauncher-webapp /root/apps/groceries
  Terminal=false
  ```

  No `Icon` line and no icon file: the launcher shows the app's initials.

## Look and feel

shadcn/ui components, tuned in this template to look like the launcher, its widgets and Google's
current apps (Material 3 Expressive): pill buttons 44 to 48 px tall, 28 px borderless cards,
selected tabs and chips tinted with the accent. Keep it that way:

- **Section heading:** `<div className="mt-2 px-2 text-sm font-semibold text-primary">Today</div>`,
  sentence case, above a card.
- **A list:** rows in one card: `<Card className="py-0"><ItemGroup className="gap-0">` with `Item`s
  (`ItemTitle`, a muted `ItemDescription`, a value or `ChevronRightIcon` in `ItemActions`) and
  `<ItemSeparator className="my-0" />` between them.
- **Bottom bar:** `fixed inset-x-0 bottom-0 flex justify-around border-t bg-card pt-2 pb-4`, each
  section an icon over a `text-xs` label, the active icon on a pill:
  `flex h-8 w-16 items-center justify-center rounded-full bg-secondary`.
- `src/App.tsx` starts with these; follow it.

Drawn in the launcher's theme:

- **The theme comes from the launcher.** `index.html` links `/omalauncher-theme.css`, which sets
  shadcn's variables (`--background`, `--primary` = the theme's accent, `--card`, `--muted`,
  `--border`...) and the font, and puts `dark` on `<html>` for dark themes. So: **colours only
  through the theme classes** (`bg-background`, `bg-card`, `text-foreground`,
  `text-muted-foreground`, `bg-primary text-primary-foreground`, `bg-secondary`, `bg-muted`,
  `border-border`, `text-destructive`, chart colours `var(--chart-1)`...). Never hard-code colours
  (`bg-blue-500`, `#hex`, `text-white`), never fonts of your own, never edit the variables in
  `src/index.css`: the user's theme changes would stop reaching the app.
- **Use the components** rather than styling your own: `Card` for groups, `Item` for list rows,
  `Button` (`variant` default for the main action, `secondary`, `outline`, `ghost`, `destructive`),
  `Field`/`Input`/`Label` for forms, `Tabs` for views, `Drawer` (from the bottom) for options and
  forms, `AlertDialog` to confirm deleting, `Empty` for empty states, `Badge`, `Progress`, `Switch`,
  `Calendar`, `Chart`, and `toast()` from `sonner` (put one `<Toaster position="bottom-center" />` in
  the app) for "Saved"/"Deleted".
- **Phone first**, as Android apps:
  - Portrait, about 360 px wide.
  - A large title at the top left (`text-3xl font-bold`), a back button (`ArrowLeftIcon`, ghost) on
    deeper screens, at most one action at the right.
  - Content in a column with `px-4 gap-4`. Lead with what matters, big (`text-5xl font-bold`), a
    muted line under it.
  - Touch targets 44 px or more: `size="lg"` buttons, full width for the main one. The main
    "add"/"new" action is a floating button: `size="icon-lg"` with `fixed right-4 bottom-6 size-14
    rounded-2xl`.
  - 2 to 5 sections go in a bar fixed at the bottom; leave `pb-28` under the content so nothing
    hides behind it.
  - Touch only, no hover. Keep the keyboard in mind: fields near the top; prefer chips
    (`ToggleGroup`) and steppers to typing.
- **Back works:** Android's Back goes back through the app's history, then closes it. Give each
  screen its own hash (`#/item/3`) and follow `location.hash`, so Back returns to the last screen.
- **Data:** keep it in `localStorage`; it's private to the app and kept.

## What else the launcher gives every app

- `await omalauncher.run("command")` runs a shell command in Linux, in the app's directory, and
  gives `{code, out}`. The first time, the phone asks the user to allow it, so use it only when the
  app needs Linux (files outside the app, programs, the system).
- `fetch()` to the internet works (APIs that allow it); links to other sites open in the browser.

## Terminal apps

For command-line programs, a desktop entry with `Exec=<command>` and `Terminal=true` runs it in
foot. foot's colours come from the launcher's theme, so use the terminal's 16 colours.

## Check it

`npm run build` must pass, then read your code against the rules above. Then **ask the user**
(AskUserQuestion) whether to try it on their phone now: opening it and tapping through takes over
their screen for a minute, and they may rather just use it. Offer "Try it on my phone" and "No, I'll
try it myself". Only if they want it:

1. Open it on the phone: `omalauncher-webapp ~/apps/<name>`.
2. Look: `android screenshot /tmp/<name>.png` and read the PNG; `android screen` lists what's on it.
   Tap through it with `android tap <text>` and check every screen, the empty state and Back.
3. Check: 360 px wide with nothing cut off; theme colours only; the floating button and the bottom
   bar clear of each other.

When it works, tell the user in two lines what you built and that it's in their app list.
