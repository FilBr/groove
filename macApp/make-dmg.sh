#!/bin/zsh
# Packages macApp/build/Groove.app into a styled drag-to-Applications DMG.
# Usage: ./macApp/make-dmg.sh [version] [output.dmg]
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION="${1:-$(/usr/libexec/PlistBuddy -c 'Print :CFBundleShortVersionString' macApp/Info.plist)}"
OUT_DMG="${2:-macApp/build/Groove-${VERSION}.dmg}"
APP_SRC="macApp/build/Groove.app"
BG_SRC="macApp/Resources/dmg-background.tiff"
VOL_NAME="Groove ${VERSION}"

[[ -d "$APP_SRC" ]] || { echo "Error: $APP_SRC not found (run ./macApp/build.sh first)." >&2; exit 1; }
[[ -f "$BG_SRC" ]] || { echo "Error: $BG_SRC not found." >&2; exit 1; }

WORK="$(mktemp -d "${TMPDIR:-/tmp}/groove-dmg.XXXXXX")"
trap 'hdiutil detach "$MOUNT_DIR" -force -quiet 2>/dev/null || true; rm -rf "$WORK"' EXIT

RW_DMG="$WORK/rw.dmg"
MOUNT_DIR=""

# Create a writable HFS+ image so Finder writes a clean .DS_Store with custom background and icon coordinates.
APP_MB=$(du -sm "$APP_SRC" | awk '{print $1}')
SIZE_MB=$((APP_MB + 24))
hdiutil create -size "${SIZE_MB}m" -fs HFS+ -volname "$VOL_NAME" -ov "$RW_DMG" -quiet
MOUNT_DIR=$(hdiutil attach -readwrite -noverify -noautoopen -mountpoint "$WORK/mnt" "$RW_DMG" | awk '/\/mnt/ {print $NF; exit}')
[[ -n "$MOUNT_DIR" && -d "$MOUNT_DIR" ]] || { echo "Error: failed to mount $RW_DMG" >&2; exit 1; }

cp -R "$APP_SRC" "$MOUNT_DIR/Groove.app"
ln -s /Applications "$MOUNT_DIR/Applications"
mkdir -p "$MOUNT_DIR/.background"
cp "$BG_SRC" "$MOUNT_DIR/.background/background.tiff"
if [[ -f macApp/AppIcon.icns ]]; then
  cp macApp/AppIcon.icns "$MOUNT_DIR/.VolumeIcon.icns"
  SetFile -a C "$MOUNT_DIR" 2>/dev/null || true
fi
SetFile -a V "$MOUNT_DIR/.background" 2>/dev/null || true

# Apply Finder window bounds, hidden chrome, Retina background, and icon positions.
osascript <<EOF
tell application "Finder"
  set dmgFolder to (POSIX file "$MOUNT_DIR" as alias)
  open dmgFolder
  set win to front Finder window
  set current view of win to icon view
  set toolbar visible of win to false
  set statusbar visible of win to false
  set bounds of win to {240, 160, 880, 588}
  set viewOptions to the icon view options of win
  set arrangement of viewOptions to not arranged
  set icon size of viewOptions to 112
  set text size of viewOptions to 13
  set background picture of viewOptions to (POSIX file "$MOUNT_DIR/.background/background.tiff" as alias)
  set extension hidden of item "Groove.app" of win to true
  set position of item "Groove.app" of win to {185, 210}
  set position of item "Applications" of win to {455, 210}
  close win
  open dmgFolder
  delay 2
  close front Finder window
end tell
EOF

sync
for i in 1 2 3 4 5; do
  sleep 1
  if hdiutil detach "$MOUNT_DIR" -quiet 2>/dev/null; then
    MOUNT_DIR=""
    break
  fi
done
if [[ -n "$MOUNT_DIR" ]]; then
  hdiutil detach "$MOUNT_DIR" -force -quiet
  MOUNT_DIR=""
fi

mkdir -p "$(dirname "$OUT_DMG")"
rm -f "$OUT_DMG"
hdiutil convert "$RW_DMG" -format UDZO -imagekey zlib-level=9 -o "$OUT_DMG" -quiet
echo "Created $OUT_DMG ($(du -h "$OUT_DMG" | awk '{print $1}'))"
