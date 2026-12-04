#!/bin/zsh
# Builds macApp/build/Groove.app (Kotlin core framework + SwiftUI app).
set -euo pipefail
cd "$(dirname "$0")/.."

export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}"
./gradlew :core:assembleGrooveCoreReleaseXCFramework --console=plain -q

cd macApp
swift build -c release --arch arm64

app="build/Groove.app"
rm -rf "$app"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources"
cp "$(swift build -c release --arch arm64 --show-bin-path)/Groove" "$app/Contents/MacOS/"
# SwiftPM records the deployment target as the SDK version, which puts the app in old-style compatibility mode
vtool -set-build-version macos 15.0 "$(xcrun --show-sdk-version)" -replace -output "$app/Contents/MacOS/Groove" "$app/Contents/MacOS/Groove"
cp Info.plist "$app/Contents/"
[[ -f AppIcon.icns ]] && cp AppIcon.icns "$app/Contents/Resources/"
cp Resources/*.jpg "$app/Contents/Resources/"
# A stable identity keeps Keychain access across rebuilds; ad-hoc signing changes with every build.
sign_id="${GROOVE_SIGN_ID:-$(security find-identity -v -p codesigning | awk -F'"' '/Apple Development/ {print $2; exit}')}"
codesign --force --sign "${sign_id:--}" "$app"
echo "Built $PWD/$app"
