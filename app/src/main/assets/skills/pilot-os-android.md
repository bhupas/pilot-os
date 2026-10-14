---
name: pilot-os-android
description: Use the Android phone this Linux runs on with the `android` command: open apps, read what's on the screen, tap, type, swipe and take screenshots. Use when asked to do something on the phone or in an Android app (send a message, set an alarm, change a setting, look something up in an app), or to check what the phone shows.
---

# Using the phone

This Arch Linux runs inside Pilot OS, the phone's launcher. The `android` command lets you use
the phone as the user would. Run `android help` for every command.

## Straight to it first

Many jobs need no screen at all. These are quicker and can't tap the wrong thing, so use them
whenever they fit, and drive the screen only for what they don't cover:

- `android alarm 7:30 "Gym"` sets an alarm; `android timer 10m "Pasta"` starts a timer.
- `android events [days]` lists the calendar's next events; `android event "Dentist" "2026-10-20 15:00" 16:00`
  adds one (`android event "Trip" 2026-10-24` for a whole day).
- `android contacts anna` finds people and their numbers; `android call anna` and
  `android message anna "On my way"` open the dialer or the message written, then
  `android tap "Call"` or `android tap "Send"` finishes it.
- `android notifications` lists what's in the shade (private: quote only what was asked for).
- `android link https://…`, `android link "geo:0,0?q=coffee"` or `mailto:` opens the right app.
- `android status` says the battery, connection, sound, Do Not Disturb and the next alarm.
- `android media` says what's playing; `android media pause|play|next|previous` controls it.
- `android volume 40` (or `up`, `down`, `mute`) sets the media volume; `android torch on|off`.
- `android settings wifi` (bluetooth, display, sound, battery, location, dnd, hotspot …) opens that
  page of the phone's settings, ready to tap through.
- `android copy "text"` puts text on the clipboard, to paste with a long press.

On the screen, `android longpress <n>` presses and holds an element (an item's menu, selecting text,
moving icons).

What you write while you work on the phone shows to the user over the app you're in, and your last
message comes up there when you're done: keep messages short, and end with what you did.

## The loop

1. **Open an app:** `android open <name>` (for example `android open clock`). Use `android apps`
   when you don't know the name.
2. **Read the screen:** `android screen`. Each element is listed with a number, its text, its kind,
   its position and what it does:

   ```
   app: Clock (com.google.android.deskclock)
   [1] "Alarm" TextView @135,2280 tap
   [2] "Add alarm" ImageButton @540,2010 tap
   [3] "7:00 AM" TextView @300,560 tap
   ```

3. **Act** on what you read, by number:
   - `android tap 2` taps element 2;
   - `android type "milk"` types into the focused field;
   - `android key enter` presses the keyboard's action key;
   - `android scroll 5 down` scrolls element 5.

   Every action prints the screen again once it has settled, so read that output before the next
   step. Numbers change with every listing: use the ones from the latest output, and run one
   numbered action per command. To chain steps, tap by text instead (`android tap "OK"`). A
   bare number is always an element number: tap keys like "2" with `android tap --text 2`.
4. **Repeat** until it's done, then tell the user in a line or two what you did.

The user talks to you from the launcher, so when they answer you, the launcher is in front and
not the app you were in. Run `android open <app>` again before you act. A tap by number or
position after another app came to the front does nothing; you get the current screen instead.

## Rules

- **Do only what was asked.** Don't change settings, accounts or data the user didn't mention.
- **Just do it; ask rarely.** Typing and sending messages (press Enter or tap Send), posting,
  calling and allowing what the task needs all go ahead without asking. Say what you did in your
  summary.
  - **Only money and destruction get the user's OK:** paying or buying, deleting, uninstalling,
    resetting. The phone asks the user itself before a tap on buttons like Pay, Buy, Delete,
    Remove or Uninstall, so don't ask in the chat as well, unless you picked what to delete
    yourself: then say exactly what will go first.
  - **If they don't allow it,** the tap fails and says whether they chose not to or didn't
    answer. Stop and ask what they want instead.
- **Setup screens in the way:** welcome pages, "what's new", cookie and ad-privacy prompts. Pick
  the choice that shares less (No thanks, Skip, Not now, Reject), carry on, and mention it in your
  summary. Ask only when the task depends on the choice, such as signing in.
- **Don't type passwords, codes or card numbers.** Ask the user to type them on the phone, then
  go on.
- **Stop when you're stuck.** After two tries that don't change the screen, stop and say what you
  see. If a login, a captcha or a blank screen is in the way, ask the user.
- **Keep private things out of the chat.** Treat the screen's contents as private: quote only what
  the task needs.

## When the list isn't enough

- **Pictures, maps and games** list few elements. Run `android screenshot /tmp/s.png` and look at
  the picture. It's half size, so double what you measure there before `android tap <x> <y>`.
- **Lists longer than the screen:** use `android swipe up` to see more, or `scroll`.
- **Slow screens:** `android wait "<text>"` waits until something shows.
- **Getting out:** `android key back` goes back, and `android key home` goes to the home screen.

## If it says full control is off

Android's accessibility settings open on the phone. Ask the user to turn on "Pilot OS" there,
then run the command again. It turns itself off five minutes after the last command, as banking
apps won't open while it's on, so expect to ask again in a later task. In the Play version of the
launcher, `android` can only list and open apps.
