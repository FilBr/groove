#!/usr/bin/env python3
"""Verify cross-platform Settings parity against settings-spec.json."""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SPEC_PATH = ROOT / "settings-spec.json"

MAC_SETTINGS_FILES = [
    ROOT / "macApp/Sources/Groove/SettingsView.swift",
    ROOT / "macApp/Sources/Groove/SettingsComponents.swift",
    ROOT / "macApp/Sources/Groove/Downloads.swift",
]
MAC_APPEARANCE_FILE = ROOT / "macApp/Sources/Groove/Appearance.swift"

COMPOSE_SETTINGS_FILES = [
    ROOT / "ui/src/commonMain/kotlin/dev/filippo/groove/ui/Settings.kt",
    ROOT / "ui/src/commonMain/kotlin/dev/filippo/groove/ui/SettingsCustom.kt",
    ROOT / "ui/src/commonMain/kotlin/dev/filippo/groove/ui/SettingsKit.kt",
]
COMPOSE_PREFS_FILE = ROOT / "ui/src/commonMain/kotlin/dev/filippo/groove/ui/Prefs.kt"
COMPOSE_APPSTATE_FILE = ROOT / "ui/src/commonMain/kotlin/dev/filippo/groove/ui/AppState.kt"


def read_all(paths: list[Path]) -> str:
    return "\n".join(p.read_text(encoding="utf-8") for p in paths)


def extract_enum_cases(text: str, pattern: str) -> list[str]:
    match = re.search(pattern, text, re.DOTALL)
    if not match:
        return []
    body = match.group(1)
    return body


