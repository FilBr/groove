#!/usr/bin/env python3
"""Cross-platform release, manifest, Info.plist, and UI footgun contract checks."""

from __future__ import annotations

import plistlib
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def fail(errors: list[str], msg: str) -> None:
    errors.append(msg)


def check_versions(errors: list[str]) -> str | None:
    versions: dict[str, str] = {}

    android = (ROOT / "androidApp/build.gradle.kts").read_text(encoding="utf-8")
    if m := re.search(r'versionName\s*=\s*"([^"]+)"', android):
        versions["androidApp/build.gradle.kts"] = m.group(1)
    else:
        fail(errors, "Could not parse versionName in androidApp/build.gradle.kts")

    desktop = (ROOT / "desktopApp/build.gradle.kts").read_text(encoding="utf-8")
    if m := re.search(r'val\s+appVersion\s*=\s*"([^"]+)"', desktop):
        versions["desktopApp/build.gradle.kts"] = m.group(1)
    else:
        fail(errors, "Could not parse appVersion in desktopApp/build.gradle.kts")

    with (ROOT / "macApp/Info.plist").open("rb") as f:
        mac_plist = plistlib.load(f)
    versions["macApp/Info.plist"] = str(mac_plist.get("CFBundleShortVersionString", ""))

    ios_yml = (ROOT / "iosApp/project.yml").read_text(encoding="utf-8")
    if m := re.search(r'MARKETING_VERSION:\s*"?([^"\s]+)"?', ios_yml):
        versions["iosApp/project.yml"] = m.group(1)
    else:
        fail(errors, "Could not parse MARKETING_VERSION in iosApp/project.yml")

    meta_tree = ET.parse(ROOT / "desktopApp/linux/dev.filippo.groove.metainfo.xml")
    releases = meta_tree.findall("./releases/release")
    if releases:
        versions["desktopApp/linux/dev.filippo.groove.metainfo.xml"] = releases[0].attrib.get("version", "")
    else:
        fail(errors, "No <release> entry in desktopApp/linux/dev.filippo.groove.metainfo.xml")

    unique = set(versions.values())
    if len(unique) != 1 or "" in unique:
        fail(errors, f"Version mismatch across platforms: {versions}")
        return None
    return next(iter(unique))


def check_ios_plist(errors: list[str]) -> None:
    plist_path = ROOT / "iosApp/Info.plist"
    with plist_path.open("rb") as f:
        plist = plistlib.load(f)

    required_present = [
        "CFBundleDisplayName",
        "CFBundleShortVersionString",
        "CFBundleVersion",
        "UILaunchScreen",
        "NSCameraUsageDescription",
        "NSLocalNetworkUsageDescription",
        "NSLocationWhenInUseUsageDescription",
        "UISupportedInterfaceOrientations",
        "UISupportedInterfaceOrientations~ipad",
    ]
    for key in required_present:
        if key not in plist:
            fail(errors, f"iosApp/Info.plist missing required key: {key}")

    bg = plist.get("UIBackgroundModes", [])
    if "audio" not in bg:
        fail(errors, f"iosApp/Info.plist UIBackgroundModes missing 'audio': {bg}")

    ats = plist.get("NSAppTransportSecurity", {})
    if not ats.get("NSAllowsArbitraryLoads"):
        fail(errors, "iosApp/Info.plist NSAppTransportSecurity.NSAllowsArbitraryLoads must be true")

    intents = plist.get("INIntentsSupported", [])
    if "INPlayMediaIntent" not in intents:
        fail(errors, f"iosApp/Info.plist INIntentsSupported missing INPlayMediaIntent: {intents}")

    scenes = plist.get("UIApplicationSceneManifest", {}).get("UISceneConfigurations", {})
    app_scenes = scenes.get("UIWindowSceneSessionRoleApplication", [])
    car_scenes = scenes.get("CPTemplateApplicationSceneSessionRoleApplication", [])
    if not any("WindowSceneDelegate" in str(s.get("UISceneDelegateClassName", "")) for s in app_scenes):
        fail(errors, "iosApp/Info.plist missing WindowSceneDelegate scene configuration")
    if not any("CarPlaySceneDelegate" in str(s.get("UISceneDelegateClassName", "")) for s in car_scenes):
        fail(errors, "iosApp/Info.plist missing CarPlaySceneDelegate scene configuration")

    # Ensure XcodeGen project.yml carries the same critical keys so regenerating never drops them.
    yml_text = (ROOT / "iosApp/project.yml").read_text(encoding="utf-8")
    for token in (
        "UILaunchScreen:",
        "UIBackgroundModes:",
        "NSCameraUsageDescription:",
        "NSLocalNetworkUsageDescription:",
        "CarPlaySceneDelegate",
        "WindowSceneDelegate",
        "INPlayMediaIntent",
    ):
        if token not in yml_text:
            fail(errors, f"iosApp/project.yml missing '{token}' (xcodegen would overwrite iosApp/Info.plist)")


