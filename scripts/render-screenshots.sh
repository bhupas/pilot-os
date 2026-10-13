#!/usr/bin/env bash
# Renders the Play listing's phone screenshots (1080x1920: a caption over the phone's screen, as Play
# takes nothing taller than 2:1) and the README's art/screenshots.png from the captures in
# store/screenshots/raw/: 1080x2400 screenshots of a debug build, `adb exec-out screencap -p > raw/<name>.png`
# (`adb shell am broadcast -a com.android.systemui.demo -e command notifications -e visible false` and the
# other demo-mode commands keep the status bar clean). Needs ImageMagick 7.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
RAW="$ROOT/store/screenshots/raw"
OUT="$ROOT/fastlane/metadata/android/en-US/images/phoneScreenshots"
FONT="$ROOT/app/src/main/res/font/google_sans_flex.ttf"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

# raw name|title|line under it, in the listing's order.
SLIDES=(
  "home|Your phone, piloted by AI|Widgets, apps and a real Linux on one home screen"
  "chat|Ask, and it's made|Your agent builds widgets and apps for you"
  "commands|Type / to make things|/create widget, /create app, and quick settings"
  "search|Search knows what things are|Apps, mini apps, widgets and tools, each tagged"
  "apps|Every app within reach|A compact list, the letters by your thumb"
  "glance-agent|At a Glance|The day, your agent, music and battery, above the bar"
  "notes|Mini apps, full screen|Small tools you made by asking"
  "store|A store of reviewed widgets|Every command shown before you add one"
)
# The README's row, left to right.
README=(home apps search chat store)

# $1 raw name, $2 width, $3 height, $4 corner radius: the screen with rounded corners, in $TMP.
screen() {
  magick "$RAW/$1.png" -resize "$2x$3!" \
    \( -size "$2x$3" xc:black -fill white -draw "roundrectangle 0,0,$(($2 - 1)),$(($3 - 1)),$4,$4" \) \
    -alpha off -compose CopyOpacity -composite "$TMP/$1-$2.png"
}

mkdir -p "$OUT"
rm -f "$OUT"/*.png
i=0
for slide in "${SLIDES[@]}"; do
  IFS='|' read -r name title line <<<"$slide"
  i=$((i + 1))
  screen "$name" 700 1556 44
  magick -size 1080x1920 gradient:'#262B40-#0E1018' \
    -fill '#3A4058' -draw "roundrectangle 187,327,892,1888,47,47" \
    "$TMP/$name-700.png" -geometry +190+330 -composite \
    -font "$FONT" -gravity north \
    -fill '#F2F4FA' -pointsize 64 -annotate +0+110 "$title" \
    -fill '#9AA3BF' -pointsize 34 -annotate +0+205 "$line" \
    -alpha off -depth 8 "$(printf '%s/%02d.png' "$OUT" "$i")"
  printf '%s/%02d.png\n' "$OUT" "$i"
done

# README: the screens side by side on Pilot OS's ink.
args=()
x=40
for name in "${README[@]}"; do
  screen "$name" 360 800 26
  args+=("$TMP/$name-360.png" -geometry "+$x+40" -composite)
  x=$((x + 384))
done
magick -size "$((x + 16))x880" gradient:'#1B1F2E-#0E1018' "${args[@]}" -alpha off -depth 8 "$ROOT/art/screenshots.png"
echo "$ROOT/art/screenshots.png"