def main() -> int:
    spec = json.loads(SPEC_PATH.read_text(encoding="utf-8"))
    errors: list[str] = []

    platforms = spec["platforms"]
    pages = spec["pages"]

    # 1. Zero single-control pages on any platform
    for page in pages:
        for plat in platforms:
            count = sum(1 for c in page["controls"] if plat in c["platforms"])
            if count < 2:
                errors.append(f"Page '{page['id']}' has only {count} control(s) on {plat} (minimum 2).")

    mac_text = read_all(MAC_SETTINGS_FILES)
    mac_view_text = MAC_SETTINGS_FILES[0].read_text(encoding="utf-8")
    mac_appearance_text = MAC_APPEARANCE_FILE.read_text(encoding="utf-8")

    compose_text = read_all(COMPOSE_SETTINGS_FILES)
    compose_settings_text = COMPOSE_SETTINGS_FILES[0].read_text(encoding="utf-8")
    compose_prefs_text = COMPOSE_PREFS_FILE.read_text(encoding="utf-8")
    compose_appstate_text = COMPOSE_APPSTATE_FILE.read_text(encoding="utf-8")

    # 2. Enum parity: SettingsPage (macOS) and SettingsSection (Compose)
    mac_enum_match = re.search(r"enum\s+SettingsPage\b[^{]*\{(.*?)\n\}", mac_view_text, re.DOTALL)
    if not mac_enum_match:
        errors.append("Could not find `enum SettingsPage` in SettingsView.swift.")
    else:
        mac_cases: list[str] = []
        for m in re.finditer(r"^\s*case\s+([a-zA-Z0-9_, ]+)", mac_enum_match.group(1), re.MULTILINE):
            for part in m.group(1).split(","):
                name = part.strip().split("(")[0].strip()
                if name and not name.startswith("let ") and not name.startswith("."):
                    mac_cases.append(name)
        expected_mac = [p["macCase"] for p in pages]
        if mac_cases != expected_mac:
            errors.append(f"macOS SettingsPage cases {mac_cases} != manifest {expected_mac}")

    compose_enum_match = re.search(
        r"enum\s+class\s+SettingsSection\b[^{]*\{(.*?)(?:;|^\s*val\s|^\s*fun\s|\n\})",
        compose_settings_text,
        re.DOTALL | re.MULTILINE,
    )
    if not compose_enum_match:
        errors.append("Could not find `enum class SettingsSection` in Settings.kt.")
    else:
        compose_cases = re.findall(r"^\s*([A-Z][A-Za-z0-9_]*)\s*\(", compose_enum_match.group(1), re.MULTILINE)
        expected_compose = [p["composeCase"] for p in pages]
        if compose_cases != expected_compose:
            errors.append(f"Compose SettingsSection entries {compose_cases} != manifest {expected_compose}")

    # 3. Every control exists on its declared platforms and phone-only controls stay off macOS / desktop
    manifest_mac_keys: set[str] = set()
    manifest_compose_keys: set[str] = set()
    for page in pages:
        for ctrl in page["controls"]:
            cid = f"{page['id']}.{ctrl['id']}"
            pref = ctrl.get("prefKey", {})
            if "macos" in pref:
                manifest_mac_keys.add(pref["macos"])
            if "compose" in pref:
                manifest_compose_keys.add(pref["compose"])

            if "macos" in ctrl["platforms"]:
                pat = ctrl.get("macPattern")
                if pat and not re.search(pat, mac_text):
                    errors.append(f"Control '{cid}' missing in macApp (expected pattern `{pat}`).")
            elif ctrl.get("phoneOnly") and ctrl.get("composePattern"):
                if re.search(ctrl["composePattern"], mac_text):
                    errors.append(f"Phone-only control '{cid}' leaked into macApp.")

            if any(p in ctrl["platforms"] for p in ("android", "windows", "linux")):
                pat = ctrl.get("composePattern")
                if pat and not re.search(pat, compose_text):
                    errors.append(f"Control '{cid}' missing in Compose ui (expected pattern `{pat}`).")

    # Verify phone-only swipe settings are gated behind !LocalWide.current in Compose
    if "swipeLeft" in compose_text and "!LocalWide.current" not in compose_text:
        errors.append("Compose swipe controls must be gated behind `!LocalWide.current` so desktop hides them.")

    # 4. Every persisted UI preference key in Prefs.kt and Appearance.swift is accounted for
    compose_pref_keys = set(
        re.findall(r'\b(?:choice|flag|list|styleMap)\(\s*"([^"]+)"', compose_prefs_text)
        + re.findall(r'\bPref\(\s*core\s*,\s*"([^"]+)"', compose_prefs_text)
    )
    allowed_compose = manifest_compose_keys | set(spec["internalUiState"]["compose"])
    extra_compose = sorted(compose_pref_keys - allowed_compose)
    missing_compose = sorted(manifest_compose_keys - compose_pref_keys)
    if extra_compose:
        errors.append(f"Undeclared Prefs.kt keys (remove or declare in settings-spec.json): {extra_compose}")
    if missing_compose:
        errors.append(f"Manifest Compose prefKeys missing from Prefs.kt: {missing_compose}")

    mac_uikeys = set(re.findall(r'static\s+let\s+\w+\s*=\s*"([^"]+)"', mac_appearance_text))
    allowed_mac = manifest_mac_keys | set(spec["internalUiState"]["macos"])
    extra_mac = sorted(mac_uikeys - allowed_mac)
    missing_mac = sorted(manifest_mac_keys - mac_uikeys)
    if extra_mac:
        errors.append(f"Undeclared UIKey constants in Appearance.swift: {extra_mac}")
    if missing_mac:
        errors.append(f"Manifest macOS prefKeys missing from Appearance.swift: {missing_mac}")

    # 5. Cut knobs must not remain in Settings UI
    for cut in spec["cutKeys"]:
        if re.search(rf'\b{re.escape(cut)}(?:Pref)?\b', compose_prefs_text):
            errors.append(f"Cut preference '{cut}' still declared in Prefs.kt.")
        if re.search(rf'\b{re.escape(cut)}\b', mac_appearance_text):
            errors.append(f"Cut UIKey '{cut}' still declared in Appearance.swift.")

    # 6. Architectural guardrails
    if re.search(r"\.tint\(\s*model\.palette\.accentColor\s*\)", mac_view_text):
        errors.append("SettingsView.swift must not apply `.tint(model.palette.accentColor)` (bleeds onto native buttons/destructive roles).")
    if "UnifiedToolbar" in mac_view_text or "BackItem" in mac_view_text:
        errors.append("SettingsView.swift still contains legacy `UnifiedToolbar` or `BackItem` workaround.")
    if "DiscoverServicePage" in compose_appstate_text or "DiscoverServiceScreen" in compose_settings_text:
        errors.append("Legacy `DiscoverServicePage` / `DiscoverServiceScreen` still present in Compose.")
    if "fun WideSettingsScreen" not in compose_settings_text:
        errors.append("Missing `WideSettingsScreen` two-pane desktop layout in Settings.kt.")

    if errors:
        print(f"Settings parity check FAILED ({len(errors)} issue(s)):", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print(
        f"Settings parity check PASSED: {len(pages)} pages, "
        f"{sum(len(p['controls']) for p in pages)} controls verified across {', '.join(platforms)}."
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
