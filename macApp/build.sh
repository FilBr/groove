#!/bin/zsh
# Builds macApp/build/Navi Player.app (Kotlin core framework + SwiftUI app).
set -euo pipefail
cd "$(dirname "$0")/.."

export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}"
./gradlew :core:assembleNaviCoreReleaseXCFramework --console=plain -q

cd macApp
swift build -c release --arch arm64

app="build/Navi Player.app"
rm -rf "$app"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources"
cp "$(swift build -c release --arch arm64 --show-bin-path)/NaviPlayer" "$app/Contents/MacOS/"
# SwiftPM records the deployment target as the SDK version, which puts the app in old-style compatibility mode
vtool -set-build-version macos 15.0 "$(xcrun --show-sdk-version)" -replace -output "$app/Contents/MacOS/NaviPlayer" "$app/Contents/MacOS/NaviPlayer"
cp Info.plist "$app/Contents/"
[[ -f AppIcon.icns ]] && cp AppIcon.icns "$app/Contents/Resources/"
codesign --force --sign - "$app"
echo "Built $PWD/$app"
