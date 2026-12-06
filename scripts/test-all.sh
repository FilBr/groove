#!/usr/bin/env bash
# Runs Groove's full local cross-platform test suite (contracts, core, hub, Compose UI, desktop, Android compile, and Apple tests/typechecks on macOS).
set -euo pipefail
cd "$(dirname "$0")/.."

export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}"
REBUILD_XCF=0
GRADLE_EXTRA=()
for arg in "$@"; do
  case "$arg" in
    --rebuild-xcframework) REBUILD_XCF=1 ;;
    --offline) GRADLE_EXTRA+=(--offline) ;;
    *) echo "Usage: $0 [--rebuild-xcframework] [--offline]" >&2; exit 2 ;;
  esac
done

echo "==> Layer 1: Settings parity & release contracts"
python3 scripts/check-settings-parity.py
python3 scripts/check-contracts.py

echo "==> Layer 2 & 3: Kotlin core, hub, headless Compose UI, desktop, and Android compile"
./gradlew :core:desktopTest :hub:test :ui:desktopTest :desktopApp:test :androidApp:compileDebugKotlin --console=plain ${GRADLE_EXTRA[@]+"${GRADLE_EXTRA[@]}"}

if [[ "$(uname -s)" == "Darwin" ]]; then
  if [[ "$REBUILD_XCF" == "1" || ! -d core/build/XCFrameworks/release/GrooveCore.xcframework ]]; then
    echo "==> Building universal GrooveCore.xcframework"
    ./gradlew :core:assembleGrooveCoreReleaseXCFramework --console=plain ${GRADLE_EXTRA[@]+"${GRADLE_EXTRA[@]}"}
  fi

  echo "==> Layer 2 (Apple): GrooveKit Swift tests"
  (cd GrooveKit && swift test)

  echo "==> Layer 3 (Apple): macApp build & iOS simulator/device typecheck"
  (cd macApp && swift build --arch arm64)

  SDK_SIM=$(xcrun --sdk iphonesimulator --show-sdk-path)
  SDK_DEV=$(xcrun --sdk iphoneos --show-sdk-path)
  TMP_IOS=$(mktemp -d)
  trap 'rm -rf "$TMP_IOS"' EXIT
  mkdir -p "$TMP_IOS/sim" "$TMP_IOS/dev"
  XCF_SIM=core/build/XCFrameworks/release/GrooveCore.xcframework/ios-arm64-simulator
  XCF_DEV=core/build/XCFrameworks/release/GrooveCore.xcframework/ios-arm64

  xcrun --sdk iphonesimulator swiftc -target arm64-apple-ios18.0-simulator -sdk "$SDK_SIM" -F "$XCF_SIM" \
    -module-name GrooveKit -emit-module -emit-module-path "$TMP_IOS/sim/GrooveKit.swiftmodule" \
    -parse-as-library $(find GrooveKit/Sources/GrooveKit -name '*.swift' | sort)
  xcrun --sdk iphonesimulator swiftc -target arm64-apple-ios18.0-simulator -sdk "$SDK_SIM" -F "$XCF_SIM" \
    -I "$TMP_IOS/sim" -module-name Groove -parse-as-library -typecheck $(find iosApp/Sources -name '*.swift' | sort)

  xcrun --sdk iphoneos swiftc -target arm64-apple-ios18.0 -sdk "$SDK_DEV" -F "$XCF_DEV" \
    -module-name GrooveKit -emit-module -emit-module-path "$TMP_IOS/dev/GrooveKit.swiftmodule" \
    -parse-as-library $(find GrooveKit/Sources/GrooveKit -name '*.swift' | sort)
  xcrun --sdk iphoneos swiftc -target arm64-apple-ios18.0 -sdk "$SDK_DEV" -F "$XCF_DEV" \
    -I "$TMP_IOS/dev" -module-name Groove -parse-as-library -typecheck $(find iosApp/Sources -name '*.swift' | sort)
  echo "iOS simulator + device swiftc typecheck PASSED."
fi

echo "==> ALL CROSS-PLATFORM CHECKS PASSED!"
