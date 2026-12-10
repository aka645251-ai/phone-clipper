#!/usr/bin/env bash
# Turns tools/icons.b64.txt (text) back into the icon image files before the build.
set -e
cd "$(dirname "$0")/.."
while read -r path data; do
  [ -z "$path" ] && continue
  mkdir -p "$(dirname "$path")"
  echo "$data" | base64 -d > "$path"
done < tools/icons.b64.txt
for d in mdpi hdpi xhdpi xxhdpi xxxhdpi; do
  cp "app/src/main/res/mipmap-$d/ic_launcher.webp" "app/src/main/res/mipmap-$d/ic_launcher_round.webp"
done
mkdir -p app/src/main/res/drawable-nodpi
cp app/src/main/res/mipmap-xxxhdpi/ic_launcher.webp app/src/main/res/drawable-nodpi/app_logo.webp
echo "icons restored"