def check_mac_contracts(errors: list[str]) -> None:
    with (ROOT / "macApp/Info.plist").open("rb") as f:
        plist = plistlib.load(f)
    if plist.get("CFBundleIdentifier") != "dev.filippo.groove":
        fail(errors, f"macApp/Info.plist unexpected CFBundleIdentifier: {plist.get('CFBundleIdentifier')}")
    for key in ("LSMinimumSystemVersion", "NSLocalNetworkUsageDescription", "NSAppTransportSecurity"):
        if key not in plist:
            fail(errors, f"macApp/Info.plist missing required key: {key}")

    build_sh = (ROOT / "macApp/build.sh").read_text(encoding="utf-8")
    if "GROOVE_ALLOW_ADHOC" not in build_sh:
        fail(errors, "macApp/build.sh missing GROOVE_ALLOW_ADHOC signing guardrail")


def check_android_manifest(errors: list[str]) -> None:
    manifest = (ROOT / "androidApp/src/main/AndroidManifest.xml").read_text(encoding="utf-8")
    for required in (
        "PlaybackService",
        "CoverContentProvider",
        "GrooveRouteService",
        "QrScannerActivity",
        "com.google.android.gms.car.application",
        "android.permission.CAMERA",
    ):
        if required not in manifest:
            fail(errors, f"androidApp/src/main/AndroidManifest.xml missing '{required}'")


def check_ui_footguns(errors: list[str]) -> None:
    # 1. Catch `.sheet(item: Binding(get: ...))` constructing a UUID()-keyed Identifiable each body tick.
    swift_dirs = [ROOT / "iosApp/Sources", ROOT / "macApp/Sources", ROOT / "GrooveKit/Sources"]
    uuid_identifiable_re = re.compile(r"struct\s+(\w+)\s*:\s*Identifiable\s*\{[^}]*let\s+id\s*=\s*UUID\(\)", re.S)
    dynamic_sheet_re = re.compile(r"\.sheet\s*\(\s*item\s*:\s*Binding\s*\([^)]*?\b(\w+)\b", re.S)
    for base in swift_dirs:
        for path in sorted(base.rglob("*.swift")):
            text = path.read_text(encoding="utf-8")
            uuid_types = set(uuid_identifiable_re.findall(text))
            if not uuid_types:
                continue
            for m in dynamic_sheet_re.finditer(text):
                snippet = text[m.start() : m.start() + 260]
                for t in uuid_types:
                    if re.search(rf"\b{re.escape(t)}\b", snippet):
                        rel = path.relative_to(ROOT)
                        fail(errors, f"{rel}: '{t}' uses UUID() id inside '.sheet(item: Binding(...))' — causes infinite sheet re-presentation")

    # 2. Catch SwiftUI `.repeatForever` in always-visible Apple views (excluding Shimmer skeletons and comments).
    always_visible = [
        ROOT / "iosApp/Sources/RootView.swift",
        ROOT / "macApp/Sources/Groove/MainView.swift",
        ROOT / "macApp/Sources/Groove/PlayerBar.swift",
    ]
    for path in always_visible:
        if path.exists():
            code = "\n".join(line for line in path.read_text(encoding="utf-8").splitlines() if not line.lstrip().startswith("//"))
            if "repeatForever" in code:
                fail(errors, f"{path.relative_to(ROOT)}: do not use SwiftUI repeatForever in always-visible views; use Core Animation")

    theme_text = (ROOT / "GrooveKit/Sources/GrooveKit/Theme.swift").read_text(encoding="utf-8")
    ambient_section = theme_text.split("public struct AmbientBackground", 1)[-1]
    ambient_code = "\n".join(line for line in ambient_section.splitlines() if not line.lstrip().startswith("//"))
    if "repeatForever" in ambient_code:
        fail(errors, "GrooveKit/Sources/GrooveKit/Theme.swift: AmbientBackground must not use SwiftUI repeatForever; use Core Animation")

    # 3. Catch Compose LazyColumn indexing `now.queue[...]` inside `itemsIndexed(order, ...)` (crashes on remove).
    player_kt = (ROOT / "ui/src/commonMain/kotlin/dev/filippo/groove/ui/Player.kt").read_text(encoding="utf-8")
    if re.search(r"itemsIndexed\s*\(\s*order\b[^\n]*now\.queue\[", player_kt):
        fail(errors, "ui/.../Player.kt: do not index now.queue[...] inside LazyColumn itemsIndexed(order) key lambda")


def main() -> int:
    errors: list[str] = []
    version = check_versions(errors)
    check_ios_plist(errors)
    check_mac_contracts(errors)
    check_android_manifest(errors)
    check_ui_footguns(errors)

    if errors:
        print("Contract check FAILED:", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print(f"Contract check PASSED: version {version} synced across 5 platforms; iOS/macOS/Android manifests and UI footgun guards verified.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
