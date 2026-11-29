#!/bin/zsh
# Generates every platform's app icon from icons/groove.png (1024x1024, full bleed). Needs sips, iconutil and ffmpeg.
set -euo pipefail
cd "$(dirname "$0")/.."
src=icons/groove.png
tmp=$(mktemp -d)

# macOS: full-bleed artwork, the system applies its own rounded shape
mkdir "$tmp/AppIcon.iconset"
for s in 16 32 128 256 512; do
  sips -z $s $s $src --out "$tmp/AppIcon.iconset/icon_${s}x${s}.png" >/dev/null
  sips -z $((s * 2)) $((s * 2)) $src --out "$tmp/AppIcon.iconset/icon_${s}x${s}@2x.png" >/dev/null
done
iconutil -c icns "$tmp/AppIcon.iconset" -o macApp/AppIcon.icns

# Android adaptive icon background: artwork in the visible 72dp, edges smeared out to the full 108dp layer
res=androidApp/src/main/res
mkdir -p $res/drawable-nodpi
ffmpeg -v error -y -i $src -vf "scale=288:288:flags=lanczos,pad=432:432:72:72,fillborders=left=72:right=72:top=72:bottom=72:mode=smear" $res/drawable-nodpi/ic_launcher_background.png

# Android launch screen: the glowing disc alone, fitted inside the splash icon's visible circle
ffmpeg -v error -y -i $src -vf "format=rgba,geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='255*pow(clip((480-hypot(X-511.5,Y-511.5))/140,0,1),1.6)',scale=628:628:flags=lanczos,pad=864:864:118:118:color=black@0" $res/drawable-nodpi/splash_disc.png

# Windows and the desktop window: rounded corners, since nothing masks them
ffmpeg -v error -y -i $src -vf "format=rgba,geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='255*lte(pow(max(0,abs(X-511.5)-331.5),2)+pow(max(0,abs(Y-511.5)-331.5),2),180*180)',scale=256:256:flags=lanczos" "$tmp/rounded.png"
ffmpeg -v error -y -i "$tmp/rounded.png" icons/groove.ico
mkdir -p desktopApp/src/main/resources
cp "$tmp/rounded.png" desktopApp/src/main/resources/groove.png

rm -rf "$tmp"
echo "Icons generated"
