#!/bin/sh
# omalauncher: start a phone app in ~/apps/<name>, React + Tailwind + every shadcn/ui component, in the launcher's
# theme (see the omalauncher-apps skill). The packages are installed once, in the shared template, and linked into
# each app, so a new app takes seconds. `omalauncher-new-app --prepare` only installs them.
set -e
tpl=/usr/local/share/omalauncher/app-template
stamp=$tpl/node_modules/.omalauncher-lock

prepare() {
  command -v npm >/dev/null || pacman -S --needed --noconfirm npm
  # Again whenever the launcher ships a new template.
  if ! cmp -s "$tpl/package-lock.json" "$stamp" 2>/dev/null; then
    echo "Installing the app packages (once, a few minutes)..."
    (cd "$tpl" && npm ci --no-audit --no-fund --loglevel=error)
    cp "$tpl/package-lock.json" "$stamp"
  fi
}

if [ "$1" = --prepare ]; then prepare; exit 0; fi

name=$1
case $name in
  '' | -* | *[!a-z0-9-]*) echo "usage: omalauncher-new-app <name>  (lowercase letters, digits and -)" >&2; exit 2 ;;
esac
app=$HOME/apps/$name
if [ -e "$app" ]; then echo "$app already exists: pick another name" >&2; exit 1; fi
prepare
mkdir -p "$app"
(cd "$tpl" && tar -c --exclude=./node_modules .) | (cd "$app" && tar -x)
ln -s "$tpl/node_modules" "$app/node_modules"
sed -i "s|<title>App</title>|<title>$name</title>|" "$app/index.html"
sed -i "s|\"name\": \"app\"|\"name\": \"$name\"|" "$app/package.json"
echo "Made $app. Write the app in src/ (start with src/App.tsx), then: cd $app && npm run build"
